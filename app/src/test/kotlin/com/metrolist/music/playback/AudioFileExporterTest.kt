package com.metrolist.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioFileExporterTest {
    @Test
    fun `AAC in MP4 is saved as m4a`() {
        assertEquals(
            AudioExportFormat(mimeType = "audio/mp4", extension = "m4a"),
            resolveAudioExportFormat("audio/mp4; codecs=\"mp4a.40.2\"", "mp4a.40.2"),
        )
    }

    @Test
    fun `Opus in WebM is saved as webm and Opus in Ogg as ogg`() {
        assertEquals(
            AudioExportFormat(mimeType = "audio/webm", extension = "webm"),
            resolveAudioExportFormat("audio/webm", "opus"),
        )
        assertEquals(
            AudioExportFormat(mimeType = "audio/ogg", extension = "ogg"),
            resolveAudioExportFormat("audio/ogg", "opus"),
        )
    }

    @Test
    fun `webm is not insertable into MediaStore Audio, common audio types are`() {
        // Regression test: audio/webm crashed "Guardar audio como archivo"
        // with IllegalArgumentException("Unsupported MIME type audio/webm")
        // on Android 16, because Android classifies .webm as video.
        // Omitting MIME_TYPE does not help either: the provider derives
        // video/webm from the extension and rejects that too. Such
        // formats must go to MediaStore.Downloads instead.
        assertEquals(false, isSupportedAudioMediaStoreMime("audio/webm"))
        assertEquals(false, isSupportedAudioMediaStoreMime("audio/opus"))
        assertEquals(false, isSupportedAudioMediaStoreMime("video/webm"))
        assertEquals(false, isSupportedAudioMediaStoreMime(""))
        assertEquals(true, isSupportedAudioMediaStoreMime("audio/mp4"))
        assertEquals(true, isSupportedAudioMediaStoreMime("audio/mpeg"))
        assertEquals(true, isSupportedAudioMediaStoreMime("audio/flac"))
        assertEquals(true, isSupportedAudioMediaStoreMime("audio/ogg"))
        assertEquals(true, isSupportedAudioMediaStoreMime("audio/aac"))
        assertEquals(true, isSupportedAudioMediaStoreMime("Audio/MP4"))
    }

    @Test
    fun `webm, ogg and flac are transcoded to m4a, other formats are saved as-is`() {
        val webm = AudioExportFormat(mimeType = "audio/webm", extension = "webm")
        val ogg = AudioExportFormat(mimeType = "audio/ogg", extension = "ogg")
        val m4a = AudioExportFormat(mimeType = "audio/mp4", extension = "m4a")
        val mp3 = AudioExportFormat(mimeType = "audio/mpeg", extension = "mp3")
        val flac = AudioExportFormat(mimeType = "audio/flac", extension = "flac")
        val aac = AudioExportFormat(mimeType = "audio/aac", extension = "aac")
        assertEquals(true, needsAudioTranscoding(webm))
        assertEquals(true, needsAudioTranscoding(ogg))
        assertEquals(m4a, resolveExportOutputFormat(webm))
        assertEquals(m4a, resolveExportOutputFormat(ogg))
        assertEquals(false, needsAudioTranscoding(m4a))
        assertEquals(false, needsAudioTranscoding(mp3))
        assertEquals(true, needsAudioTranscoding(flac))
        assertEquals(false, needsAudioTranscoding(aac))
        assertEquals(m4a, resolveExportOutputFormat(m4a))
        assertEquals(mp3, resolveExportOutputFormat(mp3))
        assertEquals(m4a, resolveExportOutputFormat(flac))
        assertEquals(aac, resolveExportOutputFormat(aac))
        // The transcoded output must be insertable into MediaStore.Audio:
        // this is what the audio/webm crash was about.
        assertEquals(
            true,
            isSupportedAudioMediaStoreMime(resolveExportOutputFormat(webm).mimeType),
        )
    }

    @Test
    fun `transcoded output is named with the m4a extension`() {
        assertEquals(
            "Artist - Title.m4a",
            suggestedAudioFileName(
                artists = listOf("Artist"),
                title = "Title",
                format = resolveExportOutputFormat(
                    AudioExportFormat(mimeType = "audio/webm", extension = "webm"),
                ),
            ),
        )
    }

    @Test
    fun `format choice decides the output for a webm song`() {
        val webm = AudioExportFormat(mimeType = "audio/webm", extension = "webm")
        val m4a = AudioExportFormat(mimeType = "audio/mp4", extension = "m4a")
        val mp3 = AudioExportFormat(mimeType = "audio/mpeg", extension = "mp3")
        assertEquals(webm, resolveExportOutputFormat(webm, AudioExportFormatChoice.ORIGINAL))
        assertEquals(m4a, resolveExportOutputFormat(webm, AudioExportFormatChoice.M4A))
        assertEquals(mp3, resolveExportOutputFormat(webm, AudioExportFormatChoice.MP3))
        assertEquals(false, needsAudioTranscoding(webm, AudioExportFormatChoice.ORIGINAL))
        assertEquals(true, needsAudioTranscoding(webm, AudioExportFormatChoice.M4A))
        assertEquals(true, needsAudioTranscoding(webm, AudioExportFormatChoice.MP3))
        // Both transcoded outputs must be insertable into MediaStore.Audio:
        // this is what the audio/webm crash was about.
        assertEquals(
            true,
            isSupportedAudioMediaStoreMime(
                resolveExportOutputFormat(webm, AudioExportFormatChoice.M4A).mimeType,
            ),
        )
        assertEquals(
            true,
            isSupportedAudioMediaStoreMime(
                resolveExportOutputFormat(webm, AudioExportFormatChoice.MP3).mimeType,
            ),
        )
    }

    @Test
    fun `format choice decides the output for ogg and flac sources`() {
        val ogg = AudioExportFormat(mimeType = "audio/ogg", extension = "ogg")
        val flac = AudioExportFormat(mimeType = "audio/flac", extension = "flac")
        val m4a = AudioExportFormat(mimeType = "audio/mp4", extension = "m4a")
        val mp3 = AudioExportFormat(mimeType = "audio/mpeg", extension = "mp3")
        assertEquals(ogg, resolveExportOutputFormat(ogg, AudioExportFormatChoice.ORIGINAL))
        assertEquals(m4a, resolveExportOutputFormat(ogg, AudioExportFormatChoice.M4A))
        assertEquals(mp3, resolveExportOutputFormat(ogg, AudioExportFormatChoice.MP3))
        assertEquals(flac, resolveExportOutputFormat(flac, AudioExportFormatChoice.ORIGINAL))
        assertEquals(m4a, resolveExportOutputFormat(flac, AudioExportFormatChoice.M4A))
        assertEquals(mp3, resolveExportOutputFormat(flac, AudioExportFormatChoice.MP3))
    }

    @Test
    fun `a lossy source is never re-encoded into another lossy codec`() {
        val m4a = AudioExportFormat(mimeType = "audio/mp4", extension = "m4a")
        val mp3 = AudioExportFormat(mimeType = "audio/mpeg", extension = "mp3")
        val aac = AudioExportFormat(mimeType = "audio/aac", extension = "aac")
        assertEquals(m4a, resolveExportOutputFormat(m4a, AudioExportFormatChoice.MP3))
        assertEquals(mp3, resolveExportOutputFormat(mp3, AudioExportFormatChoice.M4A))
        assertEquals(aac, resolveExportOutputFormat(aac, AudioExportFormatChoice.M4A))
        assertEquals(aac, resolveExportOutputFormat(aac, AudioExportFormatChoice.MP3))
        assertEquals(m4a, resolveExportOutputFormat(m4a, AudioExportFormatChoice.M4A))
        assertEquals(mp3, resolveExportOutputFormat(mp3, AudioExportFormatChoice.MP3))
    }

    @Test
    fun `stored format choice falls back to m4a when unknown`() {
        assertEquals(
            AudioExportFormatChoice.ORIGINAL,
            AudioExportFormatChoice.fromStoredName("ORIGINAL"),
        )
        assertEquals(
            AudioExportFormatChoice.M4A,
            AudioExportFormatChoice.fromStoredName("M4A"),
        )
        assertEquals(
            AudioExportFormatChoice.MP3,
            AudioExportFormatChoice.fromStoredName("MP3"),
        )
        assertEquals(AudioExportFormatChoice.M4A, AudioExportFormatChoice.fromStoredName(null))
        assertEquals(AudioExportFormatChoice.M4A, AudioExportFormatChoice.fromStoredName("bogus"))
    }

    @Test
    fun `saved name and mime match the chosen format`() {
        val webm = AudioExportFormat(mimeType = "audio/webm", extension = "webm")
        assertEquals(
            "Artist - Title.webm",
            suggestedAudioFileName(
                artists = listOf("Artist"),
                title = "Title",
                format = resolveExportOutputFormat(webm, AudioExportFormatChoice.ORIGINAL),
            ),
        )
        assertEquals(
            "Artist - Title.mp3",
            suggestedAudioFileName(
                artists = listOf("Artist"),
                title = "Title",
                format = resolveExportOutputFormat(webm, AudioExportFormatChoice.MP3),
            ),
        )
        assertEquals(
            "audio/mpeg",
            resolveExportOutputFormat(webm, AudioExportFormatChoice.MP3).mimeType,
        )
        assertEquals(
            "audio/mp4",
            resolveExportOutputFormat(webm, AudioExportFormatChoice.M4A).mimeType,
        )
    }

    @Test
    fun `unknown formats are not exportable`() {
        assertNull(resolveAudioExportFormat("video/mp4", "avc1.640028"))
        assertNull(resolveAudioExportFormat(null, null))
        assertNull(resolveAudioExportFormat("audio/x-unknown", ""))
    }

    @Test
    fun `suggested name is Artist - Title with the real extension`() {
        assertEquals(
            "1tbsp - Song Title.m4a",
            suggestedAudioFileName(
                artists = listOf("1tbsp"),
                title = "Song Title",
                format = AudioExportFormat(mimeType = "audio/mp4", extension = "m4a"),
            ),
        )
    }

    @Test
    fun `illegal filename characters are removed`() {
        assertEquals(
            "Artist - Title- Live.webm",
            suggestedAudioFileName(
                artists = listOf("Artist"),
                title = "Title: Live?",
                format = AudioExportFormat(mimeType = "audio/webm", extension = "webm"),
            ),
        )
    }

    @Test
    fun `a second copy never overwrites the first`() {
        val existing = setOf("Artist - Title.m4a")
        assertEquals(
            "Artist - Title_1.m4a",
            uniqueFileName("Artist - Title.m4a", existing),
        )
        assertEquals(
            "Artist - Title_2.m4a",
            uniqueFileName("Artist - Title.m4a", existing + "Artist - Title_1.m4a"),
        )
        assertEquals(
            "Artist - Title.m4a",
            uniqueFileName("Artist - Title.m4a", emptySet()),
        )
    }

    @Test
    fun `bundled LAME wins, vendor encoder is the fallback, none means no MP3`() {
        assertEquals(Mp3Encoder.LAME, selectMp3Encoder(lameAvailable = true, vendorAvailable = true))
        assertEquals(Mp3Encoder.LAME, selectMp3Encoder(lameAvailable = true, vendorAvailable = false))
        assertEquals(Mp3Encoder.VENDOR, selectMp3Encoder(lameAvailable = false, vendorAvailable = true))
        assertEquals(Mp3Encoder.NONE, selectMp3Encoder(lameAvailable = false, vendorAvailable = false))
    }
}
