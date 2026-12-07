/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import android.net.Uri
import java.io.IOException

/** The container / codec a stream can be saved as, without any transcoding. */
data class AudioExportFormat(
    val mimeType: String,
    val extension: String,
)

enum class AudioExportSource {
    /** A complete offline download, read back through the download cache. */
    CACHED,

    /** A freshly resolved YouTube Music audio stream, copied over HTTP. */
    STREAM,
}

enum class AudioExportError {
    NOT_AVAILABLE,
    NETWORK,
    NO_SPACE,
    CANCELLED,
    UNKNOWN,
}

enum class AudioExportStatus {
    PREPARING,
    EXPORTING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class AudioExportState(
    val status: AudioExportStatus,
    val bytesCopied: Long = 0L,
    val totalBytes: Long? = null,
    val outputUri: Uri? = null,
    val error: AudioExportError? = null,
    /** The format the saved file is actually in; null until the export finishes. */
    val outputFormat: AudioExportFormat? = null,
    /** True when MP3 was chosen but the phone has no MP3 encoder, so M4A was saved instead. */
    val mp3FallbackToM4a: Boolean = false,
)

/** A resolved audio source, ready to be copied to a user-chosen destination. */
data class PreparedAudioExport(
    val songId: String,
    val format: AudioExportFormat,
    val contentLength: Long?,
    val source: AudioExportSource,
    val streamUrl: String? = null,
    val streamHeaders: Map<String, String> = emptyMap(),
    /** Epoch millis after which [streamUrl] must be re-resolved. Null for cached audio. */
    val expiresAtMillis: Long? = null,
) {
    val isExpired: Boolean
        get() = expiresAtMillis != null && System.currentTimeMillis() >= expiresAtMillis
}

/** Thrown / returned when an export fails, so the UI can explain the cause. */
class AudioExportException(
    val error: AudioExportError,
    message: String? = null,
    cause: Throwable? = null,
) : IOException(message ?: error.name, cause)

/**
 * Maps a stream's MIME type and codecs to the file format it already is.
 * No transcoding is offered: MP3 is only returned when the source really is
 * MP3, so a saved file is always the original, playable audio.
 *
 * AAC in an MP4 container is saved as `.m4a`; Opus is saved as `.webm` when
 * it arrives in WebM and as `.ogg` when it arrives in Ogg, because the
 * container — not just the codec — decides the extension a player expects.
 */
fun resolveAudioExportFormat(
    mimeType: String?,
    codecs: String?,
): AudioExportFormat? {
    val rawMime = mimeType?.trim().orEmpty()
    if (rawMime.isBlank()) return null
    val mime = rawMime.substringBefore(";").trim().lowercase()
    val codec =
        codecs?.trim()?.removeSurrounding("\"")?.lowercase().orEmpty()
            .ifBlank {
                rawMime.substringAfter("codecs=", missingDelimiterValue = "")
                    .substringBefore(";").trim().removeSurrounding("\"").lowercase()
            }
    return when {
        mime == "audio/mp4" || mime == "audio/x-m4a" ->
            AudioExportFormat(mimeType = "audio/mp4", extension = "m4a")
        mime == "audio/webm" && codec.contains("opus") ->
            AudioExportFormat(mimeType = "audio/webm", extension = "webm")
        mime == "audio/webm" ->
            AudioExportFormat(mimeType = "audio/webm", extension = "webm")
        mime == "audio/ogg" || mime == "application/ogg" ->
            AudioExportFormat(mimeType = "audio/ogg", extension = "ogg")
        mime == "audio/mpeg" ->
            AudioExportFormat(mimeType = "audio/mpeg", extension = "mp3")
        mime == "audio/flac" || mime == "audio/x-flac" ->
            AudioExportFormat(mimeType = "audio/flac", extension = "flac")
        mime == "audio/aac" ->
            AudioExportFormat(mimeType = "audio/aac", extension = "aac")
        else -> null
    }
}

private val ILLEGAL_FILENAME_CHARS = Regex("""[/\\:*?"<>|]""")
private val CONTROL_CHARS = Regex("""[\u0000-\u001F\u007F]""")

/**
 * MIME types MediaStore.Audio accepts on insert. Android's media table
 * classifies `.webm` as video (`video/webm`), so `audio/webm` is not a
 * recognised audio MIME type: inserting it into MediaStore.Audio throws
 * `IllegalArgumentException("Unsupported MIME type audio/webm")` — seen on
 * Android 16 (Xiaomi POCO F7) when saving an Opus/WebM song. The same
 * applies to any MIME type not in this list (e.g. `audio/opus`).
 *
 * Files with an unsupported MIME type must go to MediaStore.Downloads
 * instead, which accepts any MIME type — never relabel a file with a
 * different MIME type to sneak it past the check, and never rely on
 * omitting MIME_TYPE: the provider derives `video/webm` from the `.webm`
 * extension and rejects that against the Audio collection too.
 */
private val SUPPORTED_AUDIO_MEDIASTORE_MIME_TYPES =
    setOf(
        "audio/mp4",
        "audio/mpeg",
        "audio/flac",
        "audio/ogg",
        "audio/aac",
    )

/** Whether [mimeType] can be inserted into MediaStore.Audio as-is. */
fun isSupportedAudioMediaStoreMime(mimeType: String): Boolean =
    mimeType.trim().lowercase() in SUPPORTED_AUDIO_MEDIASTORE_MIME_TYPES

/** The M4A (AAC in an MP4 container) "Save audio as file" produces by transcoding. */
val M4A_EXPORT_FORMAT = AudioExportFormat(mimeType = "audio/mp4", extension = "m4a")

/** The MP3 "Save audio as file" produces by transcoding. */
val MP3_EXPORT_FORMAT = AudioExportFormat(mimeType = "audio/mpeg", extension = "mp3")

/**
 * What "Save audio as file" should save. Stored in DataStore under
 * [com.metrolist.music.constants.AudioExportFormatKey], so the choice
 * survives app restarts and applies to both "Save to Downloads" and
 * "Choose location".
 */
enum class AudioExportFormatChoice {
    /** Save the stream exactly as it arrives: no re-encode, no quality lost. */
    ORIGINAL,

    /** Transcode to AAC in an MP4 container (.m4a) when the source needs it. */
    M4A,

    /** Transcode to MP3 when the source needs it. */
    MP3,
    ;

    companion object {
        /** Unknown or missing stored values fall back to M4A, the previous behaviour. */
        fun fromStoredName(name: String?): AudioExportFormatChoice =
            entries.find { it.name == name } ?: M4A
    }
}

/**
 * Whether saving [format] as-is would leave the user with a file most
 * players cannot open. Opus arrives in WebM or Ogg — containers Android
 * plays fine, but many music players, car stereos and other phones do
 * not. Those are transcoded to the chosen format instead. MP3, M4A, FLAC
 * and raw AAC are already in a widely playable container and are saved
 * unchanged, with no quality lost to a pointless re-encode.
 *
 * A lossless FLAC source is transcoded to the chosen format too: that is
 * a real conversion the user asked for, not a lossy-to-lossy re-encode.
 * A lossy source in a different container (MP3 when M4A was chosen, or
 * M4A when MP3 was chosen) is kept as-is instead — re-encoding lossy
 * audio into another lossy codec only throws quality away.
 */
fun needsAudioTranscoding(
    format: AudioExportFormat,
    choice: AudioExportFormatChoice,
): Boolean = resolveExportOutputFormat(format, choice) != format

/** Previous behaviour: transcode to M4A. Kept for existing callers and tests. */
fun needsAudioTranscoding(format: AudioExportFormat): Boolean =
    needsAudioTranscoding(format, AudioExportFormatChoice.M4A)

/**
 * The format a saved file will actually be in, given the user's [choice].
 * Pure, so the menu can show the real output name before the user picks
 * a location, and the download path can pick the right MediaStore
 * collection for it.
 */
fun resolveExportOutputFormat(
    format: AudioExportFormat,
    choice: AudioExportFormatChoice,
): AudioExportFormat {
    if (choice == AudioExportFormatChoice.ORIGINAL) return format
    val target =
        if (choice == AudioExportFormatChoice.M4A) M4A_EXPORT_FORMAT else MP3_EXPORT_FORMAT
    return when {
        format == target -> format
        format.extension == "webm" ||
            format.extension == "ogg" ||
            format.extension == "flac" -> target
        else -> format
    }
}

/** Previous behaviour: transcode to M4A. Kept for existing callers and tests. */
fun resolveExportOutputFormat(format: AudioExportFormat): AudioExportFormat =
    resolveExportOutputFormat(format, AudioExportFormatChoice.M4A)

/** Removes characters a filesystem / MediaStore display name cannot contain. */
fun sanitizeAudioFileName(name: String): String {
    val cleaned =
        name
            .replace(ILLEGAL_FILENAME_CHARS, "-")
            .replace(CONTROL_CHARS, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.', ' ', '-')
    return cleaned.take(120).trim('.', ' ', '-').ifBlank { "Unknown" }
}

/** "Artist - Title" with the real extension, e.g. "1tbsp - Song.m4a". */
fun suggestedAudioFileName(
    artists: List<String>,
    title: String,
    format: AudioExportFormat,
): String {
    val artistPart =
        artists.map { it.trim() }.filter { it.isNotBlank() }.joinToString(", ")
            .ifBlank { "Unknown artist" }
    val base = sanitizeAudioFileName("$artistPart - ${title.ifBlank { "Unknown title" }}")
    return "$base.${format.extension}"
}

fun suggestedAudioFileName(
    artistText: String,
    title: String,
    format: AudioExportFormat,
): String = suggestedAudioFileName(
    artists = artistText.split(",").map { it.trim() },
    title = title,
    format = format,
)

/**
 * Returns a name that does not collide with [existingNames], appending
 * `_1`, `_2`, … before the extension, so a second copy never overwrites
 * the first one by accident.
 */
fun uniqueFileName(
    suggested: String,
    existingNames: Set<String>,
): String {
    if (suggested !in existingNames) return suggested
    val base = suggested.substringBeforeLast('.', suggested)
    val extension = suggested.substringAfterLast('.', "")
    var counter = 1
    while (true) {
        val candidate =
            if (extension.isNotEmpty() && extension != suggested) {
                "${base}_$counter.$extension"
            } else {
                "${base}_$counter"
            }
        if (candidate !in existingNames) return candidate
        counter++
    }
}
