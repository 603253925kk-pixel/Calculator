cmake_minimum_required(VERSION 3.22.1)
project(gallerywhisper)

# 16 KB page-size alignment for Android 15+ / 16 KB devices (e.g. Samsung W25)
add_link_options("-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")

if(NOT DEFINED WHISPER_DIR)
    message(FATAL_ERROR "WHISPER_DIR not set")
endif()

set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

add_subdirectory(${WHISPER_DIR} whisper-build)

add_library(gallerywhisper SHARED whisper_jni.cpp)
target_compile_features(gallerywhisper PRIVATE cxx_std_17)
target_link_libraries(gallerywhisper PRIVATE whisper android log)
