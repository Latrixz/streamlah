// StreamLah's way to libmpv on Android (com.streamlah.MpvJni): mpv's own client calls, one for one, as the computers and the
// iPhone make them (their MpvCore), and the screen's surface handed over for mpv to draw on. Built against libmpv-android's
// libraries by tools/mpv-android.sh; part of the mpv pack the app downloads, not of the APK.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <locale.h>
#include <mpv/client.h>

// FFmpeg's (libavcodec/jni.h): MediaCodec, its hardware decoding, needs Java's VM.
int av_jni_set_java_vm(void *vm, void *log_ctx);

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    av_jni_set_java_vm(vm, NULL);
    return JNI_VERSION_1_6;
}

#define H ((mpv_handle *)(intptr_t)h)
#define FN(name) Java_com_streamlah_MpvJni_##name

static char *own(JNIEnv *env, jstring s) {
    if (!s) return NULL;
    const char *c = (*env)->GetStringUTFChars(env, s, NULL);
    char *r = strdup(c);
    (*env)->ReleaseStringUTFChars(env, s, c);
    return r;
}

JNIEXPORT jlong JNICALL FN(create)(JNIEnv *env, jclass c) {
    // mpv reads numbers only as C writes them.
    setlocale(LC_NUMERIC, "C");
    return (jlong)(intptr_t)mpv_create();
}
JNIEXPORT jint JNICALL FN(initialize)(JNIEnv *env, jclass c, jlong h) { return mpv_initialize(H); }
JNIEXPORT void JNICALL FN(destroy)(JNIEnv *env, jclass c, jlong h) { mpv_terminate_destroy(H); }

JNIEXPORT jint JNICALL FN(option)(JNIEnv *env, jclass c, jlong h, jstring name, jstring value) {
    char *n = own(env, name), *v = own(env, value);
    int r = mpv_set_option_string(H, n, v);
    free(n); free(v); return r;
}
JNIEXPORT jint JNICALL FN(set)(JNIEnv *env, jclass c, jlong h, jstring name, jstring value) {
    char *n = own(env, name), *v = own(env, value);
    int r = mpv_set_property_string(H, n, v);
    free(n); free(v); return r;
}
JNIEXPORT jstring JNICALL FN(get)(JNIEnv *env, jclass c, jlong h, jstring name) {
    char *n = own(env, name);
    char *v = mpv_get_property_string(H, n);
    free(n);
    if (!v) return NULL;
    jstring r = (*env)->NewStringUTF(env, v);
    mpv_free(v); return r;
}
JNIEXPORT jint JNICALL FN(command)(JNIEnv *env, jclass c, jlong h, jobjectArray args) {
    jsize n = (*env)->GetArrayLength(env, args);
    char **a = calloc(n + 1, sizeof(char *));
    for (jsize i = 0; i < n; i++) { jstring s = (*env)->GetObjectArrayElement(env, args, i); a[i] = own(env, s); (*env)->DeleteLocalRef(env, s); }
    int r = mpv_command(H, (const char **)a);
    for (jsize i = 0; i < n; i++) free(a[i]);
    free(a); return r;
}
JNIEXPORT jint JNICALL FN(observe)(JNIEnv *env, jclass c, jlong h, jstring name) {
    char *n = own(env, name);
    int r = mpv_observe_property(H, 0, n, MPV_FORMAT_STRING);
    free(n); return r;
}
JNIEXPORT void JNICALL FN(wakeup)(JNIEnv *env, jclass c, jlong h) { mpv_wakeup(H); }
JNIEXPORT jint JNICALL FN(hookAdd)(JNIEnv *env, jclass c, jlong h, jstring name, jint priority) {
    char *n = own(env, name);
    int r = mpv_hook_add(H, 0, n, priority);
    free(n); return r;
}
JNIEXPORT jint JNICALL FN(hookContinue)(JNIEnv *env, jclass c, jlong h, jlong id) { return mpv_hook_continue(H, (uint64_t)id); }

/**
 * The next event, waited for up to [timeout] seconds: its id is returned; [nums] is given the end's reason and error (7) or the
 * hook's id (25), [text] the property's name and value as text (22).
 */
JNIEXPORT jint JNICALL FN(waitEvent)(JNIEnv *env, jclass c, jlong h, jdouble timeout, jlongArray nums, jobjectArray text) {
    mpv_event *e = mpv_wait_event(H, timeout);
    jlong n[3] = {0, 0, 0};
    if (e->event_id == MPV_EVENT_END_FILE && e->data) { mpv_event_end_file *f = e->data; n[0] = f->reason; n[1] = f->error; }
    else if (e->event_id == MPV_EVENT_HOOK && e->data) { mpv_event_hook *k = e->data; n[2] = (jlong)k->id; }
    else if (e->event_id == MPV_EVENT_PROPERTY_CHANGE && e->data) {
        mpv_event_property *p = e->data;
        jstring name = p->name ? (*env)->NewStringUTF(env, p->name) : NULL;
        (*env)->SetObjectArrayElement(env, text, 0, name);
        jstring value = NULL;
        if (p->format == MPV_FORMAT_STRING && p->data && *(char **)p->data) value = (*env)->NewStringUTF(env, *(char **)p->data);
        (*env)->SetObjectArrayElement(env, text, 1, value);
    }
    (*env)->SetLongArrayRegion(env, nums, 0, 3, n);
    return e->event_id;
}

// The screen's surface: mpv draws on it (vo gpu, gpu-context android). A reference to it is kept (ref) and given to mpv (wid) without
// waiting for it: Android's main thread gives and takes surfaces, and mpv's drawing may be waiting on that very thread. The reference
// is let go (forget) once mpv can no longer be reading it: when mpv has ended.
JNIEXPORT jlong JNICALL FN(ref)(JNIEnv *env, jclass c, jobject s) { return (jlong)(intptr_t)(*env)->NewGlobalRef(env, s); }
JNIEXPORT jint JNICALL FN(wid)(JNIEnv *env, jclass c, jlong h, jlong ref) {
    int64_t wid = (int64_t)ref;
    return mpv_set_property_async(H, 0, "wid", MPV_FORMAT_INT64, &wid);
}
JNIEXPORT void JNICALL FN(forget)(JNIEnv *env, jclass c, jlong ref) {
    if (ref) (*env)->DeleteGlobalRef(env, (jobject)(intptr_t)ref);
}
JNIEXPORT jint JNICALL FN(setAsync)(JNIEnv *env, jclass c, jlong h, jstring name, jstring value) {
    char *n = own(env, name), *v = own(env, value);
    int r = mpv_set_property_async(H, 0, n, MPV_FORMAT_STRING, &v);
    free(n); free(v); return r;
}
