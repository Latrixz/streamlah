// Streamlah's way into llama.cpp's server (tools/server, its "llama-server-impl", made to be put in an app): started with
// the arguments llama-server takes, on a thread of the caller's; answers on a port of this device's own until stopped.
// Android: JNI, in the app's own process ":llama" (LlamaService), so a model too big for the memory ends that process, not the
// app. iPhone: C, in the app (cinterop, IosLlama.kt).
#include <string>
#include <vector>
#include <cstring>

#include "arg.h"
#include "common.h"
#include "llama.h"
#include "server-stream.h"

// The server as it is put in an app (llama-cli's way): it sets no handlers of signals, which the app has its own of (the
// iPhone's Java runtime among them).
int llama_server(common_params & params, int argc, char ** argv);
void llama_server_terminate();

static int run(const std::vector<std::string> & args) {
    std::vector<char *> argv;
    for (auto & a : args) argv.push_back(const_cast<char *>(a.c_str()));
    argv.push_back(nullptr);
    int argc = (int) args.size();
    // As llama-server's own main readies it.
    common_params params;
    common_init();
    server_stream_session_manager_start();
    if (!common_params_parse(argc, argv.data(), params, LLAMA_EXAMPLE_SERVER)) { server_stream_session_manager_stop(); return 1; }
    llama_backend_init();
    llama_numa_init(params.numa);
    int r = llama_server(params, argc, argv.data());
    // Its thread stopped, so the iPhone, which starts it again in the same process, can start it anew.
    server_stream_session_manager_stop();
    return r;
}

#ifdef __ANDROID__
#include <jni.h>
#include <android/log.h>
#include "ggml-backend.h"

// The CPU's own part: of the ones in the pack (ggml's Android variants), the best this phone's CPU can run, as ggml scores them.
static void load_cpu(const char * dir) {
    ggml_backend_load_all_from_path(dir);
    __android_log_print(ANDROID_LOG_INFO, "StreamLah", "llama: %zu backends from %s", ggml_backend_reg_count(), dir);
}

extern "C" JNIEXPORT jint JNICALL Java_com_streamlah_LlamaNative_run(JNIEnv * env, jclass, jstring jdir, jobjectArray jargs) {
    std::vector<std::string> args;
    for (jsize i = 0; i < env->GetArrayLength(jargs); i++) {
        auto s = (jstring) env->GetObjectArrayElement(jargs, i);
        const char * c = env->GetStringUTFChars(s, nullptr);
        args.emplace_back(c);
        env->ReleaseStringUTFChars(s, c);
        env->DeleteLocalRef(s);
    }
    const char * dir = env->GetStringUTFChars(jdir, nullptr);
    load_cpu(dir);
    env->ReleaseStringUTFChars(jdir, dir);
    return run(args);
}

extern "C" JNIEXPORT void JNICALL Java_com_streamlah_LlamaNative_stop(JNIEnv *, jclass) { llama_server_terminate(); }
#else
extern "C" int sl_llama_run(int argc, const char ** argv) {
    std::vector<std::string> args(argv, argv + argc);
    return run(args);
}
extern "C" void sl_llama_stop(void) { llama_server_terminate(); }
#include <TargetConditionals.h>
#include <os/proc.h>
#if TARGET_OS_IPHONE
extern "C" long long sl_llama_memory_free(void) { return (long long) os_proc_available_memory(); }
#else
extern "C" long long sl_llama_memory_free(void) { return 0; }
#endif
#endif
