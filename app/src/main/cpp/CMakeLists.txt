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
