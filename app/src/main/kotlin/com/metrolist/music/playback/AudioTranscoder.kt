/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlin.math.min

/** AAC bitrate for transcoded exports: transparent for music at this rate. */
private const val AAC_BIT_RATE = 256_000

/** MP3 bitrate for transcoded exports: near-transparent for music. */
private const val MP3_BIT_RATE = 192_000

private const val CODEC_TIMEOUT_US = 10_000L

/** Which encoder a [transcodeAudioToMp3] call will use. */
enum class Mp3Encoder {
    /** The LAME encoder bundled in the app: works on every phone. */
    LAME,

    /** The phone vendor's MediaCodec encoder, if it has one. */
    VENDOR,

    /** No MP3 encoder at all: the export must fall back to M4A. */
    NONE,
}

/**
 * Pure encoder choice: LAME first (it is bundled, so it is there on
 * every phone), then the vendor encoder, then none. Kept pure so it
 * is unit-testable on the JVM, where neither the native library nor
 * MediaCodec exists.
 */
fun selectMp3Encoder(lameAvailable: Boolean, vendorAvailable: Boolean): Mp3Encoder =
    when {
        lameAvailable -> Mp3Encoder.LAME
        vendorAvailable -> Mp3Encoder.VENDOR
        else -> Mp3Encoder.NONE
    }

/**
 * Whether MP3 export is possible on this phone: the bundled LAME
 * encoder makes it true on every phone where the native library
 * loads, with the vendor encoder as a second chance.
 */
fun isMp3ExportAvailable(): Boolean =
    selectMp3Encoder(LameMp3Encoder.isAvailable, isMp3EncoderAvailable()) != Mp3Encoder.NONE

/**
 * Whether this phone has a hardware or software MP3 encoder. Android
 * ships no MP3 encoder in the framework — AOSP has none — so this is
 * only true on devices whose vendor (e.g. Qualcomm, Samsung) bundles
 * one. It is now only a fallback for the bundled LAME encoder, not
 * the thing MP3 export depends on.
 */
fun isMp3EncoderAvailable(): Boolean =
    runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder &&
                info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_MPEG, ignoreCase = true) }
        }
    }.getOrDefault(false)

/**
 * Transcodes [inputFile] (Opus in WebM/Ogg, or any audio MediaExtractor
 * can read) to an AAC-in-MP4 file at [outputFile], using only framework
 * APIs — MediaExtractor, MediaCodec and MediaMuxer — so there is no new
 * dependency and no native library to ship. Android has no framework MP3
 * encoder, so MP3 exports use the bundled LAME encoder
 * ([transcodeAudioToMp3]) and fall back to this M4A path only when
 * no MP3 encoder exists at all.
 *
 * Done in two phases — decode the whole input to a temporary PCM file,
 * then encode that PCM to AAC — so the decoder and encoder never have
 * to be driven in lockstep: each loop only waits on its own codec, which
 * keeps the code free of the feed/drain deadlocks a single-loop design
 * needs careful bookkeeping to avoid.
 *
 * Throws on any failure (unsupported codec, corrupt input, no audio
 * track, encoder error). Callers must fall back to saving the original
 * file instead of failing the export: a failed transcode is never a
 * reason to lose the song. A partially written [outputFile] is deleted
 * before throwing. The temporary PCM file is always deleted.
 *
 * This is a suspend function so cancellation is honoured between codec
 * calls; the caller reports progress as an indeterminate spinner while
 * this runs, since the output size is not known up front.
 */
suspend fun transcodeAudioToM4a(
    inputFile: File,
    outputFile: File,
) {
    val pcmFile = File.createTempFile("transcode-", ".pcm", outputFile.parentFile)
    try {
        val (sampleRate, channelCount) = decodeToPcm(inputFile, pcmFile)
        encodePcmToM4a(pcmFile, outputFile, sampleRate, channelCount)
        if (outputFile.length() <= 0L) {
            throw IOException("Transcoded M4A is empty")
        }
    } catch (error: Exception) {
        runCatching { outputFile.delete() }
        throw error
    } finally {
        runCatching { pcmFile.delete() }
    }
}

/**
 * Transcodes [inputFile] (Opus in WebM/Ogg, or any audio MediaExtractor
 * can read) to an MP3 file at [outputFile]. The input is decoded to
 * PCM with MediaCodec and re-encoded with the bundled LAME encoder
 * ([encodePcmToMp3WithLame]); the vendor MediaCodec encoder is only
 * used when the native library fails to load, and when neither exists
 * this throws — call [isMp3ExportAvailable] first, and fall back to
 * M4A instead of failing the export. A partially written [outputFile]
 * is deleted before throwing; the temporary PCM file is always
 * deleted.
 *
 * No ffmpeg dependency is used on purpose: the ffmpeg-kit audio
 * package would add tens of MB of native libraries for all four ABIs
 * to a 22 MB app, the original library is retired, and its 6.0 native
 * libraries predate Android's 16 KB page-size requirement. LAME
 * 3.100, built from source with NDK r27, is ~200 KB per ABI and
 * 16 KB-page compatible.
 */
suspend fun transcodeAudioToMp3(
    inputFile: File,
    outputFile: File,
) {
    val pcmFile = File.createTempFile("transcode-", ".pcm", outputFile.parentFile)
    try {
        val (sampleRate, channelCount) = decodeToPcm(inputFile, pcmFile)
        when (selectMp3Encoder(LameMp3Encoder.isAvailable, isMp3EncoderAvailable())) {
            Mp3Encoder.LAME -> encodePcmToMp3WithLame(pcmFile, outputFile, sampleRate, channelCount)
            Mp3Encoder.VENDOR -> encodePcmToMp3(pcmFile, outputFile, sampleRate, channelCount)
            Mp3Encoder.NONE -> throw IOException("No MP3 encoder on this device")
        }
        if (outputFile.length() <= 0L) {
            throw IOException("Transcoded MP3 is empty")
        }
    } catch (error: Exception) {
        runCatching { outputFile.delete() }
        throw error
    } finally {
        runCatching { pcmFile.delete() }
    }
}

/**
 * Encodes the 16-bit PCM in [pcmFile] to MP3 at [outputFile] with the
 * bundled LAME encoder. PCM is fed in whole-frame chunks (8192
 * samples per channel); LAME returns 0 bytes while it is still
 * priming, and the remaining frames come out of [LameMp3Encoder.flush].
 * The output buffer is sized per LAME's rule of thumb (1.25x the
 * samples plus 7200 bytes). No ID3 tag is written here — LAME's
 * automatic tag writing is off, and the Kotlin ID3v2.3 writer adds
 * the tag after encoding.
 */
private suspend fun encodePcmToMp3WithLame(
    pcmFile: File,
    outputFile: File,
    sampleRate: Int,
    channelCount: Int,
) {
    val handle = LameMp3Encoder.init(sampleRate, channelCount, MP3_BIT_RATE / 1000)
    try {
        FileInputStream(pcmFile).use { pcmIn ->
            FileOutputStream(outputFile).use { mp3Out ->
                val samplesPerChunk = 8192
                val pcmBytes = ByteArray(samplesPerChunk * channelCount * 2)
                val pcmShorts = ShortArray(samplesPerChunk * channelCount)
                val mp3Buf = ByteArray(7200 + (samplesPerChunk * 5 / 4))
                var remaining = pcmFile.length()
                while (remaining > 0) {
                    coroutineContext.ensureActive()
                    val toRead = min(pcmBytes.size.toLong(), remaining).toInt()
                    val read = readFully(pcmIn, pcmBytes, toRead)
                    if (read <= 0) break
                    remaining -= read
                    val samples = read / (channelCount * 2)
                    for (i in 0 until samples * channelCount) {
                        val low = pcmBytes[i * 2].toInt() and 0xFF
                        val high = pcmBytes[i * 2 + 1].toInt()
                        pcmShorts[i] = ((high shl 8) or low).toShort()
                    }
                    val written = LameMp3Encoder.encode(handle, pcmShorts, samples, mp3Buf)
                    if (written > 0) mp3Out.write(mp3Buf, 0, written)
                }
                val flushed = LameMp3Encoder.flush(handle, mp3Buf)
                if (flushed > 0) mp3Out.write(mp3Buf, 0, flushed)
            }
        }
    } finally {
        LameMp3Encoder.close(handle)
    }
}

/**
 * Encodes the 16-bit PCM in [pcmFile] to MP3 at [outputFile]. Unlike
 * M4A, MP3 needs no muxer: the encoder emits raw MP3 frames, which are
 * written straight to the file. Codec-config buffers (if any) are
 * skipped, since they are not audio frames.
 */
private suspend fun encodePcmToMp3(
    pcmFile: File,
    outputFile: File,
    sampleRate: Int,
    channelCount: Int,
) {
    val encoderFormat =
        MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_MPEG,
            sampleRate,
            channelCount,
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, MP3_BIT_RATE)
        }
    val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_MPEG)
    encoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    encoder.start()
    val bufferInfo = MediaCodec.BufferInfo()
    val bytesPerFrame = channelCount * 2
    try {
        FileInputStream(pcmFile).use { pcmIn ->
            FileOutputStream(outputFile).use { mp3Out ->
                var fedInputEos = false
                var sawOutputEos = false
                var framesFed = 0L
                // Read whole frames only, so presentation timestamps stay exact.
                val readBuffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                while (!sawOutputEos) {
                    coroutineContext.ensureActive()
                    if (!fedInputEos) {
                        val inIndex = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (inIndex >= 0) {
                            val inputBuffer = encoder.getInputBuffer(inIndex)!!
                            val capacityFrames = inputBuffer.capacity() / bytesPerFrame
                            val toRead =
                                min(readBuffer.size / bytesPerFrame, capacityFrames) * bytesPerFrame
                            val read = readFully(pcmIn, readBuffer, toRead)
                            if (read <= 0) {
                                encoder.queueInputBuffer(
                                    inIndex, 0, 0,
                                    framesFed * 1_000_000L / sampleRate,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                fedInputEos = true
                            } else {
                                inputBuffer.clear()
                                inputBuffer.put(readBuffer, 0, read)
                                encoder.queueInputBuffer(
                                    inIndex, 0, read,
                                    framesFed * 1_000_000L / sampleRate,
                                    0,
                                )
                                framesFed += read / bytesPerFrame
                            }
                        }
                    }
                    val outIndex = encoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIndex >= 0 -> {
                            val outputBuffer = encoder.getOutputBuffer(outIndex)!!
                            val isCodecConfig =
                                bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (!isCodecConfig && bufferInfo.size > 0) {
                                val chunk = ByteArray(bufferInfo.size)
                                outputBuffer.position(bufferInfo.offset)
                                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                outputBuffer.get(chunk)
                                mp3Out.write(chunk)
                            }
                            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                sawOutputEos = true
                            }
                            encoder.releaseOutputBuffer(outIndex, false)
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            // No muxer to configure for raw MP3 output.
                        }
                    }
                }
            }
        }
    } finally {
        runCatching { encoder.stop() }
        runCatching { encoder.release() }
    }
}

/**
 * Decodes [inputFile] to raw 16-bit PCM in [pcmFile]. Returns the sample
 * rate and channel count of the decoded audio, taken from the input
 * format (the decoder outputs the same rate/channels for Opus).
 */
private suspend fun decodeToPcm(
    inputFile: File,
    pcmFile: File,
): Pair<Int, Int> {
    val extractor = MediaExtractor()
    extractor.setDataSource(inputFile.absolutePath)
    val trackIndex =
        (0 until extractor.trackCount).firstOrNull { index ->
            extractor.getTrackFormat(index)
                .getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IOException("No audio track in ${inputFile.name}")
    extractor.selectTrack(trackIndex)
    val inputFormat = extractor.getTrackFormat(trackIndex)
    val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)
        ?: throw IOException("Audio track has no MIME type")
    val sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    val channelCount = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

    val decoder = MediaCodec.createDecoderByType(inputMime)
    decoder.configure(inputFormat, null, null, 0)
    decoder.start()
    val bufferInfo = MediaCodec.BufferInfo()
    var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
    try {
        FileOutputStream(pcmFile).use { pcmOut ->
            var sawOutputEos = false
            var fedInputEos = false
            while (!sawOutputEos) {
                coroutineContext.ensureActive()
                if (!fedInputEos) {
                    val inIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            fedInputEos = true
                        } else {
                            decoder.queueInputBuffer(
                                inIndex, 0, sampleSize, extractor.sampleTime, 0,
                            )
                            extractor.advance()
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        val outputBuffer = decoder.getOutputBuffer(outIndex)!!
                        if (bufferInfo.size > 0) {
                            val chunk = ByteArray(bufferInfo.size)
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            outputBuffer.get(chunk)
                            pcmOut.write(chunk)
                        }
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEos = true
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        pcmEncoding = outputFormat.getInteger(
                            MediaFormat.KEY_PCM_ENCODING,
                            AudioFormat.ENCODING_PCM_16BIT,
                        )
                        if (pcmEncoding != AudioFormat.ENCODING_PCM_16BIT) {
                            throw IOException(
                                "Unsupported decoded PCM encoding: $pcmEncoding",
                            )
                        }
                    }
                }
            }
        }
    } finally {
        runCatching { decoder.stop() }
        runCatching { decoder.release() }
        runCatching { extractor.release() }
    }
    return sampleRate to channelCount
}

/**
 * Encodes the 16-bit PCM in [pcmFile] to AAC and muxes it into
 * [outputFile] as an audio-only MP4 (`.m4a`).
 */
private suspend fun encodePcmToM4a(
    pcmFile: File,
    outputFile: File,
    sampleRate: Int,
    channelCount: Int,
) {
    val encoderFormat =
        MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRate,
            channelCount,
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC,
            )
        }
    val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    encoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    encoder.start()
    val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val bufferInfo = MediaCodec.BufferInfo()
    val bytesPerFrame = channelCount * 2
    var muxerStarted = false
    var muxerTrack = -1
    try {
        FileInputStream(pcmFile).use { pcmIn ->
            var fedInputEos = false
            var sawOutputEos = false
            var framesFed = 0L
            // Read whole frames only, so presentation timestamps stay exact.
            val readBuffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
            while (!sawOutputEos) {
                coroutineContext.ensureActive()
                if (!fedInputEos) {
                    val inIndex = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inputBuffer = encoder.getInputBuffer(inIndex)!!
                        val capacityFrames = inputBuffer.capacity() / bytesPerFrame
                        val toRead =
                            min(readBuffer.size / bytesPerFrame, capacityFrames) * bytesPerFrame
                        val read = readFully(pcmIn, readBuffer, toRead)
                        if (read <= 0) {
                            encoder.queueInputBuffer(
                                inIndex, 0, 0,
                                framesFed * 1_000_000L / sampleRate,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            fedInputEos = true
                        } else {
                            inputBuffer.clear()
                            inputBuffer.put(readBuffer, 0, read)
                            encoder.queueInputBuffer(
                                inIndex, 0, read,
                                framesFed * 1_000_000L / sampleRate,
                                0,
                            )
                            framesFed += read / bytesPerFrame
                        }
                    }
                }
                val outIndex = encoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        val outputBuffer = encoder.getOutputBuffer(outIndex)!!
                        val isCodecConfig =
                            bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!isCodecConfig && bufferInfo.size > 0 && muxerStarted) {
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(muxerTrack, outputBuffer, bufferInfo)
                        }
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEos = true
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            muxerTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                }
            }
        }
    } finally {
        runCatching { if (muxerStarted) muxer.stop() }
        runCatching { muxer.release() }
        runCatching { encoder.stop() }
        runCatching { encoder.release() }
    }
}

/** Reads up to [length] bytes, looping until the buffer is full or EOF. */
private fun readFully(
    input: FileInputStream,
    buffer: ByteArray,
    length: Int,
): Int {
    var totalRead = 0
    while (totalRead < length) {
        val read = input.read(buffer, totalRead, length - totalRead)
        if (read == -1) break
        totalRead += read
    }
    return totalRead
}
