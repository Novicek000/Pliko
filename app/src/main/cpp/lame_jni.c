// JNI bridge for app.pliko.convert.Mp3Encoder: interleaved 16-bit PCM in, MP3 bytes out.
#include <jni.h>
#include <stdlib.h>
#include <stdint.h>
#include "lame.h"

JNIEXPORT jlong JNICALL
Java_app_pliko_convert_Mp3Encoder_nativeInit(JNIEnv *env, jclass cls, jint sampleRate, jint channels, jint bitrateKbps, jint quality) {
    lame_global_flags *gf = lame_init();
    if (!gf) return 0;
    lame_set_in_samplerate(gf, sampleRate);
    lame_set_num_channels(gf, channels);
    lame_set_mode(gf, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_brate(gf, bitrateKbps);
    lame_set_quality(gf, quality);
    lame_set_write_id3tag_automatic(gf, 0);
    if (lame_init_params(gf) < 0) {
        lame_close(gf);
        return 0;
    }
    return (jlong) (intptr_t) gf;
}

JNIEXPORT jint JNICALL
Java_app_pliko_convert_Mp3Encoder_nativeEncode(JNIEnv *env, jclass cls, jlong handle, jshortArray pcm, jint frames, jbyteArray out) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *buf = (*env)->GetByteArrayElements(env, out, NULL);
    jsize outSize = (*env)->GetArrayLength(env, out);
    int n;
    if (lame_get_num_channels(gf) == 1)
        n = lame_encode_buffer(gf, in, in, frames, (unsigned char *) buf, outSize);
    else
        n = lame_encode_buffer_interleaved(gf, in, frames, (unsigned char *) buf, outSize);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, buf, 0);
    return n;
}

JNIEXPORT jint JNICALL
Java_app_pliko_convert_Mp3Encoder_nativeFlush(JNIEnv *env, jclass cls, jlong handle, jbyteArray out) {
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    jbyte *buf = (*env)->GetByteArrayElements(env, out, NULL);
    jsize outSize = (*env)->GetArrayLength(env, out);
    int n = lame_encode_flush(gf, (unsigned char *) buf, outSize);
    (*env)->ReleaseByteArrayElements(env, out, buf, 0);
    return n;
}

JNIEXPORT void JNICALL
Java_app_pliko_convert_Mp3Encoder_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    lame_close((lame_global_flags *) (intptr_t) handle);
}
