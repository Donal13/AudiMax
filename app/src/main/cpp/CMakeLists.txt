cmake_minimum_required(VERSION 3.22.1)
project(audimax CXX)

set(FFMPEG "${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI}")

add_library(audimax SHARED audimax.cpp mp3index.cpp)
target_compile_features(audimax PRIVATE cxx_std_17)
target_compile_options(audimax PRIVATE -Wall -Wextra -Wno-unused-parameter -fvisibility=hidden)
target_include_directories(audimax SYSTEM PRIVATE "${FFMPEG}/include")
target_link_libraries(audimax PRIVATE
    "${FFMPEG}/lib/libavformat.a"
    "${FFMPEG}/lib/libavcodec.a"
    "${FFMPEG}/lib/libswresample.a"
    "${FFMPEG}/lib/libavutil.a"
    log m)
# FFmpeg's assembly refers to its own symbols directly, and none of them need exporting.
target_link_options(audimax PRIVATE
    "-Wl,-Bsymbolic" "-Wl,--exclude-libs,ALL" "-Wl,--gc-sections" "-Wl,-z,max-page-size=16384")
