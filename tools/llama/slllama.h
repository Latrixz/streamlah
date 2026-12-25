// The iPhone's way into llama.cpp's server (slllama.cpp): run blocks until stopped.
int sl_llama_run(int argc, const char ** argv);
void sl_llama_stop(void);
// What this app may still take of the memory before the system ends it (os_proc_available_memory).
long long sl_llama_memory_free(void);
