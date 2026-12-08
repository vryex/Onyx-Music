package com.metrolist.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Mp4MetadataTest {
    @Test
    fun `metadata is appended to an existing ilst and old items survive`() {
        val mp4 = syntheticMp4(withUdta = true)
        val originalMoovSize = readU32(mp4, moovOffset(mp4)).toInt()
        val updated = addItunesMetadata(mp4, "Cigarettes out the Window", "TV Girl", "Who Really Cares")
        assertNotNull(updated)
        updated!!
        // Top-level atoms still walk exactly to the end of the file.
        assertEquals(updated.size, walkTopLevelAtoms(updated))
        val items = readItunesItems(updated)
        assertEquals("Cigarettes out the Window", items["©nam"])
        assertEquals("TV Girl", items["©ART"])
        assertEquals("TV Girl", items["aART"])
        assertEquals("Who Really Cares", items["©alb"])
        assertEquals("Lavf", items["©too"]) // the pre-existing item survives
        val newMoovSize = readU32(updated, moovOffset(updated)).toInt()
        assertEquals(originalMoovSize + (updated.size - mp4.size), newMoovSize)
    }

    @Test
    fun `spanish text survives as UTF-8`() {
        val updated = addItunesMetadata(
            syntheticMp4(withUdta = true),
            "Canción de la mañana",
            "Niño Jesús",
            "Álbum",
        )
        assertNotNull(updated)
        val items = readItunesItems(updated!!)
        assertEquals("Canción de la mañana", items["©nam"])
        assertEquals("Niño Jesús", items["©ART"])
        assertEquals("Álbum", items["©alb"])
    }

    @Test
    fun `udta is created when moov has none`() {
        val updated = addItunesMetadata(
            syntheticMp4(withUdta = false),
            "Song",
            "Artist",
            "Album",
        )
        assertNotNull(updated)
        val items = readItunesItems(updated!!)
        assertEquals("Song", items["©nam"])
        assertEquals("Artist", items["©ART"])
        assertEquals("Album", items["©alb"])
    }

    @Test
    fun `moov before media data is left untouched`() {
        // Growing moov there would shift the media data and invalidate
        // the chunk offsets stored inside moov.
        val ftyp = atom("ftyp", "isom".toByteArray(Charsets.US_ASCII))
        val moov = atom("moov", atom("mvhd", ByteArray(100)))
        val mdat = atom("mdat", byteArrayOf(1, 2, 3, 4))
        val mp4 = ftyp + moov + mdat
        assertNull(addItunesMetadata(mp4, "Song", "Artist", null))
    }

    @Test
    fun `garbage and empty metadata are rejected`() {
        assertNull(addItunesMetadata(byteArrayOf(1, 2, 3), "Song", "Artist", null))
        assertNull(addItunesMetadata(syntheticMp4(withUdta = true), "   ", "", null))
    }

    @Test
    fun `insert writes the file and keeps it playable`() {
        val file = File.createTempFile("mp4meta-test-", ".m4a").apply {
            writeBytes(syntheticMp4(withUdta = true))
        }
        try {
            assertTrue(insertMp4Metadata(file, "Song", "Artist", "Album"))
            val items = readItunesItems(file.readBytes())
            assertEquals("Song", items["©nam"])
            assertEquals("Artist", items["©ART"])
        } finally {
            file.delete()
        }
    }

    @Test
    fun `insert fails cleanly on a missing file`() {
        assertFalse(insertMp4Metadata(File("/nonexistent/song.m4a"), "Song", "Artist", null))
    }

    /** A minimal MP4: ftyp, mdat, moov (last) with an optional udta/meta/ilst holding a ©too item. */
    private fun syntheticMp4(withUdta: Boolean): ByteArray {
        val ftyp = atom("ftyp", "isom".toByteArray(Charsets.US_ASCII) + ByteArray(4) + "isom".toByteArray(Charsets.US_ASCII))
        val mdat = atom("mdat", byteArrayOf(1, 2, 3, 4))
        val mvhd = atom("mvhd", ByteArray(100))
        val moovPayload = if (withUdta) {
            val too = itunesItem(byteArrayOf(0xA9.toByte(), 't'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte()), "Lavf")
            val ilst = atom("ilst", too)
            val meta = atom("meta", ByteArray(4) + hdlrAtom() + ilst)
            mvhd + atom("udta", meta)
        } else {
            mvhd
        }
        val moov = atom("moov", moovPayload)
        return ftyp + mdat + moov
    }

    private fun hdlrAtom(): ByteArray {
        val hdlr = ByteArray(33)
        writeU32(hdlr, 0, hdlr.size.toLong())
        "hdlr".toByteArray(Charsets.US_ASCII).copyInto(hdlr, 4)
        "mdir".toByteArray(Charsets.US_ASCII).copyInto(hdlr, 16)
        return hdlr
    }

    private fun itunesItem(type: ByteArray, text: String): ByteArray {
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val data = ByteArray(16 + textBytes.size)
        writeU32(data, 0, data.size.toLong())
        "data".toByteArray(Charsets.US_ASCII).copyInto(data, 4)
        writeU32(data, 8, 1)
        writeU32(data, 12, 0)
        textBytes.copyInto(data, 16)
        val item = ByteArray(8 + data.size)
        writeU32(item, 0, item.size.toLong())
        type.copyInto(item, 4)
        data.copyInto(item, 8)
        return item
    }

    /** Reads the iTunes items out of a file's moov/udta/meta/ilst. */
    private fun readItunesItems(mp4: ByteArray): Map<String, String> {
        val moov = findAtom(mp4, 0, mp4.size, "moov") ?: return emptyMap()
        val udta = findAtom(mp4, moov.first + 8, moov.last + 1, "udta") ?: return emptyMap()
        val meta = findAtom(mp4, udta.first + 8, udta.last + 1, "meta") ?: return emptyMap()
        val ilst = findAtom(mp4, meta.first + 12, meta.last + 1, "ilst") ?: return emptyMap()
        val items = mutableMapOf<String, String>()
        var offset = ilst.first + 8
        while (offset + 8 <= ilst.last + 1) {
            val size = readU32(mp4, offset).toInt()
            val type = mp4.copyOfRange(offset + 4, offset + 8).toString(Charsets.ISO_8859_1)
            val data = findAtom(mp4, offset + 8, offset + size, "data")
            if (data != null) {
                val text = mp4.copyOfRange(data.first + 16, data.last + 1).toString(Charsets.UTF_8)
                items[type] = text
            }
            offset += size
        }
        return items
    }

    private fun findAtom(bytes: ByteArray, start: Int, end: Int, type: String): IntRange? {
        var offset = start
        while (offset + 8 <= end) {
            val size = readU32(bytes, offset).toInt()
            if (size < 8 || offset + size > end) return null
            if (bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.US_ASCII) == type) {
                return offset until offset + size
            }
            offset += size
        }
        return null
    }

    /** Walks the top-level atoms and returns the offset just past the last one. */
    private fun walkTopLevelAtoms(mp4: ByteArray): Int {
        var offset = 0
        while (offset + 8 <= mp4.size) {
            val size = readU32(mp4, offset).toInt()
            if (size < 8) return offset
            offset += size
        }
        return offset
    }

    private fun moovOffset(mp4: ByteArray): Int =
        findAtom(mp4, 0, mp4.size, "moov")?.first ?: -1

    private fun atom(type: String, payload: ByteArray): ByteArray {
        val result = ByteArray(8 + payload.size)
        writeU32(result, 0, result.size.toLong())
        type.toByteArray(Charsets.US_ASCII).copyInto(result, 4)
        payload.copyInto(result, 8)
        return result
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    private fun writeU32(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }
}
