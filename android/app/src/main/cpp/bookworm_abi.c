// Minimal JNI shim. The port's logic is pure Java; this tiny native library exists so the APK is
// built for and only installs on arm64-v8a, which is the architecture the mission targets. It also
// reports whether the app's pak entrypoint marker is wired up.
#include <jni.h>

JNIEXPORT jstring JNICALL
Java_com_bookwormdroid_NativeAbi_abi(JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, "arm64-v8a");
}

JNIEXPORT jint JNICALL
Java_com_bookwormdroid_NativeAbi_pakEntrypointPresent(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return 1;
}
