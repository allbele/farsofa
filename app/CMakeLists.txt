# SPDX-License-Identifier: AGPL-3.0-only

cmake_minimum_required(VERSION 3.22)
project(farsofa C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(CHIAKI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../third-party/chiaki-ng")
set(CHIAKI_ANDROID_CPP "${CHIAKI_DIR}/android/app/src/main/cpp")

# Oboe comes from the Gradle prefab package; chiaki-ng's own Android target also looks for it.
find_package(oboe REQUIRED CONFIG)
find_package(OpenXR REQUIRED CONFIG)

# Opus, only for the microphone: chiaki's encoder turns the player's voice into the 40-byte frames the
# console expects. The game's sound is still decoded by MediaCodec (audio-decoder.c), so chiaki's own
# Opus decoder is compiled but never used. Built here as a static library from the source in
# third-party/opus, without programs, tests or the 1.5 neural-network features (DRED, OSCE, deep PLC),
# which would only make the app larger.
set(OPUS_BUILD_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(OPUS_DRED OFF CACHE BOOL "" FORCE)
set(OPUS_OSCE OFF CACHE BOOL "" FORCE)
set(OPUS_DEEP_PLC OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../third-party/opus" opus EXCLUDE_FROM_ALL)

# chiaki's FindOpus looks for <opus/opus.h> and a library; both are answered here so that the
# submodule needs no change. Opus keeps its headers flat, so they are copied under an "opus/" folder.
file(GLOB OPUS_PUBLIC_HEADERS "${CMAKE_CURRENT_SOURCE_DIR}/../third-party/opus/include/*.h")
file(COPY ${OPUS_PUBLIC_HEADERS} DESTINATION "${CMAKE_BINARY_DIR}/opus-headers/opus")
set(Opus_INCLUDE_DIRS "${CMAKE_BINARY_DIR}/opus-headers" CACHE PATH "" FORCE)
set(Opus_LIBRARIES opus CACHE STRING "" FORCE)

# Builds chiaki-lib and its dependencies. Upstream's own JNI target is configured but never built.
add_subdirectory("${CHIAKI_DIR}" chiaki-ng EXCLUDE_FROM_ALL)

# core/ is the only code that talks to libchiaki. The audio decoder and the log helper are compiled
# straight from the chiaki-ng tree; the video decoder and the audio output are our own, behind the
# same headers.
add_library(farsofa SHARED
        src/main/cpp/core/bridge.cpp
        src/main/cpp/xr/xr_screen.cpp
        src/main/cpp/xr/smooth_video.cpp
        src/main/cpp/xr/ambient_light.cpp
        src/main/cpp/xr/motion_flow.cpp
        src/main/cpp/video/video_decoder.cpp
        "${CHIAKI_ANDROID_CPP}/audio-decoder.c"
        src/main/cpp/audio/audio_output.cpp
        "${CHIAKI_ANDROID_CPP}/log.c")

target_include_directories(farsofa PRIVATE "${CHIAKI_ANDROID_CPP}")
target_link_libraries(farsofa chiaki-lib oboe::oboe OpenXR::openxr_loader EGL GLESv3 log mediandk android)
