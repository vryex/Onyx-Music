/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import java.io.IOException

/**
 * JNI bridge to the bundled LAME 3.100 MP3 encoder (libmp3lame.so,
 * LGPL-2.1 — see app/src/main/cpp/CMakeLists.txt). Android ships no
 * MP3 encoder in the framework, and some phones (e.g. the POCO F7)
 * have no vendor one either, so the encoder ships inside the app and
 * MP3 export works on every phone.
 *
 * The native library is loaded lazily: [isAvailable] is false when
 * the .so cannot load (exotic devices, corrupted install), and
 * callers must fall back to M4A instead of calling the native
 * methods, which would throw UnsatisfiedLinkError.
 */
object LameMp3Encoder {
    /** True once the bundled native library has loaded successfully. */
    val isAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("sonet-lame") }.isSuccess
    }

    @JvmStatic
    private external fun nativeInit(
        sampleRate: Int,
        channels: Int,
        bitrateKbps: Int,
    ): Long

    @JvmStatic
    private external fun nativeEncode(
        handle: Long,
        pcm: ShortArray,
        numSamples: Int,
        mp3buf: ByteArray,
    ): Int

    @JvmStatic
    private external fun nativeFlush(handle: Long, mp3buf: ByteArray): Int

    @JvmStatic
    private external fun nativeClose(handle: Long)

    /**
     * Opens an encoder for 16-bit interleaved PCM. Throws when the
     * native library did not load or LAME refuses the parameters.
     */
    fun init(sampleRate: Int, channels: Int, bitrateKbps: Int): Long {
        val handle = nativeInit(sampleRate, channels, bitrateKbps)
        if (handle == 0L) throw IOException("Could not open the LAME MP3 encoder")
        return handle
    }

    /**
     * Encodes [numSamples] samples per channel from interleaved [pcm]
     * into [mp3buf]. Returns the number of MP3 bytes written (0 while
     * the encoder is still priming). Throws on a native error.
     */
    fun encode(handle: Long, pcm: ShortArray, numSamples: Int, mp3buf: ByteArray): Int {
        val written = nativeEncode(handle, pcm, numSamples, mp3buf)
        if (written < 0) throw IOException("LAME MP3 encoding failed")
        return written
    }

    /** Flushes the encoder's remaining frames into [mp3buf]. */
    fun flush(handle: Long, mp3buf: ByteArray): Int {
        val written = nativeFlush(handle, mp3buf)
        if (written < 0) throw IOException("LAME MP3 flush failed")
        return written
    }

    fun close(handle: Long) {
        if (handle != 0L) nativeClose(handle)
    }
}
