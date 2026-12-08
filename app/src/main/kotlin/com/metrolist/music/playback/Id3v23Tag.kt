/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import java.io.File

/**
 * Minimal ID3v2.3 tag writer, pure Kotlin with no Android dependency
 * so it is unit-testable on the JVM.
 *
 * YouTube streams carry no tags, so an exported MP3 would otherwise
 * show up in other players with no title, artist or album. The tag
 * is written after encoding — one writer covers every MP3 path (the
 * bundled LAME encoder, the vendor MediaCodec encoder and original
 * MP3 streams), instead of relying on each encoder to write tags.
 * LAME's own automatic tag writing is turned off in the JNI layer
 * for exactly this reason.
 *
 * Only the frames players need: TIT2 (title), TPE1 (artist) and
 * TALB (album). Text is UTF-16 with BOM, the v2.3-compliant encoding
 * for non-Latin text; no unsynchronisation, no extended header, no
 * ID3v1 footer — every player reads v2.3 as written here.
 */

private const val ID3_HEADER_SIZE = 10

/** Builds the ID3v2.3 tag for the given metadata, or an empty array when there is nothing to write. */
fun buildId3v23Tag(title: String, artist: String, album: String?): ByteArray {
    val frames = mutableListOf<ByteArray>()
    if (title.isNotBlank()) frames.add(buildTextFrame("TIT2", title))
    if (artist.isNotBlank()) frames.add(buildTextFrame("TPE1", artist))
    if (!album.isNullOrBlank()) frames.add(buildTextFrame("TALB", album))
    if (frames.isEmpty()) return ByteArray(0)
    val payloadSize = frames.sumOf { it.size }
    val tag = ByteArray(ID3_HEADER_SIZE + payloadSize)
    tag[0] = 'I'.code.toByte()
    tag[1] = 'D'.code.toByte()
    tag[2] = '3'.code.toByte()
    tag[3] = 3 // ID3v2.3
    tag[4] = 0 // revision
    tag[5] = 0 // flags: no unsynchronisation, no extended header
    writeSyncSafeInt(tag, 6, payloadSize)
    var offset = ID3_HEADER_SIZE
    frames.forEach { frame ->
        frame.copyInto(tag, offset)
        offset += frame.size
    }
    return tag
}

/**
 * Prepends the ID3v2.3 tag to an MP3 [file] (title, artist, album).
 * The file is rewritten through a temporary file in the same
 * directory and renamed over the original, so a failure leaves the
 * original untouched. Returns false when tagging is impossible (no
 * metadata, file missing, I/O error) and true when the file already
 * has a tag or the new tag was written.
 */
fun prependId3v23Tag(file: File, title: String, artist: String, album: String?): Boolean {
    val tag = buildId3v23Tag(title, artist, album)
    if (tag.isEmpty()) return false
    if (!file.isFile || file.length() == 0L) return false
    // Never stack a second ID3v2 tag: players read the first one and
    // treat the second as garbage.
    file.inputStream().use { input ->
        val header = ByteArray(3)
        if (input.read(header) == 3 && header.contentEquals("ID3".toByteArray())) return true
    }
    val tempFile = File.createTempFile("id3-", ".tmp", file.parentFile)
    return try {
        tempFile.outputStream().use { out ->
            out.write(tag)
            file.inputStream().use { input -> input.copyTo(out) }
        }
        tempFile.renameTo(file)
    } catch (_: Exception) {
        runCatching { tempFile.delete() }
        false
    }
}

/** One ID3v2.3 text frame: id, big-endian (not syncsafe) size, flags, encoding byte, UTF-16 text. */
private fun buildTextFrame(id: String, text: String): ByteArray {
    val textBytes = text.toByteArray(Charsets.UTF_16)
    val contentSize = 1 + textBytes.size
    val frame = ByteArray(10 + contentSize)
    id.toByteArray(Charsets.US_ASCII).copyInto(frame, 0, 0, 4)
    writeIntBE(frame, 4, contentSize)
    // Bytes 8-9 are the frame flags, left as 0.
    frame[10] = 1 // text encoding: UTF-16 with BOM
    textBytes.copyInto(frame, 11)
    return frame
}

/** Writes [value] as a 4-byte big-endian integer at [offset]. */
private fun writeIntBE(buffer: ByteArray, offset: Int, value: Int) {
    buffer[offset] = (value ushr 24).toByte()
    buffer[offset + 1] = (value ushr 16).toByte()
    buffer[offset + 2] = (value ushr 8).toByte()
    buffer[offset + 3] = value.toByte()
}

/** Writes [value] as a 4-byte syncsafe integer (7 bits per byte) at [offset]. */
private fun writeSyncSafeInt(buffer: ByteArray, offset: Int, value: Int) {
    // Every byte must stay below 0x80: a syncsafe integer keeps only
    // 7 bits per byte, so the top bit of each byte is always clear.
    // Writing the raw low byte (e.g. 0x87 for 135) makes the size
    // field invalid, and strict parsers (ffprobe, most players) then
    // ignore the whole tag.
    buffer[offset] = ((value ushr 21) and 0x7F).toByte()
    buffer[offset + 1] = ((value ushr 14) and 0x7F).toByte()
    buffer[offset + 2] = ((value ushr 7) and 0x7F).toByte()
    buffer[offset + 3] = (value and 0x7F).toByte()
}
