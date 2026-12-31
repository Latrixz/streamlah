// Tries iosApp/EngineRest.h with a Java that never stops working: in sight, out of sight, and back. tools/engine-rest.sh runs it.
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include "EngineRest.h"
static double cpu(void) { return RestNow(CLOCK_PROCESS_CPUTIME_ID); }
int main(int argc, char **argv) {
  char path[2048]; snprintf(path, sizeof path, "-Djava.class.path=%s", argv[1]);
  JavaVMOption o[] = {{path, NULL}, {(char *)"-XX:+UseSerialGC", NULL}, {(char *)"-Xmx128m", NULL}, {(char *)"-Xss4m", NULL}};
  JavaVMInitArgs args = {JNI_VERSION_1_8, 4, o, JNI_FALSE}; JavaVM *vm; JNIEnv *env;
  int made = JNI_CreateJavaVM(&vm, (void **)&env, &args); if (made) { printf("no Java: %d\n", made); return 1; }
  RestStart(vm);
  jclass busy = (*env)->FindClass(env, "Busy"); if (!busy) { (*env)->ExceptionDescribe(env); return 1; }
  (*env)->CallStaticVoidMethod(env, busy, (*env)->GetStaticMethodID(env, busy, "start", "()V"));
  jmethodID done = (*env)->GetStaticMethodID(env, busy, "done", "()J");
  int bad = 0; double share[4]; const char *said[] = {"in sight", "out of sight, the burst", "out of sight after", "back in sight"}; int secs[] = {6, 8, 20, 6};
  for (int k = 0; k < 4; k++) {
    if (k == 1) RestAway(1);
    if (k == 3) { RestAway(0); usleep(200000); }
    double c = cpu(), t = RestNow(CLOCK_MONOTONIC); long before = (*env)->CallStaticLongMethod(env, busy, done);
    while (RestNow(CLOCK_MONOTONIC) - t < secs[k]) usleep(100000);
    double used = cpu() - c, took = RestNow(CLOCK_MONOTONIC) - t; long after = (*env)->CallStaticLongMethod(env, busy, done);
    share[k] = used / took; printf("%-26s %.2f of a core, %ld turns, stopped %d times\n", said[k], share[k], after - before, atomic_exchange(&gRests, 0)); fflush(stdout);
    if (after == before) { printf("  nothing went on\n"); bad = 1; }
  }
  if (share[2] > .7) { printf("too much out of sight\n"); bad = 1; }
  if (share[3] < share[0] * .5) { printf("not back at full speed\n"); bad = 1; }
  fputs(bad ? "FAILED\n" : "OK\n", stdout); fflush(stdout); _exit(bad);
}
