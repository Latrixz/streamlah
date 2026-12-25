# Streamlah's own wrapper of llama.cpp's server, for the systems where it can't be a program of its own beside the app:
# Android (a library in a process of the app's own) and the iPhone (inside the app). tools/llama.sh builds it.
cmake_minimum_required(VERSION 3.16)
project(slllama C CXX)
set(CMAKE_CXX_STANDARD 17)
add_subdirectory(${LLAMA_SRC} llama.cpp)
if (ANDROID)
  add_library(slllama SHARED slllama.cpp)
  target_link_libraries(slllama PRIVATE llama-server-impl llama-common ggml log)
  # Only what the app calls is seen from outside.
  set_target_properties(slllama PROPERTIES CXX_VISIBILITY_PRESET hidden)
else()
  add_library(slllama STATIC slllama.cpp)
  target_link_libraries(slllama PRIVATE llama-server-impl llama-common ggml)
endif()
