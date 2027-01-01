cmake_minimum_required(VERSION 3.18)

project(equiliser_core_jni LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Android global system EQ attaches via Android AudioFX (DynamicsProcessing / AudioEffect)
# while libequiliser_core_jni provides full 64-bit SIMD C++20 DSP for internal PCM streams
# (Watch Party host/guest PCM, calibration/audition preview, and LTAS Match EQ analysis).
# Disable standalone tests and shared lib when embedded inside Android APK build.
set(EQ_CORE_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(EQ_CORE_BUILD_TESTS OFF CACHE BOOL "" FORCE)

add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../../../core-dsp" "${CMAKE_CURRENT_BINARY_DIR}/core-dsp")

add_library(equiliser_core_jni SHARED
    equiliser_core_jni.cpp
)

target_link_libraries(equiliser_core_jni
    PRIVATE
        equiliser_core::static
        log
)

target_compile_options(equiliser_core_jni PRIVATE
    -O3
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
)

# Ultra-low-latency Live Mic / Megaphone Oboe (AAudio / OpenSL ES) engine
find_package(oboe QUIET CONFIG)
if(oboe_FOUND)
    add_library(equiliser_live_mic_jni SHARED
        live_mic_oboe_engine.cpp
        live_mic_jni.cpp
    )

    target_link_libraries(equiliser_live_mic_jni
        PRIVATE
            oboe::oboe
            log
    )

    target_compile_options(equiliser_live_mic_jni PRIVATE
        -O3
        -fno-exceptions
        -fno-rtti
        -Wall
        -Wextra
    )
else()
    message(STATUS "Oboe prefab package not found; skipping equiliser_live_mic_jni native build (Kotlin AudioRecord/AudioTrack low-latency fallback active).")
endif()

