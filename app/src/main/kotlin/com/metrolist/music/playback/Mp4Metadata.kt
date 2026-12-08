/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import java.io.File

/**
 * Inserts iTunes-style metadata atoms (©nam, ©ART, aART, ©alb) into an
 * MP4 file, pure Kotlin with no Android dependency so it is
 * unit-testable on the JVM.
 *
 * MediaMuxer cannot write metadata — there is no API for it — so the
 * atoms are added to the file after muxing, before it is copied to
 * its destination. YouTube streams carry no tags, so without this an
 * exported M4A shows up in other players with no title, artist or
 * album.
 *
 * The surgery only ever grows the `moov` atom, and only when `moov`
 * is the last top-level atom (MediaMuxer's default: it writes `moov`
 * after the media data). Growing `moov` anywhere else would shift
 * the media data and invalidate the chunk offsets stored inside it,
 * so any unexpected structure bails out and leaves the file exactly
 * as it was — a file without embedded tags is still a playable file,
 * and the MediaStore columns carry the same metadata for the system
 * library. Only 32-bit atom sizes are handled; files are a few MB,
 * so 64-bit sizes never occur in practice.
 */

private const val ATOM_HEADER_SIZE = 8

/** Builds the concatenated iTunes metadata item atoms for the given values, or an empty array. */
internal fun buildItunesItems(title: String, artist: String, album: String?): ByteArray {
    val items = mutableListOf<ByteArray>()
    if (title.isNotBlank()) {
        items.add(buildMetadataItem(byteArrayOf(0xA9.toByte(), 'n'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte()), title))
    }
    if (artist.isNotBlank()) {
        items.add(buildMetadataItem(byteArrayOf(0xA9.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 'T'.code.toByte()), artist))
        items.add(buildMetadataItem(byteArrayOf('a'.code.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 'T'.code.toByte()), artist))
    }
    if (!album.isNullOrBlank()) {
        items.add(buildMetadataItem(byteArrayOf(0xA9.toByte(), 'a'.code.toByte(), 'l'.code.toByte(), 'b'.code.toByte()), album))
    }
    if (items.isEmpty()) return ByteArray(0)
    val result = ByteArray(items.sumOf { it.size })
    var offset = 0
    items.forEach { item ->
        item.copyInto(result, offset)
        offset += item.size
    }
    return result
}

/**
 * Returns a copy of [mp4] with the metadata atoms inserted, or null
 * when the file cannot be safely edited (no `moov`, `moov` not last,
 * 64-bit atom sizes, malformed atoms) or there is nothing to write.
 */
fun addItunesMetadata(mp4: ByteArray, title: String, artist: String, album: String?): ByteArray? {
    val items = buildItunesItems(title, artist, album)
    if (items.isEmpty()) return null
    // Find moov; it must be the last top-level atom.
    var offset = 0
    var moovRange: IntRange? = null
    while (offset + ATOM_HEADER_SIZE <= mp4.size) {
        val size = readU32(mp4, offset)
        if (size < ATOM_HEADER_SIZE || size == 1L || size > Int.MAX_VALUE) return null
        val end = offset + size.toInt()
        if (end > mp4.size) return null
        if (atomType(mp4, offset) == "moov") moovRange = offset until end
        offset = end
    }
    if (offset != mp4.size) return null
    val moov = moovRange ?: return null
    if (moov.last + 1 != mp4.size) return null
    val moovStart = moov.first
    val moovEnd = moov.last + 1
    val udta = findChildAtom(mp4, moovStart + ATOM_HEADER_SIZE, moovEnd, "udta")
        ?: run {
            val udtaAtom = buildAtom("udta", buildMetaAtom(items))
            return insertAt(mp4, moovEnd, udtaAtom, listOf(moovStart))
        }
    val meta = findChildAtom(mp4, udta.first + ATOM_HEADER_SIZE, udta.last + 1, "meta")
        ?: run {
            val metaAtom = buildMetaAtom(items)
            return insertAt(mp4, udta.last + 1, metaAtom, listOf(udta.first, moovStart))
        }
    // meta is a full box: 4 version/flags bytes follow its header.
    val ilst = findChildAtom(mp4, meta.first + ATOM_HEADER_SIZE + 4, meta.last + 1, "ilst")
        ?: run {
            val ilstAtom = buildAtom("ilst", items)
            return insertAt(mp4, meta.last + 1, ilstAtom, listOf(meta.first, udta.first, moovStart))
        }
    return insertAt(mp4, ilst.last + 1, items, listOf(ilst.first, meta.first, udta.first, moovStart))
}

/**
 * Inserts the metadata into an MP4 [file] in place. The file is
 * rewritten through a temporary file in the same directory and
 * renamed over the original, so a failure leaves the original
 * untouched. Returns false when tagging is impossible.
 */
fun insertMp4Metadata(file: File, title: String, artist: String, album: String?): Boolean {
    if (!file.isFile || file.length() == 0L) return false
    val original = try {
        file.readBytes()
    } catch (_: Exception) {
        return false
    }
    val updated = addItunesMetadata(original, title, artist, album) ?: return false
    val tempFile = File.createTempFile("mp4meta-", ".tmp", file.parentFile)
    return try {
        tempFile.writeBytes(updated)
        tempFile.renameTo(file)
    } catch (_: Exception) {
        runCatching { tempFile.delete() }
        false
    }
}

/** One metadata item: a `data` atom (UTF-8 text) inside an atom of [type]. */
private fun buildMetadataItem(type: ByteArray, text: String): ByteArray {
    val textBytes = text.toByteArray(Charsets.UTF_8)
    val data = ByteArray(16 + textBytes.size)
    writeU32(data, 0, (16 + textBytes.size).toLong())
    "data".toByteArray(Charsets.US_ASCII).copyInto(data, 4)
    writeU32(data, 8, 1) // type indicator: UTF-8 text
    writeU32(data, 12, 0) // locale: undefined
    textBytes.copyInto(data, 16)
    val item = ByteArray(ATOM_HEADER_SIZE + data.size)
    writeU32(item, 0, item.size.toLong())
    type.copyInto(item, 4)
    data.copyInto(item, ATOM_HEADER_SIZE)
    return item
}

/** A `meta` atom (full box) with an `hdlr` and an `ilst` of [items]. */
private fun buildMetaAtom(items: ByteArray): ByteArray {
    val hdlr = buildHdlrAtom()
    val ilst = buildAtom("ilst", items)
    val payload = ByteArray(4 + hdlr.size + ilst.size)
    // First 4 payload bytes are the meta version/flags, left as 0.
    hdlr.copyInto(payload, 4)
    ilst.copyInto(payload, 4 + hdlr.size)
    return buildAtom("meta", payload)
}

/** The `hdlr` atom a `meta` box needs: handler type `mdir`, empty name. */
private fun buildHdlrAtom(): ByteArray {
    val hdlr = ByteArray(33)
    writeU32(hdlr, 0, hdlr.size.toLong())
    "hdlr".toByteArray(Charsets.US_ASCII).copyInto(hdlr, 4)
    // Bytes 8-11: version/flags (0). Bytes 12-15: pre_defined (0).
    "mdir".toByteArray(Charsets.US_ASCII).copyInto(hdlr, 16)
    // Bytes 20-31: reserved (0). Byte 32: empty name.
    return hdlr
}

/** An atom of [type] with the given payload (size includes the header). */
private fun buildAtom(type: String, payload: ByteArray): ByteArray {
    val atom = ByteArray(ATOM_HEADER_SIZE + payload.size)
    writeU32(atom, 0, atom.size.toLong())
    type.toByteArray(Charsets.US_ASCII).copyInto(atom, 4)
    payload.copyInto(atom, ATOM_HEADER_SIZE)
    return atom
}

/** The [start, end) range of the child atom [type] within [parentStart, parentEnd), or null. */
private fun findChildAtom(bytes: ByteArray, parentStart: Int, parentEnd: Int, type: String): IntRange? {
    var offset = parentStart
    while (offset + ATOM_HEADER_SIZE <= parentEnd) {
        val size = readU32(bytes, offset)
        if (size < ATOM_HEADER_SIZE || size == 1L || size > Int.MAX_VALUE) return null
        val end = offset + size.toInt()
        if (end > parentEnd) return null
        if (atomType(bytes, offset) == type) return offset until end
        offset = end
    }
    return null
}

/** Inserts [insert] at [at] and grows the size field of each atom header in [sizeOffsets] by its size. */
private fun insertAt(bytes: ByteArray, at: Int, insert: ByteArray, sizeOffsets: List<Int>): ByteArray {
    val result = ByteArray(bytes.size + insert.size)
    bytes.copyInto(result, 0, 0, at)
    insert.copyInto(result, at)
    bytes.copyInto(result, at + insert.size, at, bytes.size)
    sizeOffsets.forEach { headerOffset ->
        writeU32(result, headerOffset, readU32(result, headerOffset) + insert.size)
    }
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

private fun atomType(bytes: ByteArray, offset: Int): String =
    String(bytes, offset + 4, 4, Charsets.US_ASCII)
