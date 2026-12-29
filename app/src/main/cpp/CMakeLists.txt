cmake_minimum_required(VERSION 3.22.1)
project(musimax CXX)

set(NATIVE "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native") # Shared with the desktop.
set(FFMPEG "${CMAKE_CURRENT_SOURCE_DIR}/ffmpeg/${ANDROID_ABI}")

add_library(musimax SHARED "${NATIVE}/musimax.cpp" mp3index.cpp)
target_compile_features(musimax PRIVATE cxx_std_17)
target_compile_options(musimax PRIVATE -Wall -Wextra -Wno-unused-parameter -fvisibility=hidden)
target_include_directories(musimax SYSTEM PRIVATE "${FFMPEG}/include")
target_link_libraries(musimax PRIVATE
    "${FFMPEG}/lib/libavformat.a"
    "${FFMPEG}/lib/libavcodec.a"
    "${FFMPEG}/lib/libswresample.a"
    "${FFMPEG}/lib/libavutil.a"
    log m)
# FFmpeg's assembly refers to its own symbols directly, and none of them need exporting.
target_link_options(musimax PRIVATE
    "-Wl,-Bsymbolic" "-Wl,--exclude-libs,ALL" "-Wl,--gc-sections" "-Wl,-z,max-page-size=16384")
