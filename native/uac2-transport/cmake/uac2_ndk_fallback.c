#include <jni.h>
#include <stdint.h>

/*
 * NDK CMake fallback shim matching com.vibeplay.core.audio.NativeUac2Bridge.
 * Production arm64-v8a builds use the Rust cdylib (libvibeplay_uac2_transport.so).
 */
JNIEXPORT jstring JNICALL
Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeEngineVersion(JNIEnv* env, jclass clazz) {
    (void)clazz;
    return (*env)->NewStringUTF(env, "vibeplay-uac2-ndk-fallback v0.1.0");
}

JNIEXPORT jlong JNICALL
Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeOpenSession(
    JNIEnv* env, jclass clazz, jint usb_fd, jint sample_rate_hz, jint bit_depth
) {
    (void)env; (void)clazz; (void)sample_rate_hz; (void)bit_depth;
    return (usb_fd >= 0) ? (jlong)1 : (jlong)-1;
}

JNIEXPORT jint JNICALL
Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeWritePcm(
    JNIEnv* env, jclass clazz, jlong session_handle, jbyteArray pcm_bytes, jint length
) {
    (void)env; (void)clazz; (void)pcm_bytes;
    return (session_handle > 0 && length > 0) ? length : 0;
}

JNIEXPORT jboolean JNICALL
Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeSetVolumeDb(
    JNIEnv* env, jclass clazz, jlong session_handle, jfloat attenuation_db
) {
    (void)env; (void)clazz; (void)attenuation_db;
    return (session_handle > 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeGetTelemetryJson(
    JNIEnv* env, jclass clazz, jlong session_handle
) {
    (void)clazz; (void)session_handle;
    return (*env)->NewStringUTF(env, "{\"fallback\":true,\"xruns\":0,\"droppedFrames\":0}");
}

JNIEXPORT void JNICALL
Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeCloseSession(
    JNIEnv* env, jclass clazz, jlong session_handle
) {
    (void)env; (void)clazz; (void)session_handle;
}
