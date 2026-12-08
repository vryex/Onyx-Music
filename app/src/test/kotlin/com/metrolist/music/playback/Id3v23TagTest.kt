package com.metrolist.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Id3v23TagTest {
    @Test
    fun `empty metadata builds no tag`() {
        assertEquals(0, buildId3v23Tag("", "  ", null).size)
        assertEquals(0, buildId3v23Tag("   ", "", " ").size)
    }

    @Test
    fun `tag has ID3v2_3 header and the three text frames`() {
        val tag = buildId3v23Tag("Cigarettes out the Window", "TV Girl", "Who Really Cares")
        assertEquals("ID3", tag.copyOfRange(0, 3).toString(Charsets.US_ASCII))
        assertEquals(3, tag[3].toInt()) // ID3v2.3
        assertEquals(0, tag[4].toInt()) // revision
        assertEquals(0, tag[5].toInt()) // flags
        // Syncsafe header size equals the payload size, and every
        // size byte is a proper syncsafe byte (top bit clear).
        val payloadSize = readSyncSafeInt(tag, 6)
        assertEquals(tag.size - 10, payloadSize)
        assertTrue(tag.slice(6..9).all { (it.toInt() and 0x80) == 0 })
        val frames = readFrames(tag)
        assertEquals("Cigarettes out the Window", frames["TIT2"])
        assertEquals("TV Girl", frames["TPE1"])
        assertEquals("Who Really Cares", frames["TALB"])
    }

    @Test
    fun `spanish text survives UTF-16 round trip`() {
        val tag = buildId3v23Tag("Canción de la mañana", "Niño Jesús", "Álbum")
        val frames = readFrames(tag)
        assertEquals("Canción de la mañana", frames["TIT2"])
        assertEquals("Niño Jesús", frames["TPE1"])
        assertEquals("Álbum", frames["TALB"])
    }

    @Test
    fun `album omitted when blank`() {
        val tag = buildId3v23Tag("Song", "Artist", null)
        val frames = readFrames(tag)
        assertEquals("Song", frames["TIT2"])
        assertEquals("Artist", frames["TPE1"])
        assertFalse(frames.containsKey("TALB"))
    }

    @Test
    fun `prepend writes tag before audio and keeps the audio bytes`() {
        val file = File.createTempFile("id3-test-", ".mp3").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 2, 3, 4, 5))
        }
        try {
            assertTrue(prependId3v23Tag(file, "Song", "Artist", "Album"))
            val bytes = file.readBytes()
            assertEquals("ID3", bytes.copyOfRange(0, 3).toString(Charsets.US_ASCII))
            val payloadSize = readSyncSafeInt(bytes, 6)
            assertEquals(10 + payloadSize + 7, bytes.size)
            val audio = bytes.copyOfRange(10 + payloadSize, bytes.size)
            assertTrue(audio.contentEquals(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 2, 3, 4, 5)))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `prepend does not stack a second tag`() {
        val file = File.createTempFile("id3-test-", ".mp3").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 2, 3))
        }
        try {
            assertTrue(prependId3v23Tag(file, "Song", "Artist", null))
            val once = file.readBytes()
            assertTrue(prependId3v23Tag(file, "Other", "Other", null))
            assertTrue(file.readBytes().contentEquals(once))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `prepend fails on a missing or empty file`() {
        assertFalse(prependId3v23Tag(File("/nonexistent/song.mp3"), "Song", "Artist", null))
        val empty = File.createTempFile("id3-test-", ".mp3")
        try {
            assertFalse(prependId3v23Tag(empty, "Song", "Artist", null))
        } finally {
            empty.delete()
        }
    }

    /** Reads the text frames of an ID3v2.3 tag into id -> text. */
    private fun readFrames(tag: ByteArray): Map<String, String> {
        val frames = mutableMapOf<String, String>()
        var offset = 10
        val end = 10 + readSyncSafeInt(tag, 6)
        while (offset + 10 <= end) {
            val id = tag.copyOfRange(offset, offset + 4).toString(Charsets.US_ASCII)
            if (id[0] == '\u0000') break
            val size = readIntBE(tag, offset + 4)
            val encoding = tag[offset + 10].toInt()
            val textBytes = tag.copyOfRange(offset + 11, offset + 10 + size)
            frames[id] = when (encoding) {
                1 -> textBytes.toString(Charsets.UTF_16)
                else -> textBytes.toString(Charsets.ISO_8859_1)
            }
            offset += 10 + size
        }
        return frames
    }

    private fun readSyncSafeInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)

    private fun readIntBE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
}
