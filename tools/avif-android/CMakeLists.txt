# libslavif.so: StreamLah's reading of AVIF on Android (avif_jni.c), with libavif, dav1d and libyuv inside, built by
# tools/avif-android.sh. Only what reads AVIF is kept: no encoders, no other formats.
cmake_minimum_required(VERSION 3.22)
project(slavif C CXX)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(AVIF_CODEC_DAV1D LOCAL CACHE STRING "" FORCE)
set(AVIF_LIBYUV LOCAL CACHE STRING "" FORCE)
set(AVIF_LIBSHARPYUV OFF CACHE STRING "" FORCE)
set(AVIF_JPEG OFF CACHE STRING "" FORCE)
set(AVIF_ZLIBPNG OFF CACHE STRING "" FORCE)
set(AVIF_LIBXML2 OFF CACHE STRING "" FORCE)
set(AVIF_BUILD_APPS OFF CACHE BOOL "" FORCE)
set(AVIF_BUILD_TESTS OFF CACHE BOOL "" FORCE)
# Each function in a section of its own, so that what isn't called is left out.
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -ffunction-sections -fdata-sections")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -ffunction-sections -fdata-sections")

add_subdirectory(${LIBAVIF_DIR} libavif EXCLUDE_FROM_ALL)

add_library(slavif SHARED avif_jni.c)
target_link_libraries(slavif PRIVATE avif jnigraphics)
target_link_options(slavif PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 -s)
