cmake_minimum_required(VERSION 3.16)

project(EquiliserProAPO VERSION 1.1.8 LANGUAGES CXX)

if(NOT WIN32)
    message(FATAL_ERROR "EquiliserProAPO.dll can only be built on Windows (WIN32).")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(EQ_CORE_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(EQ_CORE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../../../core-dsp" "${CMAKE_CURRENT_BINARY_DIR}/core-dsp")

add_library(EquiliserProAPO SHARED
    equiliser_apo.h
    equiliser_apo.cpp
    equiliser_apo.def
)

target_link_libraries(EquiliserProAPO PRIVATE
    equiliser_core_static
    ole32
    uuid
    advapi32
)

target_compile_definitions(EquiliserProAPO PRIVATE
    WIN32_LEAN_AND_MEAN
    NOMINMAX
    UNICODE
    _UNICODE
)

if(MSVC)
    target_compile_options(EquiliserProAPO PRIVATE /W4 /O2 /permissive- /GR-)
endif()

enable_testing()
add_executable(equiliser_apo_smoke_test
    equiliser_apo_test.cpp
)
target_link_libraries(equiliser_apo_smoke_test PRIVATE
    equiliser_core_static
    ole32
    uuid
)
target_compile_definitions(equiliser_apo_smoke_test PRIVATE
    WIN32_LEAN_AND_MEAN
    NOMINMAX
    UNICODE
    _UNICODE
)
if(MSVC)
    target_compile_options(equiliser_apo_smoke_test PRIVATE /W4 /O2 /permissive- /GR-)
endif()
add_test(NAME equiliser_apo_smoke_test COMMAND equiliser_apo_smoke_test $<TARGET_FILE:EquiliserProAPO>)
