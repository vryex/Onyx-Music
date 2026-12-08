/*
 * JNI bridge to the bundled LAME 3.100 MP3 encoder (libmp3lame.so).
 *
 * The Kotlin side (LameMp3Encoder) drives the encoder in chunks, so
 * this layer stays a thin pass-through: init/encode/flush/close.
 * ID3 tags are NOT written here — lame_set_write_id3tag_automatic is
 * turned off and the Kotlin ID3v2.3 writer (Id3v23Tag) adds the tag
 * after encoding, so one writer covers every MP3 path (LAME,
 * vendor MediaCodec encoder, and original MP3 streams).
 */

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "lame.h"

JNIEXPORT jlong JNICALL
Java_com_metrolist_music_playback_LameMp3Encoder_nativeInit(
        JNIEnv *env, jclass clazz, jint sampleRate, jint channels, jint bitrateKbps) {
    (void) env;
    (void) clazz;
    lame_t gfp = lame_init();
    if (gfp == NULL) {
        return 0;
    }
    lame_set_in_samplerate(gfp, sampleRate);
    lame_set_num_channels(gfp, channels);
    lame_set_brate(gfp, bitrateKbps);
    /* Quality 5: encodes about twice as fast as quality 2; at 192 kbps
     * CBR the audible difference is minimal. */
    lame_set_quality(gfp, 5);
    lame_set_VBR(gfp, vbr_off);
    /* Tags are written by the Kotlin ID3 writer, not by LAME. */
    lame_set_write_id3tag_automatic(gfp, 0);
    if (lame_init_params(gfp) < 0) {
        lame_close(gfp);
        return 0;
    }
    return (jlong) (intptr_t) gfp;
}

JNIEXPORT jint JNICALL
Java_com_metrolist_music_playback_LameMp3Encoder_nativeEncode(
        JNIEnv *env, jclass clazz, jlong handle, jshortArray pcm, jint numSamples,
        jbyteArray mp3buf) {
    (void) clazz;
    lame_t gfp = (lame_t) (intptr_t) handle;
    if (gfp == NULL || pcm == NULL || mp3buf == NULL || numSamples <= 0) {
        return -1;
    }
    jshort *pcmData = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (pcmData == NULL) {
        return -1;
    }
    jbyte *mp3Data = (*env)->GetByteArrayElements(env, mp3buf, NULL);
    if (mp3Data == NULL) {
        (*env)->ReleaseShortArrayElements(env, pcm, pcmData, JNI_ABORT);
        return -1;
    }
    const jsize mp3Size = (*env)->GetArrayLength(env, mp3buf);
    /* numSamples is samples per channel; pcm is interleaved. */
    const int encoded = lame_encode_buffer_interleaved(
            gfp, pcmData, numSamples, (unsigned char *) mp3Data, mp3Size);
    (*env)->ReleaseShortArrayElements(env, pcm, pcmData, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, mp3buf, mp3Data, 0);
    return encoded;
}

JNIEXPORT jint JNICALL
Java_com_metrolist_music_playback_LameMp3Encoder_nativeFlush(
        JNIEnv *env, jclass clazz, jlong handle, jbyteArray mp3buf) {
    (void) clazz;
    lame_t gfp = (lame_t) (intptr_t) handle;
    if (gfp == NULL || mp3buf == NULL) {
        return -1;
    }
    jbyte *mp3Data = (*env)->GetByteArrayElements(env, mp3buf, NULL);
    if (mp3Data == NULL) {
        return -1;
    }
    const jsize mp3Size = (*env)->GetArrayLength(env, mp3buf);
    const int flushed = lame_encode_flush(gfp, (unsigned char *) mp3Data, mp3Size);
    (*env)->ReleaseByteArrayElements(env, mp3buf, mp3Data, 0);
    return flushed;
}

JNIEXPORT void JNICALL
Java_com_metrolist_music_playback_LameMp3Encoder_nativeClose(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    if (handle != 0) {
        lame_close((lame_t) (intptr_t) handle);
    }
}
