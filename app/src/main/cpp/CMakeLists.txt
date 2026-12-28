cmake_minimum_required(VERSION 3.22)
project(audioengine LANGUAGES C CXX)

set(CMAKE_ANDROID_STL_TYPE c++_shared)
set(CMAKE_CXX_STANDARD 17)
add_compile_options(-O2 -Wall)

# Fuentes (lista explícita para evitar que se "olvide" WavReader.cpp)
set(ENGINE_SRC
        engine/AudioEngine.cpp
        engine/Track.cpp
        engine/WavReader.cpp
        engine/HrtfBank.cpp
        engine/Mp3Writer.cpp
        jni/AudioEngine_JNI.cpp
        jni/Mp3Encoder_JNI.cpp)

add_library(audioengine SHARED ${ENGINE_SRC})

# Oboe via Prefab
find_package(oboe REQUIRED CONFIG)

# Android / Log
find_library(android-lib android)
find_library(log-lib log)

# SoundTouch (compilada desde subdirectorio)
add_subdirectory(vendor/soundtouch/lib-soundtouch/src/main/cpp)
target_include_directories(audioengine PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/vendor/soundtouch/lib-soundtouch/src/main/cpp/soundtouch/include)

# *** Importante: SoundTouch en float (evita glitches por tipo de muestra) ***
target_compile_definitions(soundtouch PRIVATE SOUNDTOUCH_FLOAT_SAMPLES=1)

# Optimizaciones por arquitectura
# ARM/ARM64: habilita NEON
if (CMAKE_SYSTEM_PROCESSOR MATCHES "arm" OR CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64" OR ANDROID_ABI MATCHES "arm64-v8a|armeabi-v7a")
    target_compile_definitions(soundtouch PRIVATE SOUNDTOUCH_USE_NEON)
endif()
# x86/x86_64: desactiva SSE de SoundTouch para evitar símbolos faltantes (TDStretchSSE/FIRFilterSSE)
if (CMAKE_SYSTEM_PROCESSOR MATCHES "x86" OR CMAKE_SYSTEM_PROCESSOR MATCHES "i686" OR CMAKE_SYSTEM_PROCESSOR MATCHES "x86_64" OR ANDROID_ABI MATCHES "x86|x86_64")
    target_compile_definitions(soundtouch PRIVATE SOUNDTOUCH_DISABLE_X86_OPTIMIZATIONS)
endif()

# LAME (MP3 export): unmodified sources, static library
file(GLOB LAME_SRC ${CMAKE_CURRENT_SOURCE_DIR}/vendor/lame/libmp3lame/*.c)
add_library(mp3lame STATIC ${LAME_SRC})
target_compile_definitions(mp3lame PRIVATE HAVE_CONFIG_H=1)
target_compile_options(mp3lame PRIVATE -w)
target_include_directories(mp3lame
        PRIVATE vendor/lame vendor/lame/libmp3lame
        PUBLIC vendor/lame/include)

# Enlazado
target_link_libraries(audioengine
        PRIVATE
        oboe::oboe
        soundtouch
        mp3lame
        ${android-lib}
        ${log-lib})

# Includes internos + vendor (dr_flac single header)
target_include_directories(audioengine PRIVATE engine vendor)