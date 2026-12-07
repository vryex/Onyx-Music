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
}
