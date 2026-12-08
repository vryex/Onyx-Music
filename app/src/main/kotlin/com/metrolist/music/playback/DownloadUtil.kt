/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.music.constants.AudioExportFormatKey
import com.metrolist.music.constants.AudioQuality
import com.metrolist.music.constants.DownloadQualityKey
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.AlbumEntity
import com.metrolist.music.db.entities.FormatEntity
import com.metrolist.music.db.entities.Song
import com.metrolist.music.db.entities.SongEntity
import com.metrolist.music.di.DownloadCache
import com.metrolist.music.di.PlayerCache
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.models.toMediaMetadata
import com.metrolist.music.utils.InnerTubeXPlayer
import com.metrolist.music.utils.enumPreference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import kotlin.coroutines.coroutineContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadUtil
@Inject
constructor(
    @ApplicationContext private val context: Context,
    val database: MusicDatabase,
    val databaseProvider: DatabaseProvider,
    @DownloadCache val downloadCache: Cache,
    @PlayerCache val playerCache: Cache,
) {
    private val TAG = "DownloadUtil"
    private val connectivityManager = context.getSystemService<ConnectivityManager>()!!
    private val audioQuality by enumPreference(context, DownloadQualityKey, AudioQuality.AUTO)
    private val exportFormatChoice by enumPreference(
        context,
        AudioExportFormatKey,
        AudioExportFormatChoice.M4A,
    )
    private val songUrlCache = StreamUrlCache()
    private val streamHttpClient =
        OkHttpClient.Builder()
            .proxy(YouTube.proxy)
            .proxyAuthenticator { _, response ->
                YouTube.proxyAuth?.let { auth ->
                    response.request.newBuilder()
                        .header("Proxy-Authorization", auth)
                        .build()
                } ?: response.request
            }
            .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadPreparations = Semaphore(3)

    val downloads = MutableStateFlow<Map<String, Download>>(emptyMap())

    /**
     * Progress of "Save audio as file" exports, keyed by song id. This is
     * deliberately separate from [downloads]: deleting an offline download
     * never touches an exported file, and exporting never marks a song as
     * downloaded for offline playback.
     */
    val audioExports = MutableStateFlow<Map<String, AudioExportState>>(emptyMap())
    private val preparedAudioExports = ConcurrentHashMap<String, PreparedAudioExport>()

    private fun updateAudioExport(
        songId: String,
        state: AudioExportState,
    ) {
        audioExports.update { current -> current.toMutableMap().apply { set(songId, state) } }
    }

    private val dataSourceFactory =
        ResolvingDataSource.Factory(
            CacheDataSource
                .Factory()
                .setCache(playerCache)
                .setCacheWriteDataSinkFactory(null)
                .setUpstreamDataSourceFactory(
                    OkHttpDataSource.Factory(streamHttpClient),
                ),
        ) { dataSpec ->
            val mediaId = dataSpec.key ?: error("No media id")
            val length = if (dataSpec.length >= 0) dataSpec.length else 1

            if (playerCache.isCached(mediaId, dataSpec.position, length)) {
                return@Factory dataSpec
            }

            songUrlCache[mediaId]?.let { cachedStream ->
                return@Factory dataSpec.withResolvedStream(cachedStream)
            }
            val cacheGeneration = songUrlCache.generation(mediaId)

            val playbackData = runBlocking(Dispatchers.IO) {
                val song = database.songEntity(mediaId)
                InnerTubeXPlayer.playerResponseForPlayback(
                    mediaId,
                    audioQuality = audioQuality,
                    connectivityManager = connectivityManager,
                    contentHints = ContentHints(
                        isExplicit = song?.explicit,
                        isUploaded = song?.isUploaded,
                    ),
                    allowBoundedRange = false,
                )
            }.getOrThrow()
            val format = playbackData.format

            val actualContentLength =
                format.contentLength?.takeIf { it > 0L } ?: run {
                    val request = okhttp3.Request.Builder()
                        .get()
                        .url(playbackData.streamUrl)
                        .apply {
                            playbackData.streamHeaders.forEach { (name, value) ->
                                header(name, value)
                            }
                        }
                        .header("Range", "bytes=0-0")
                        .build()
                    try {
                        streamHttpClient.newCall(request).execute().use { response ->
                            downloadContentLength(
                                statusCode = response.code,
                                contentRange = response.header("Content-Range"),
                                contentLength = response.header("Content-Length"),
                            )
                        }
                    } catch (_: IOException) {
                        null
                    }
                }

            database.query {
                if (actualContentLength != null) {
                    upsert(
                        FormatEntity(
                            id = mediaId,
                            itag = format.itag,
                            mimeType = format.mimeType.substringBefore(";"),
                            codecs =
                                format.mimeType
                                    .substringAfter("codecs=", missingDelimiterValue = "")
                                    .substringBefore(";")
                                    .trim()
                                    .removeSurrounding("\""),
                            bitrate = format.bitrate,
                            sampleRate = format.audioSampleRate,
                            contentLength = actualContentLength,
                            loudnessDb = playbackData.audioConfig?.loudnessDb,
                            perceptualLoudnessDb = playbackData.audioConfig?.perceptualLoudnessDb,
                            playbackUrl = playbackData.playbackTracking?.videostatsPlaybackUrl?.baseUrl
                        ),
                    )
                } else {
                    deleteFormat(mediaId)
                }

                // Metadata registration only — dateDownload is intentionally NOT set here.
                // It belongs solely to onDownloadChanged()'s STATE_COMPLETED branch below,
                // which only fires once the download has actually finished. Setting it here
                // (at URL-resolve time, i.e. the moment the download merely *starts*) would
                // mark the song as "cached" before a single byte is written.
                val existing = getSongByIdBlocking(mediaId)?.song
                val updatedSong = existing ?: SongEntity(
                    id = mediaId,
                    title = playbackData.videoDetails?.title ?: "Unknown",
                    duration = playbackData.videoDetails?.lengthSeconds?.toIntOrNull() ?: 0,
                    thumbnailUrl = playbackData.videoDetails?.thumbnail?.thumbnails?.lastOrNull()?.url,
                    dateDownload = null,
                    isDownloaded = false
                )

                upsert(updatedSong)
            }

            // googlevideo throttles unbounded requests to roughly playback speed; a range param covering
            // the whole file lets the download run at full speed.
            val streamUrl =
                if (actualContentLength != null && "&range=" !in playbackData.streamUrl) {
                    "${playbackData.streamUrl}&range=0-${actualContentLength - 1}"
                } else {
                    playbackData.streamUrl
                }

            songUrlCache.put(
                mediaId = mediaId,
                url = streamUrl,
                requestHeaders = playbackData.streamHeaders,
                clientName = playbackData.streamClient,
                expiresInSeconds = playbackData.streamExpiresInSeconds,
                requireBoundedRange = playbackData.requireBoundedRange,
                rangeChunkSizeBytes = playbackData.rangeChunkSizeBytes,
                useRangeChunks = playbackData.useRangeChunks,
                expectedGeneration = cacheGeneration,
            )
            dataSpec.withResolvedStream(
                CachedStreamUrl(
                    url = streamUrl,
                    requestHeaders = playbackData.streamHeaders,
                    clientName = playbackData.streamClient,
                    requireBoundedRange = playbackData.requireBoundedRange,
                    rangeChunkSizeBytes = playbackData.rangeChunkSizeBytes,
                    useRangeChunks = playbackData.useRangeChunks,
                ),
            )
        }

    val downloadNotificationHelper =
        DownloadNotificationHelper(context, ExoDownloadService.CHANNEL_ID)

    @OptIn(DelicateCoroutinesApi::class)
    val downloadManager: DownloadManager =
        DownloadManager(
            context,
            databaseProvider,
            downloadCache,
            dataSourceFactory,
            Executor(Runnable::run)
        ).apply {
            maxParallelDownloads = 3
            addListener(
                object : DownloadManager.Listener {
                    override fun onDownloadChanged(
                        downloadManager: DownloadManager,
                        download: Download,
                        finalException: Exception?,
                    ) {
                        if (download.state == Download.STATE_FAILED && finalException.isExpiredStreamError()) {
                            songUrlCache.invalidate(download.request.id)
                        }

                        downloads.update { map ->
                            map.toMutableMap().apply {
                                set(download.request.id, download)
                            }
                        }

                        scope.launch {
                            when (download.state) {
                                Download.STATE_COMPLETED -> {
                                    removeFromPlayerCache(download.request.id)
                                    database.updateDownloadedInfo(download.request.id, true, LocalDateTime.now())
                                }
                                Download.STATE_FAILED,
                                Download.STATE_STOPPED,
                                Download.STATE_REMOVING -> {
                                    database.updateDownloadedInfo(download.request.id, false, null)
                                }
                                else -> {
                                }
                            }
                        }
                    }

                    override fun onDownloadRemoved(
                        downloadManager: DownloadManager,
                        download: Download,
                    ) {
                        val downloadId = download.request.id
                        songUrlCache.invalidate(downloadId)

                        runCatching {
                            database.updateDownloadedInfo(downloadId, false, null)
                        }.onSuccess {
                            downloads.update { map ->
                                map.toMutableMap().apply {
                                    remove(downloadId)
                                }
                            }
                            Timber.tag(TAG).d("Successfully removed download $downloadId from in-memory map")
                        }.onFailure { error ->
                            Timber.tag(TAG).e(error, "Failed to update database for removed download $downloadId, keeping in-memory entry")
                        }
                    }
                }
            )
        }

    init {
        val result = mutableMapOf<String, Download>()
        downloadManager.downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) {
                result[cursor.download.request.id] = cursor.download
            }
        }
        downloads.value = result
        scope.launch {
            result.values
                .filter { it.state == Download.STATE_COMPLETED }
                .forEach { removeFromPlayerCache(it.request.id) }
        }
    }

    fun getDownload(songId: String): Flow<Download?> = downloads.map { it[songId] }

    fun download(song: Song) = download(song.toMediaMetadata())

    fun download(song: SongItem) = download(song.toMediaMetadata())

    fun download(mediaMetadata: MediaMetadata) {
        scope.launch {
            downloadPreparations.withPermit {
                if (!shouldPrepareDownload(downloads.value[mediaMetadata.id]?.state)) return@withPermit

                mediaMetadata.album?.let { album ->
                    if (database.albumEntity(album.id) == null) {
                        database.insert(
                            AlbumEntity(
                                id = album.id,
                                title = album.title,
                                thumbnailUrl = mediaMetadata.thumbnailUrl,
                                songCount = 0,
                                duration = 0,
                            ),
                        )
                    }
                }

                val existing = database.getSongByIdBlocking(mediaMetadata.id)
                if (existing == null) {
                    database.insert(mediaMetadata)
                } else {
                    database.update(
                        existing,
                        mediaMetadata,
                        overwriteTitle = false,
                        overwriteArtists = false,
                    )
                }

                if (!shouldPrepareDownload(downloadManager.downloadIndex.getDownload(mediaMetadata.id)?.state)) {
                    return@withPermit
                }

                val request =
                    DownloadRequest
                        .Builder(mediaMetadata.id, mediaMetadata.id.toUri())
                        .setCustomCacheKey(mediaMetadata.id)
                        .setData(mediaMetadata.title.toByteArray())
                        .build()
                DownloadService.sendAddDownload(
                    context,
                    ExoDownloadService::class.java,
                    request,
                    false,
                )

                val albumArtwork = database.getSongByIdBlocking(mediaMetadata.id)?.album?.thumbnailUrl
                downloadArtworkUrls(mediaMetadata.thumbnailUrl, albumArtwork).forEach { artworkUrl ->
                    runCatching {
                        context.imageLoader.execute(
                            ImageRequest
                                .Builder(context)
                                .data(artworkUrl)
                                .memoryCachePolicy(CachePolicy.DISABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .networkCachePolicy(CachePolicy.ENABLED)
                                .build(),
                        )
                    }
                }
            }
        }
    }

    fun download(songId: String) {
        scope.launch {
            database.getSongByIdBlocking(songId)?.let { song ->
                download(song)
            } ?: Timber.tag(TAG).w("download(songId=$songId): song not in database, ignoring")
        }
    }

    /**
     * Removes one download through the service, so the download index, the
     * download cache and the DB stay in sync: onDownloadRemoved() clears
     * isDownloaded/dateDownload. Do NOT delete files from the download cache
     * directly (see StorageSettings clear-all bug in the report) — that leaves
     * isDownloaded=1 and the song listed as downloaded with no bytes on disk.
     */
    fun removeDownload(songId: String) {
        DownloadService.sendRemoveDownload(
            context,
            ExoDownloadService::class.java,
            songId,
            false,
        )
    }

    /** Removes every download known to [downloads] (in-flight and completed). */
    fun removeAllDownloads() {
        downloads.value.keys.toList().forEach { removeDownload(it) }
    }

    /**
     * Resolves the audio that "Save audio as file" would copy, without
     * writing anything yet. Prefers a complete offline download (read back
     * through the download cache) and otherwise resolves a fresh audio-only
     * stream, exactly like playback does. The returned URL is short-lived,
     * so callers must export promptly or re-prepare once it expires.
     */
    suspend fun prepareAudioExport(mediaMetadata: MediaMetadata): Result<PreparedAudioExport> =
        withContext(Dispatchers.IO) {
            val songId = mediaMetadata.id
            updateAudioExport(songId, AudioExportState(AudioExportStatus.PREPARING))
            try {
                val storedFormat = runCatching { database.format(songId).first() }.getOrNull()
                val downloadCompleted =
                    downloads.value[songId]?.state == Download.STATE_COMPLETED
                if (downloadCompleted && storedFormat != null && storedFormat.contentLength > 0L &&
                    downloadCache.isCached(songId, 0L, storedFormat.contentLength)
                ) {
                    val format = resolveAudioExportFormat(storedFormat.mimeType, storedFormat.codecs)
                        ?: return@withContext Result.failure(
                            AudioExportException(
                                AudioExportError.NOT_AVAILABLE,
                                "No exportable audio format for $songId",
                            ),
                        )
                    val prepared = PreparedAudioExport(
                        songId = songId,
                        format = format,
                        contentLength = storedFormat.contentLength,
                        source = AudioExportSource.CACHED,
                    )
                    preparedAudioExports[songId] = prepared
                    return@withContext Result.success(prepared)
                }

                val song = runCatching { database.songEntity(songId) }.getOrNull()
                val playbackData =
                    InnerTubeXPlayer.playerResponseForPlayback(
                        songId,
                        audioQuality = audioQuality,
                        connectivityManager = connectivityManager,
                        contentHints = ContentHints(
                            isExplicit = song?.explicit,
                            isUploaded = song?.isUploaded,
                        ),
                        allowBoundedRange = false,
                    ).getOrElse { error ->
                        return@withContext Result.failure(mapExportError(error))
                    }
                val formatMime = playbackData.format.mimeType.substringBefore(";")
                val formatCodecs =
                    playbackData.format.mimeType
                        .substringAfter("codecs=", missingDelimiterValue = "")
                        .substringBefore(";").trim().removeSurrounding("\"")
                val format = resolveAudioExportFormat(formatMime, formatCodecs)
                    ?: return@withContext Result.failure(
                        AudioExportException(
                            AudioExportError.NOT_AVAILABLE,
                            "No exportable audio format for $songId ($formatMime)",
                        ),
                    )
                val contentLength =
                    playbackData.format.contentLength?.takeIf { it > 0L }
                        ?: probeStreamContentLength(playbackData)
                val streamUrl =
                    if (contentLength != null && "&range=" !in playbackData.streamUrl) {
                        "${playbackData.streamUrl}&range=0-${contentLength - 1}"
                    } else {
                        playbackData.streamUrl
                    }
                val prepared = PreparedAudioExport(
                    songId = songId,
                    format = format,
                    contentLength = contentLength,
                    source = AudioExportSource.STREAM,
                    streamUrl = streamUrl,
                    streamHeaders = playbackData.streamHeaders,
                    expiresAtMillis = System.currentTimeMillis() +
                        playbackData.streamExpiresInSeconds.coerceAtLeast(1).toLong() * 1_000L,
                )
                preparedAudioExports[songId] = prepared
                Result.success(prepared)
            } catch (error: CancellationException) {
                updateAudioExport(
                    songId,
                    AudioExportState(AudioExportStatus.CANCELLED, error = AudioExportError.CANCELLED),
                )
                throw error
            } catch (error: Exception) {
                val mapped = mapExportError(error)
                updateAudioExport(
                    songId,
                    AudioExportState(
                        AudioExportStatus.FAILED,
                        error = (mapped as? AudioExportException)?.error ?: AudioExportError.UNKNOWN,
                    ),
                )
                Result.failure(mapped)
            }
        }

    /** Copies the prepared audio to a user-chosen content [destinationUri]. */
    suspend fun exportAudioToUri(
        mediaMetadata: MediaMetadata,
        destinationUri: Uri,
        prepared: PreparedAudioExport? = null,
    ): Result<Uri> {
        val resolved = prepared?.takeIf { it.songId == mediaMetadata.id && !it.isExpired }
            ?: prepareAudioExport(mediaMetadata).getOrElse { return Result.failure(it) }
        return exportPreparedToUri(mediaMetadata, resolved, destinationUri)
    }

    /**
     * Saves a copy straight to Downloads. The audio is materialized and
     * transcoded to the user's chosen format first, so the file name,
     * MIME type and MediaStore collection match the file that is
     * actually written: a WebM song saved as M4A lands as
     * `Music/Sonet/<Artist> - <Title>.m4a` in the shared audio
     * collection, while "Original" keeps it as a `.webm` in Downloads.
     * The entry stays pending (invisible in Files) until the copy is
     * complete and validated.
     */
    suspend fun exportAudioToDownloads(mediaMetadata: MediaMetadata): Result<Uri> =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                return@withContext Result.failure(
                    AudioExportException(
                        AudioExportError.NOT_AVAILABLE,
                        "Saving straight to Downloads needs Android 10 or newer; use Choose location instead",
                    ),
                )
            }
            val prepared = prepareAudioExport(mediaMetadata).getOrElse { return@withContext Result.failure(it) }
            val materialized = materializeExportFile(prepared, mediaMetadata).getOrElse { error ->
                return@withContext Result.failure(error)
            }
            try {
                val effectiveFormat = materialized.format
                val suggested = suggestedAudioFileName(
                    artists = mediaMetadata.artists.map { it.name },
                    title = mediaMetadata.title,
                    format = effectiveFormat,
                )
                val existingNames = queryDownloadedAudioNames()
                val fileName = uniqueFileName(suggested, existingNames)
                // MediaStore.Audio rejects MIME types it does not recognise
                // as audio (audio/webm throws IllegalArgumentException on
                // Android 16). Those formats go to MediaStore.Downloads
                // instead, which accepts any MIME type; the file still
                // lands in Downloads/Music/Sonet and stays a real,
                // playable file. A transcoded M4A always takes the Audio
                // collection, so this branch only triggers when the
                // transcode fell back to the original file.
                val useAudioCollection =
                    isSupportedAudioMediaStoreMime(effectiveFormat.mimeType)
                val collection =
                    if (useAudioCollection) {
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    }
                val relativePath =
                    if (useAudioCollection) "Music/Sonet" else "Download/Music/Sonet"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, effectiveFormat.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                    // The file name alone does not tell the system
                    // library (or a player reading MediaStore) the
                    // artist or album, and a streamed file carries no
                    // embedded tags either — see embedExportMetadata.
                    put(MediaStore.Audio.Media.TITLE, mediaMetadata.title)
                    if (useAudioCollection) {
                        val artistText = mediaMetadata.artists
                            .map { it.name.trim() }
                            .filter { it.isNotBlank() }
                            .joinToString(", ")
                        if (artistText.isNotBlank()) {
                            put(MediaStore.Audio.Media.ARTIST, artistText)
                        }
                        val albumTitle = mediaMetadata.album?.title?.trim().orEmpty()
                        if (albumTitle.isNotBlank()) {
                            put(MediaStore.Audio.Media.ALBUM, albumTitle)
                        }
                        // MediaStore wants milliseconds; the song
                        // duration is in seconds, -1 when unknown.
                        mediaMetadata.duration.takeIf { it > 0 }?.let { seconds ->
                            put(MediaStore.Audio.Media.DURATION, seconds * 1000L)
                        }
                    }
                }
                val uri = insertExportFile(values, collection, useAudioCollection)
                    ?: return@withContext Result.failure(
                        AudioExportException(AudioExportError.UNKNOWN, "Could not create a file in Downloads"),
                    )
                val result = writeExportFileToUri(mediaMetadata, materialized, uri)
                if (result.isSuccess) {
                    val complete = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    context.contentResolver.update(uri, complete, null, null)
                }
                result
            } finally {
                materialized.cleanup()
            }
        }

    /**
     * Inserts the export entry, retrying once in MediaStore.Downloads if
     * the Audio collection rejects the MIME type. Returns null when no
     * entry could be created, so the caller reports a failed export
     * instead of the app crashing on an uncaught IllegalArgumentException.
     */
    private fun insertExportFile(
        values: ContentValues,
        collection: Uri,
        fallbackToDownloads: Boolean,
    ): Uri? {
        try {
            return context.contentResolver.insert(collection, values)
        } catch (error: IllegalArgumentException) {
            // An OEM build can reject even a whitelisted MIME type in the
            // Audio collection; never let that crash the app.
            if (!fallbackToDownloads) return null
            Timber.w(error, "MediaStore.Audio rejected the export MIME type, retrying in Downloads")
        }
        val fallbackValues = ContentValues(values).apply {
            // ARTIST, ALBUM and DURATION are Audio-collection columns;
            // the Downloads (files) table rejects them on insert.
            remove(MediaStore.Audio.Media.ARTIST)
            remove(MediaStore.Audio.Media.ALBUM)
            remove(MediaStore.Audio.Media.DURATION)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Music/Sonet")
        }
        return runCatching {
            context.contentResolver.insert(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                fallbackValues,
            )
        }.getOrNull()
    }

    fun clearAudioExportState(songId: String) {
        audioExports.update { current -> current.toMutableMap().apply { remove(songId) } }
        preparedAudioExports.remove(songId)
    }

    /** A prepared export written to a temporary file, ready to be copied to its destination. */
    private data class MaterializedExport(
        val file: File,
        /** The format [file] is actually in: M4A/MP3 when the source was transcoded. */
        val format: AudioExportFormat,
        /** True when MP3 was chosen but no MP3 encoder exists on the phone, so M4A was saved instead. */
        val mp3FallbackToM4a: Boolean = false,
    ) {
        fun cleanup() {
            runCatching { file.delete() }
        }
    }

    /**
     * Copies the prepared audio to a temporary file and, when the user's
     * format choice requires it, transcodes it: Opus in WebM/Ogg (and
     * FLAC) to the chosen M4A or MP3. The returned file is the one the
     * destination receives, and [MaterializedExport.format] says what it
     * is — so callers can name it and pick its MediaStore collection
     * before writing anything to the destination.
     *
     * The file also gets its metadata embedded ([embedExportMetadata]):
     * streams carry no tags, so without it the song would show up in
     * other players with no title, artist or album. "Original" WebM
     * cannot carry ID3 tags, so it relies on the MediaStore columns
     * set by the caller instead.
     *
     * A failed transcode never fails the export: the original file is
     * kept instead (a WebM in Downloads, as before), and the failure is
     * only logged. MP3 chosen on a phone with no MP3 encoder at all
     * (neither the bundled LAME encoder nor a vendor one) falls back
     * to M4A instead of failing, and the fallback is reported in
     * [MaterializedExport.mp3FallbackToM4a] so the UI can tell the user.
     * Materializing itself failing (network, no space) is reported as a
     * failure, exactly like a failed copy used to be.
     * Progress covers the whole step as one 0-100% bar: the download
     * fills the first half and the transcode the second half, so the
     * dialog never jumps back to 0% when encoding starts.
     */
    private suspend fun materializeExportFile(
        prepared: PreparedAudioExport,
        mediaMetadata: MediaMetadata,
    ): Result<MaterializedExport> {
        val songId = prepared.songId
        val tempDir = File(context.cacheDir, "audio-export").apply { mkdirs() }
        val sourceFile = File(tempDir, "$songId-source-${System.nanoTime()}.tmp")
        try {
            updateAudioExport(
                songId,
                AudioExportState(
                    AudioExportStatus.EXPORTING,
                    totalBytes = prepared.contentLength,
                ),
            )
            // Resolve the output format up front: when the export will
            // transcode (MP3/M4A), the dialog bar covers download and
            // transcode as one 0-100% run (download 0-50%, transcode
            // 50-100%) instead of filling twice, which read as the
            // export restarting and feeling slow.
            val targetFormat = resolveExportOutputFormat(prepared.format, exportFormatChoice)
            val needsTranscode = targetFormat != prepared.format
            sourceFile.outputStream().use { out ->
                val bytesCopied = copyPreparedAudio(prepared, out) { copied ->
                    updateAudioExport(
                        songId,
                        AudioExportState(
                            AudioExportStatus.EXPORTING,
                            bytesCopied = if (needsTranscode) copied / 2 else copied,
                            totalBytes = prepared.contentLength,
                        ),
                    )
                }
                if (bytesCopied <= 0L) {
                    throw AudioExportException(
                        AudioExportError.NOT_AVAILABLE,
                        "Exported audio was empty",
                    )
                }
                if (prepared.contentLength != null && bytesCopied != prepared.contentLength) {
                    throw AudioExportException(
                        AudioExportError.NETWORK,
                        "Exported audio was incomplete: $bytesCopied of ${prepared.contentLength} bytes",
                    )
                }
            }
            if (targetFormat == prepared.format) {
                embedExportMetadata(sourceFile, prepared.format, mediaMetadata)
                return Result.success(MaterializedExport(sourceFile, prepared.format))
            }
            // MP3 is bundled (LAME) so it is available on every phone;
            // only when no MP3 encoder exists at all, save M4A instead
            // of failing the export.
            val mp3Fallback = targetFormat == MP3_EXPORT_FORMAT && !isMp3ExportAvailable()
            val effectiveFormat = if (mp3Fallback) M4A_EXPORT_FORMAT else targetFormat
            // The transcode reports its fraction of the song done; map it
            // onto the second half of the bar (the download filled the
            // first half) so the dialog keeps moving 0-100% once instead
            // of restarting at 0% when encoding starts.
            val sourceLength = sourceFile.length()
            val reportTranscode = { fraction: Float ->
                updateAudioExport(
                    songId,
                    AudioExportState(
                        AudioExportStatus.EXPORTING,
                        bytesCopied = (sourceLength * (0.5f + fraction * 0.5f)).toLong(),
                        totalBytes = sourceLength,
                    ),
                )
            }
            updateAudioExport(
                songId,
                AudioExportState(
                    AudioExportStatus.EXPORTING,
                    bytesCopied = sourceLength / 2,
                    totalBytes = sourceLength,
                ),
            )
            val outputFile =
                File(tempDir, "$songId-output-${System.nanoTime()}.${effectiveFormat.extension}")
            // Cancellation must still cancel the export, not silently fall
            // back to the original file.
            val transcoded = try {
                when (effectiveFormat) {
                    M4A_EXPORT_FORMAT -> transcodeAudioToM4a(sourceFile, outputFile, reportTranscode)
                    MP3_EXPORT_FORMAT -> transcodeAudioToMp3(sourceFile, outputFile, reportTranscode)
                    else -> throw IOException("Unsupported export target: $effectiveFormat")
                }
                outputFile.length() > 0L
            } catch (error: CancellationException) {
                runCatching { outputFile.delete() }
                throw error
            } catch (error: Exception) {
                Timber.tag(TAG).w(
                    error,
                    "Transcoding $songId to ${effectiveFormat.extension} failed, keeping the original ${prepared.format.extension}",
                )
                runCatching { outputFile.delete() }
                false
            }
            return if (transcoded) {
                runCatching { sourceFile.delete() }
                embedExportMetadata(outputFile, effectiveFormat, mediaMetadata)
                Result.success(
                    MaterializedExport(outputFile, effectiveFormat, mp3Fallback),
                )
            } else {
                Result.success(MaterializedExport(sourceFile, prepared.format))
            }
        } catch (error: CancellationException) {
            runCatching { sourceFile.delete() }
            updateAudioExport(
                songId,
                AudioExportState(AudioExportStatus.CANCELLED, error = AudioExportError.CANCELLED),
            )
            throw error
        } catch (error: Exception) {
            runCatching { sourceFile.delete() }
            val mapped = mapExportError(error)
            updateAudioExport(
                songId,
                AudioExportState(
                    AudioExportStatus.FAILED,
                    error = (mapped as? AudioExportException)?.error ?: AudioExportError.UNKNOWN,
                ),
            )
            return Result.failure(mapped)
        }
    }

    /**
     * Writes the song's metadata into the materialized file, so the
     * file itself — not just its name — says what it is. Streams carry
     * no tags, so without this an exported file shows up in other
     * players with no title, artist or album.
     *
     * MP3 gets an ID3v2.3 tag (title, artist, album); M4A gets the
     * same values as iTunes metadata atoms. "Original" WebM/Ogg/FLAC
     * cannot carry ID3 tags and are left untouched — the MediaStore
     * columns set by the caller carry their metadata instead.
     *
     * Tagging never fails the export: a file that cannot be tagged is
     * still a playable file, so a failure is only logged. Cover art is
     * deliberately not embedded here — the thumbnail is a remote URL,
     * and fetching it inside the export would add a network failure
     * mode to a path that must never lose the song.
     */
    private fun embedExportMetadata(
        file: File,
        format: AudioExportFormat,
        mediaMetadata: MediaMetadata,
    ) {
        val title = mediaMetadata.title.trim()
        val artist = mediaMetadata.artists
            .map { it.name.trim() }
            .filter { it.isNotBlank() }
            .joinToString(", ")
        val album = mediaMetadata.album?.title?.trim()?.takeIf { it.isNotBlank() }
        if (title.isBlank() && artist.isBlank()) return
        val tagged = runCatching {
            when (format.extension) {
                "mp3" -> prependId3v23Tag(file, title, artist, album)
                "m4a" -> insertMp4Metadata(file, title, artist, album)
                else -> false
            }
        }.getOrDefault(false)
        if (!tagged) {
            Timber.tag(TAG).d(
                "Could not embed metadata in ${file.name} (${format.extension}), keeping the file without tags",
            )
        }
    }

    private suspend fun exportPreparedToUri(
        mediaMetadata: MediaMetadata,
        prepared: PreparedAudioExport,
        destinationUri: Uri,
    ): Result<Uri> =
        withContext(Dispatchers.IO) {
            val materialized = materializeExportFile(prepared, mediaMetadata).getOrElse { error ->
                return@withContext Result.failure(error)
            }
            try {
                writeExportFileToUri(mediaMetadata, materialized, destinationUri)
            } finally {
                materialized.cleanup()
            }
        }

    /** Copies an already materialized export file to [destinationUri], with progress and validation. */
    private suspend fun writeExportFileToUri(
        mediaMetadata: MediaMetadata,
        materialized: MaterializedExport,
        destinationUri: Uri,
    ): Result<Uri> =
        withContext(Dispatchers.IO) {
            val songId = mediaMetadata.id
            val totalBytes = materialized.file.length()
            updateAudioExport(
                songId,
                AudioExportState(
                    AudioExportStatus.EXPORTING,
                    totalBytes = totalBytes,
                ),
            )
            try {
                val output = context.contentResolver.openOutputStream(destinationUri)
                    ?: return@withContext Result.failure(
                        AudioExportException(
                            AudioExportError.UNKNOWN,
                            "Could not open the chosen location for writing",
                        ),
                    )
                val bytesCopied = output.use { out ->
                    materialized.file.inputStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                        var copied = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            copied += read
                            updateAudioExport(
                                songId,
                                AudioExportState(
                                    AudioExportStatus.EXPORTING,
                                    bytesCopied = copied,
                                    totalBytes = totalBytes,
                                ),
                            )
                        }
                        copied
                    }
                }
                if (bytesCopied <= 0L) {
                    throw AudioExportException(
                        AudioExportError.NOT_AVAILABLE,
                        "Exported audio was empty",
                    )
                }
                if (bytesCopied != totalBytes) {
                    throw AudioExportException(
                        AudioExportError.NETWORK,
                        "Exported audio was incomplete: $bytesCopied of $totalBytes bytes",
                    )
                }
                updateAudioExport(
                    songId,
                    AudioExportState(
                        AudioExportStatus.COMPLETED,
                        bytesCopied = bytesCopied,
                        totalBytes = totalBytes,
                        outputUri = destinationUri,
                        outputFormat = materialized.format,
                        mp3FallbackToM4a = materialized.mp3FallbackToM4a,
                    ),
                )
                Result.success(destinationUri)
            } catch (error: CancellationException) {
                runCatching { context.contentResolver.delete(destinationUri, null, null) }
                updateAudioExport(
                    songId,
                    AudioExportState(AudioExportStatus.CANCELLED, error = AudioExportError.CANCELLED),
                )
                throw error
            } catch (error: Exception) {
                runCatching { context.contentResolver.delete(destinationUri, null, null) }
                val mapped = mapExportError(error)
                updateAudioExport(
                    songId,
                    AudioExportState(
                        AudioExportStatus.FAILED,
                        error = (mapped as? AudioExportException)?.error ?: AudioExportError.UNKNOWN,
                    ),
                )
                Result.failure(mapped)
            }
        }

    private suspend fun copyPreparedAudio(
        prepared: PreparedAudioExport,
        out: OutputStream,
        onProgress: (Long) -> Unit,
    ): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
        var copied = 0L
        if (prepared.source == AudioExportSource.CACHED) {
            val dataSource = CacheDataSource.Factory()
                .setCache(downloadCache)
                .setCacheWriteDataSinkFactory(null)
                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(streamHttpClient))
                .createDataSource()
            val contentLength: Long = prepared.contentLength ?: C.LENGTH_UNSET.toLong()
            val dataSpec = DataSpec.Builder()
                .setUri(prepared.songId.toUri())
                .setKey(prepared.songId)
                .setPosition(0L)
                .setLength(contentLength)
                .build()
            try {
                dataSource.open(dataSpec)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = dataSource.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    if (read > 0) {
                        out.write(buffer, 0, read)
                        copied += read
                        onProgress(copied)
                    }
                }
            } finally {
                runCatching { dataSource.close() }
            }
            return copied
        }

        val streamUrl = prepared.streamUrl
            ?: throw AudioExportException(AudioExportError.NOT_AVAILABLE, "No audio stream to save")
        val requestBuilder = okhttp3.Request.Builder().url(streamUrl).get()
        prepared.streamHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        if (prepared.contentLength != null && "&range=" !in streamUrl) {
            requestBuilder.header("Range", "bytes=0-${prepared.contentLength - 1}")
        }
        streamHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw AudioExportException(
                    error = when (response.code) {
                        403, 404, 410 -> AudioExportError.NOT_AVAILABLE
                        else -> AudioExportError.NETWORK
                    },
                    message = "Audio stream returned HTTP ${response.code}",
                )
            }
            val body = response.body
                ?: throw AudioExportException(AudioExportError.NOT_AVAILABLE, "Audio stream had no body")
            body.byteStream().use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    copied += read
                    onProgress(copied)
                }
            }
        }
        return copied
    }

    private suspend fun probeStreamContentLength(
        playbackData: InnerTubeXPlayer.PlaybackData,
    ): Long? {
        val request = okhttp3.Request.Builder()
            .get()
            .url(playbackData.streamUrl)
            .apply {
                playbackData.streamHeaders.forEach { (name, value) -> header(name, value) }
            }
            .header("Range", "bytes=0-0")
            .build()
        return try {
            streamHttpClient.newCall(request).execute().use { response ->
                downloadContentLength(
                    statusCode = response.code,
                    contentRange = response.header("Content-Range"),
                    contentLength = response.header("Content-Length"),
                )
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun queryDownloadedAudioNames(): Set<String> {
        val names = mutableSetOf<String>()
        // WebM (and any other format MediaStore.Audio rejects) is saved in
        // Downloads/Music/Sonet, so names must be checked there too or a
        // second export could reuse an existing name.
        queryNamesInFolder(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            "Music/Sonet/",
            names,
        )
        queryNamesInFolder(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "Download/Music/Sonet/",
            names,
        )
        return names
    }

    private fun queryNamesInFolder(
        collection: Uri,
        relativePath: String,
        names: MutableSet<String>,
    ) {
        runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(relativePath),
                null,
            )?.use { cursor ->
                val index = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (index >= 0) cursor.getString(index)?.let { names.add(it) }
                }
            }
        }
    }

    private fun mapExportError(error: Throwable): Throwable {
        if (error is AudioExportException) return error
        if (error is CancellationException) return error
        val message = error.message.orEmpty()
        return when {
            error is HttpDataSource.InvalidResponseCodeException &&
                (error.responseCode == 403 || error.responseCode == 404 || error.responseCode == 410) ->
                AudioExportException(AudioExportError.NOT_AVAILABLE, "Audio is not available for this song", error)
            error is IOException && ("ENOSPC" in message || "No space" in message) ->
                AudioExportException(AudioExportError.NO_SPACE, "Not enough storage space", error)
            error is IOException ->
                AudioExportException(AudioExportError.NETWORK, "Network error while saving audio", error)
            else -> AudioExportException(AudioExportError.UNKNOWN, "Could not save audio", error)
        }
    }

    fun release() {
        scope.cancel()
    }

    private fun removeFromPlayerCache(songId: String) {
        runCatching { playerCache.removeResource(songId) }
            .onFailure { Timber.tag(TAG).w(it, "Failed to remove downloaded song $songId from player cache") }
    }

    private fun Throwable?.isExpiredStreamError(): Boolean {
        var current = this
        while (current != null) {
            if (current is HttpDataSource.InvalidResponseCodeException &&
                (current.responseCode == 403 || current.responseCode == 410 || current.responseCode == 416)
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }
}

/**
 * Only (re)start a download that is absent, failed or stopped. In particular
 * QUEUED / DOWNLOADING / RESTARTING / REMOVING must NOT be re-added:
 * re-sending AddDownload for an in-flight id re-runs the expensive URL
 * resolve (playerResponse + format upsert) and can restart/reset its
 * progress — e.g. AlbumMenu/PlaylistMenu `songs.forEach { download(it) }`
 * or a double-tap while a song is already downloading.
 */
internal fun shouldPrepareDownload(downloadState: Int?): Boolean =
    downloadState == null ||
        downloadState == Download.STATE_FAILED ||
        downloadState == Download.STATE_STOPPED

internal fun downloadArtworkUrls(
    songArtwork: String?,
    albumArtwork: String?,
): List<String> = listOfNotNull(songArtwork, albumArtwork).filter(String::isNotBlank).distinct()

internal fun downloadContentLength(
    statusCode: Int,
    contentRange: String?,
    contentLength: String?,
): Long? {
    val rangePattern =
        when (statusCode) {
            206 -> PARTIAL_CONTENT_RANGE
            416 -> UNSATISFIED_CONTENT_RANGE
            else -> null
        }
    if (rangePattern != null) {
        return contentRange
            ?.trim()
            ?.let(rangePattern::matchEntire)
            ?.groupValues
            ?.get(1)
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
    }
    return if (statusCode == 200) contentLength?.toLongOrNull()?.takeIf { it > 0L } else null
}

private val PARTIAL_CONTENT_RANGE = Regex("""bytes\s+0-0/(\d+)""", RegexOption.IGNORE_CASE)
private val UNSATISFIED_CONTENT_RANGE = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE)
