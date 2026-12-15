// StreamLah's reading of AVIF on Android (NativeAvif.kt): libavif with dav1d and libyuv, nothing else.
// A picture or a sequence is opened from its bytes; each picture is read into a Bitmap at that Bitmap's size.
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <android/bitmap.h>
#include "avif/avif.h"

typedef struct {
    avifDecoder* decoder;
    uint8_t* bytes; // kept for the decoder, which reads from them
} Opened;

JNIEXPORT jlong JNICALL Java_com_streamlah_NativeAvif_open(JNIEnv* env, jclass cls, jbyteArray data) {
    jsize n = (*env)->GetArrayLength(env, data);
    Opened* o = calloc(1, sizeof(Opened));
    if (!o) return 0;
    o->bytes = malloc(n > 0 ? n : 1);
    if (!o->bytes) { free(o); return 0; }
    (*env)->GetByteArrayRegion(env, data, 0, n, (jbyte*)o->bytes);
    o->decoder = avifDecoderCreate();
    if (!o->decoder) { free(o->bytes); free(o); return 0; }
    long cores = sysconf(_SC_NPROCESSORS_ONLN);
    o->decoder->maxThreads = cores < 1 ? 1 : (cores > 8 ? 8 : (int)cores);
    o->decoder->codecChoice = AVIF_CODEC_CHOICE_DAV1D;
    // What browsers show, shown here: files a little off the standard (as some encoders write them) are read.
    o->decoder->strictFlags = AVIF_STRICT_DISABLED;
    o->decoder->ignoreExif = AVIF_TRUE;
    o->decoder->ignoreXMP = AVIF_TRUE;
    if (avifDecoderSetIOMemory(o->decoder, o->bytes, (size_t)n) != AVIF_RESULT_OK || avifDecoderParse(o->decoder) != AVIF_RESULT_OK) {
        avifDecoderDestroy(o->decoder); free(o->bytes); free(o); return 0;
    }
    return (jlong)(intptr_t)o;
}

/** Its width, its height and how many pictures it has. */
JNIEXPORT jintArray JNICALL Java_com_streamlah_NativeAvif_info(JNIEnv* env, jclass cls, jlong h) {
    Opened* o = (Opened*)(intptr_t)h;
    jint v[3] = { (jint)o->decoder->image->width, (jint)o->decoder->image->height, (jint)o->decoder->imageCount };
    jintArray out = (*env)->NewIntArray(env, 3);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, 3, v);
    return out;
}

/** How long each picture shows, in ms. */
JNIEXPORT jintArray JNICALL Java_com_streamlah_NativeAvif_durations(JNIEnv* env, jclass cls, jlong h) {
    Opened* o = (Opened*)(intptr_t)h;
    int n = o->decoder->imageCount > 0 ? o->decoder->imageCount : 1;
    jint* ms = calloc(n, sizeof(jint));
    if (!ms) return NULL;
    for (int i = 0; i < n; i++) {
        avifImageTiming t;
        ms[i] = avifDecoderNthImageTiming(o->decoder, (uint32_t)i, &t) == AVIF_RESULT_OK ? (jint)(t.duration * 1000.0 + .5) : 0;
    }
    jintArray out = (*env)->NewIntArray(env, n);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, n, ms);
    free(ms);
    return out;
}

/** Picture [i], made as large as [bitmap] (RGBA_8888), into it. The next one after the last is read on from it; another, from its keyframe. */
JNIEXPORT jboolean JNICALL Java_com_streamlah_NativeAvif_frame(JNIEnv* env, jclass cls, jlong h, jint i, jobject bitmap) {
    Opened* o = (Opened*)(intptr_t)h;
    avifDecoder* d = o->decoder;
    avifResult r = (i == d->imageIndex + 1) ? avifDecoderNextImage(d) : (i == d->imageIndex ? AVIF_RESULT_OK : avifDecoderNthImage(d, (uint32_t)i));
    if (r != AVIF_RESULT_OK) return JNI_FALSE;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    // Made smaller in its own planes (the decoder's are what the next picture is read against), then turned into colour.
    avifImage* shown = d->image;
    avifImage* small = NULL;
    if (info.width != d->image->width || info.height != d->image->height) {
        small = avifImageCreateEmpty();
        if (!small || avifImageCopy(small, d->image, AVIF_PLANES_ALL) != AVIF_RESULT_OK) { if (small) avifImageDestroy(small); return JNI_FALSE; }
        avifDiagnostics diag;
        if (avifImageScale(small, info.width, info.height, &diag) != AVIF_RESULT_OK) { avifImageDestroy(small); return JNI_FALSE; }
        shown = small;
    }
    void* pixels = NULL;
    jboolean ok = JNI_FALSE;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) == ANDROID_BITMAP_RESULT_SUCCESS) {
        avifRGBImage rgb;
        avifRGBImageSetDefaults(&rgb, shown);
        rgb.format = AVIF_RGB_FORMAT_RGBA;
        rgb.depth = 8;
        rgb.alphaPremultiplied = AVIF_TRUE; // as Android's bitmaps are
        rgb.pixels = pixels;
        rgb.rowBytes = info.stride;
        ok = avifImageYUVToRGB(shown, &rgb) == AVIF_RESULT_OK ? JNI_TRUE : JNI_FALSE;
        AndroidBitmap_unlockPixels(env, bitmap);
    }
    if (small) avifImageDestroy(small);
    return ok;
}

JNIEXPORT void JNICALL Java_com_streamlah_NativeAvif_close(JNIEnv* env, jclass cls, jlong h) {
    Opened* o = (Opened*)(intptr_t)h;
    if (!o) return;
    avifDecoderDestroy(o->decoder);
    free(o->bytes);
    free(o);
}
