cmake_minimum_required(VERSION 3.22.1)
project(pliko_native C)

# LAME 3.100 (LGPL 2.0+, see lame/COPYING): MP3 encoder used by "Konwertuj" → MP3.
# Only the encoder library is built (no mpglib decoder, no SIMD sources).
file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c)
add_library(mp3lame SHARED ${LAME_SOURCES} lame_jni.c)
target_include_directories(mp3lame PRIVATE lame/include lame/libmp3lame)
target_compile_definitions(mp3lame PRIVATE STDC_HEADERS HAVE_STDINT_H HAVE_LIMITS_H HAVE_ERRNO_H HAVE_FCNTL_H ieee754_float32_t=float)
target_compile_options(mp3lame PRIVATE -O2 -w -fno-strict-aliasing)
target_link_libraries(mp3lame m log)
target_link_options(mp3lame PRIVATE "-Wl,-z,max-page-size=16384")
