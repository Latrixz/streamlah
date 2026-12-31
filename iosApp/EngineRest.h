#pragma once
/*
 * The extensions' engine takes its rest while the app is out of sight. iOS closes an app that plays on in the background once it has
 * used the processor for 48 seconds of a minute, and Java here is only interpreted: one extension at work for long (a page read, a
 * player's script run for the next song) was enough, and the music stopped with it. So out of sight what the app uses is counted:
 * a burst at full speed (the next song found as fast as ever), then no more than half a core on average, the engine's threads stopped
 * for a moment each time it is more. In sight nothing is counted and nothing stopped.
 *
 * Plain C, so that it is tried on a Mac and in the simulator too (tools/engine-rest.sh). Java's threads are stopped by JVMTI, which
 * does so only where they are safe to stop; its functions are called by their places in its table, as the runtime has no header of it.
 */
#include <pthread.h>
#include <stdatomic.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

/// How much of a core on average, and how many seconds of it at once before that counts.
#define REST_SHARE 0.5
#ifndef REST_BURST
#define REST_BURST 8.0
#endif

static atomic_bool gRestAway;
/// How often the engine was stopped (the try of it reads this).
static atomic_int gRests;
static pthread_mutex_t gRestLock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t gRestWake = PTHREAD_COND_INITIALIZER;

static double RestNow(clockid_t clock) { struct timespec t; clock_gettime(clock, &t); return t.tv_sec + t.tv_nsec / 1e9; }

/// JVMTI's functions, by their places in its table (jvmti.h: the same in every Java since 5).
enum { kGetAllThreads = 3, kDeallocate = 46, kSuspendThreadList = 91, kResumeThreadList = 92, kAddCapabilities = 141 };
typedef void **RestTools;
#define REST_CALL(tools, n, types) ((jint(JNICALL *) types)((*(void ***)(tools))[n]))

/// Every Java thread but this one stopped for [seconds]; those that wait in the network go on waiting there, and stop as they come back.
static void RestAll(JNIEnv *env, RestTools tools, double seconds) {
  jint count = 0; jobject *threads = NULL;
  if (REST_CALL(tools, kGetAllThreads, (void *, jint *, jobject **))(tools, &count, &threads) != 0) return;
  jobject stopped[count > 0 ? count : 1]; jint results[count > 0 ? count : 1]; jint n = 0;
  jclass type = (*env)->FindClass(env, "java/lang/Thread");
  jmethodID current = (*env)->GetStaticMethodID(env, type, "currentThread", "()Ljava/lang/Thread;");
  jobject me = (*env)->CallStaticObjectMethod(env, type, current);
  for (jint i = 0; i < count; i++) if (!(*env)->IsSameObject(env, threads[i], me)) stopped[n++] = threads[i];
  if (n > 0) {
    memset(results, -1, sizeof results);
    REST_CALL(tools, kSuspendThreadList, (void *, jint, const jobject *, jint *))(tools, n, stopped, results);
    pthread_mutex_lock(&gRestLock);
    // Cut short by the app coming back in sight.
    struct timespec till; clock_gettime(CLOCK_REALTIME, &till);
    long nanos = till.tv_nsec + (long)(seconds * 1e9); till.tv_sec += nanos / 1000000000L; till.tv_nsec = nanos % 1000000000L;
    while (atomic_load(&gRestAway) && pthread_cond_timedwait(&gRestWake, &gRestLock, &till) == 0) {}
    pthread_mutex_unlock(&gRestLock);
    // Only those this stopped.
    jint back = 0; for (jint i = 0; i < n; i++) if (results[i] == 0) stopped[back++] = stopped[i];
    if (back > 0) atomic_fetch_add(&gRests, 1);
    if (back > 0) REST_CALL(tools, kResumeThreadList, (void *, jint, const jobject *, jint *))(tools, back, stopped, results);
  }
  REST_CALL(tools, kDeallocate, (void *, unsigned char *))(tools, (unsigned char *)threads);
}

static void *RestLoop(void *of) {
  JavaVM *vm = of; JNIEnv *env = NULL; RestTools tools = NULL;
  pthread_setname_np("engine-rest");
  JavaVMAttachArgs args = {JNI_VERSION_1_8, (char *)"engine-rest", NULL};
  if ((*vm)->AttachCurrentThreadAsDaemon(vm, (void **)&env, &args) != JNI_OK) return NULL;
  // JVMTI 1.2, asked for one thing only: to stop threads (can_suspend).
  if ((*vm)->GetEnv(vm, (void **)&tools, 0x30010200) != JNI_OK) { (*vm)->DetachCurrentThread(vm); return NULL; }
  unsigned char may[16] = {0}; may[2] = 0x10;
  if (REST_CALL(tools, kAddCapabilities, (void *, const void *))(tools, may) != 0) { (*vm)->DetachCurrentThread(vm); return NULL; }
  for (;;) {
    pthread_mutex_lock(&gRestLock);
    while (!atomic_load(&gRestAway)) pthread_cond_wait(&gRestWake, &gRestLock);
    pthread_mutex_unlock(&gRestLock);
    double left = REST_BURST, used = RestNow(CLOCK_PROCESS_CPUTIME_ID), at = RestNow(CLOCK_MONOTONIC);
    while (atomic_load(&gRestAway)) {
      // Looked at now and then while there is plenty left; closely once it runs out.
      usleep(left > REST_BURST / 2 ? 1000000 : left > 0 ? 250000 : 100000);
      double u = RestNow(CLOCK_PROCESS_CPUTIME_ID), t = RestNow(CLOCK_MONOTONIC);
      left += (t - at) * REST_SHARE - (u - used); used = u; at = t;
      if (left > REST_BURST) left = REST_BURST;
      // What the app itself uses (a video in a corner) is counted too, but never holds the engine for good: a second at most at a time.
      if (left < -1) left = -1;
      if (left < 0) {
        double rest = -left / REST_SHARE; if (rest > 1) rest = 1;
        if ((*env)->PushLocalFrame(env, 512) == 0) { RestAll(env, tools, rest); (*env)->PopLocalFrame(env, NULL); }
      }
    }
  }
}

/// Once Java runs: watched from a thread of its own.
static void RestStart(JavaVM *vm) { pthread_t t; if (pthread_create(&t, NULL, RestLoop, vm) == 0) pthread_detach(t); }

/// The app went out of sight ([away]), or is back: what was stopped goes on at once.
static void RestAway(int away) {
  pthread_mutex_lock(&gRestLock); atomic_store(&gRestAway, away != 0); pthread_cond_broadcast(&gRestWake); pthread_mutex_unlock(&gRestLock);
}
