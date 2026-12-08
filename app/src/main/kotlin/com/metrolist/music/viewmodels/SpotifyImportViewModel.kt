package com.metrolist.music.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.spotify.SpotifyFailure
import com.metrolist.music.spotify.SpotifyImportException
import com.metrolist.music.spotify.SpotifyImportProgress
import com.metrolist.music.spotify.SpotifyImportManager
import com.metrolist.music.spotify.SpotifyImportForegroundService
import com.metrolist.music.spotify.SpotifyImportPhase
import com.metrolist.music.spotify.SpotifyPlaylistClient
import com.metrolist.music.spotify.SpotifyTrack
import com.metrolist.music.spotify.parseSpotifyPlaylistId
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SpotifyImportState(
    val playlistLink: String = "", val playlistName: String = "", val validSongs: Int = 0, val skippedRows: Int = 0, val preview: List<String> = emptyList(),
    val busy: Boolean = false, val loading: Boolean = false, val complete: Boolean = false, val cancelled: Boolean = false,
    val pendingSongs: Int? = null,
    val resumable: Boolean = false, val backgroundImport: Boolean = false,
    val error: SpotifyFailure? = null, val progress: SpotifyImportProgress = SpotifyImportProgress(),
)

@HiltViewModel
class SpotifyImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: SpotifyImportManager,
    database: MusicDatabase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SpotifyImportState())
    val state = mutableState.asStateFlow()
    val likedCount = database.likedSongsCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    private var job: Job? = null
    private var tracks: List<SpotifyTrack> = emptyList()
    private var previewActive = false
    private var sourceLoading = false
    private var localeTag = ""

    init {
        viewModelScope.launch {
            manager.awaitRestored()
            manager.state.collect { snapshot ->
                if (snapshot.id.isNotBlank() && !previewActive && !sourceLoading) {
                    mutableState.update { it.copy(playlistName = snapshot.fileName,
                        validSongs = snapshot.progress.total, skippedRows = snapshot.skippedRows,
                        preview = snapshot.remaining.take(5).map { track -> "${track.title} — ${track.artists.joinToString()}" },
                        busy = snapshot.active, loading = false,
                        complete = snapshot.phase == SpotifyImportPhase.COMPLETE,
                        cancelled = snapshot.phase == SpotifyImportPhase.CANCELLED,
                        resumable = snapshot.phase == SpotifyImportPhase.PAUSED,
                        backgroundImport = snapshot.active, pendingSongs = snapshot.remaining.size,
                        error = snapshot.failure, progress = snapshot.progress) }
                } else if (snapshot.id.isBlank() && snapshot.failure != null && !previewActive && !sourceLoading) {
                    mutableState.update { it.copy(error = snapshot.failure) }
                }
            }
        }
    }

    fun setLocale(languageTag: String) {
        localeTag = languageTag
        manager.setLocale(languageTag)
    }

    /**
     * Loads a public playlist from its link, with no Spotify account:
     * the playlist id comes from the pasted link and the track list
     * from the playlist's public page. A bad link is a plain input
     * error, not a fetch, so it never touches the network.
     */
    fun loadPlaylist(link: String) {
        if (job?.isActive == true || manager.state.value.active) return
        val playlistId = parseSpotifyPlaylistId(link)
        if (playlistId == null) {
            mutableState.update { it.copy(playlistLink = link, error = SpotifyFailure.INVALID_LINK) }
            return
        }
        com.metrolist.music.utils.YouTubeConnectionDiagnostics.clear("import")
        sourceLoading = true
        mutableState.value = state.value.copy(playlistLink = link, busy = true, loading = true, cancelled = false, error = null)
        job = viewModelScope.launch {
            try {
                val playlist = withContext(Dispatchers.IO) { SpotifyPlaylistClient().loadPlaylist(playlistId) }
                tracks = playlist.tracks
                previewActive = true
                mutableState.value = state.value.copy(playlistName = playlist.name,
                    complete = false, resumable = false, backgroundImport = false, pendingSongs = null, progress = SpotifyImportProgress(),
                    validSongs = tracks.size, skippedRows = playlist.skipped,
                    preview = tracks.take(5).map { "${it.title} — ${it.artists.joinToString()}" })
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                mutableState.value = state.value.copy(error = (error as? SpotifyImportException)?.reason ?: SpotifyFailure.RESPONSE)
            } finally {
                sourceLoading = false
                mutableState.value = state.value.copy(busy = false, loading = false)
            }
        }
    }

    fun import() {
        if (job?.isActive == true || manager.state.value.active) return
        if (previewActive && tracks.isEmpty()) return
        if (!previewActive && manager.state.value.remaining.isEmpty()) return
        com.metrolist.music.utils.YouTubeConnectionDiagnostics.clear("import")
        job = viewModelScope.launch {
            try {
                if (previewActive) {
                    val preview = state.value
                    val prepared = withContext(Dispatchers.IO) {
                        manager.prepare(tracks, preview.playlistName, true, preview.skippedRows, localeTag)
                    }
                    if (!prepared) return@launch
                    previewActive = false
                }
                SpotifyImportForegroundService.start(context, localeTag)
            } catch (cancelled: CancellationException) {
                manager.requestStop(paused = true)
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(error = SpotifyFailure.RESPONSE) }
                manager.requestStop(paused = true, failure = SpotifyFailure.RESPONSE)
            }
        }
    }

    fun pause() {
        manager.requestStop(paused = true)
    }

    fun cancel() {
        job?.cancel()
        if (manager.state.value.active) manager.requestStop(paused = false)
        else mutableState.value = state.value.copy(cancelled = true)
    }
}
