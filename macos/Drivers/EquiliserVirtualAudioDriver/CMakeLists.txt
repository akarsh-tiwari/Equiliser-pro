cmake_minimum_required(VERSION 3.16)

project(EquiliserVirtualAudio VERSION 1.1.6 LANGUAGES CXX)

if(NOT APPLE)
    message(FATAL_ERROR "EquiliserVirtualAudio HAL AudioServerPlugIn can only be built on macOS (Darwin).")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(EQ_HAL_LINK_CORE_DSP "Link shared libequiliser_core into HAL driver" ON)

add_library(EquiliserVirtualAudio MODULE
    EquiliserHALDriver.cpp
)

set_target_properties(EquiliserVirtualAudio PROPERTIES
    BUNDLE TRUE
    BUNDLE_EXTENSION "driver"
    MACOSX_BUNDLE_INFO_PLIST "${CMAKE_CURRENT_SOURCE_DIR}/Info.plist"
    OUTPUT_NAME "EquiliserVirtualAudio"
)

target_compile_options(EquiliserVirtualAudio PRIVATE
    -Wall
    -Wextra
    -fno-exceptions
    -fno-rtti
    -fvisibility=hidden
    $<$<CONFIG:Release>:-O3>
)

find_library(COREAUDIO_FRAMEWORK CoreAudio REQUIRED)
find_library(COREFOUNDATION_FRAMEWORK CoreFoundation REQUIRED)

target_link_libraries(EquiliserVirtualAudio PRIVATE
    ${COREAUDIO_FRAMEWORK}
    ${COREFOUNDATION_FRAMEWORK}
)

if(EQ_HAL_LINK_CORE_DSP AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../core-dsp/CMakeLists.txt")
    set(EQ_CORE_BUILD_SHARED OFF CACHE BOOL "" FORCE)
    set(EQ_CORE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../../core-dsp" "${CMAKE_CURRENT_BINARY_DIR}/core-dsp")
    target_link_libraries(EquiliserVirtualAudio PRIVATE equiliser_core_static)
    target_compile_definitions(EquiliserVirtualAudio PRIVATE EQ_HAL_ENABLE_CORE_DSP=1)
endif()
