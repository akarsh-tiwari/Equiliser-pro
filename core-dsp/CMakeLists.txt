cmake_minimum_required(VERSION 3.16)

project(equiliser_core VERSION 1.1.3 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(CMAKE_SOURCE_DIR STREQUAL PROJECT_SOURCE_DIR)
    set(EQ_CORE_IS_TOP_LEVEL ON)
else()
    set(EQ_CORE_IS_TOP_LEVEL OFF)
endif()

option(EQ_CORE_BUILD_SHARED "Build shared library (libequiliser_core)" ${EQ_CORE_IS_TOP_LEVEL})
option(EQ_CORE_BUILD_TESTS "Build C++20 DSP unit tests" ${EQ_CORE_IS_TOP_LEVEL})
option(EQ_CORE_ENABLE_ACCELERATE "Link Apple Accelerate framework on macOS/iOS" ON)

set(EQ_CORE_SOURCES
    src/equiliser_core.cpp
    src/peq_parser.cpp
)

set(EQ_CORE_HEADERS
    include/equiliser_core.h
    src/simd_math.hpp
    src/peq_and_ms.hpp
    src/dynamic_eq_and_suppressor.hpp
    src/convolver_and_spatial.hpp
    src/dynamics_and_color.hpp
    src/ltas_match_eq.hpp
)

function(eq_core_configure_target target_name)
    target_include_directories(${target_name}
        PUBLIC
            $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/include>
        PRIVATE
            ${CMAKE_CURRENT_SOURCE_DIR}/src
    )
    target_compile_features(${target_name} PUBLIC cxx_std_20)

    if(MSVC)
        target_compile_options(${target_name} PRIVATE /W4 /permissive- /GR- /fp:precise)
        target_compile_definitions(${target_name} PRIVATE _USE_MATH_DEFINES NOMINMAX)
    else()
        target_compile_options(${target_name} PRIVATE
            -Wall
            -Wextra
            -Wpedantic
            -fno-exceptions
            -fno-rtti
            -fvisibility=hidden
            $<$<CONFIG:Release>:-O3>
        )
    endif()

    if(APPLE AND EQ_CORE_ENABLE_ACCELERATE)
        find_library(ACCELERATE_FRAMEWORK Accelerate)
        if(ACCELERATE_FRAMEWORK)
            target_link_libraries(${target_name} PUBLIC ${ACCELERATE_FRAMEWORK})
            target_compile_definitions(${target_name} PRIVATE EQ_CORE_HAS_ACCELERATE=1)
        endif()
    endif()
endfunction()

add_library(equiliser_core_static STATIC ${EQ_CORE_SOURCES} ${EQ_CORE_HEADERS})
set_target_properties(equiliser_core_static PROPERTIES
    OUTPUT_NAME equiliser_core
    POSITION_INDEPENDENT_CODE ON
)
eq_core_configure_target(equiliser_core_static)

add_library(equiliser_core::static ALIAS equiliser_core_static)

if(EQ_CORE_BUILD_SHARED AND NOT EMSCRIPTEN)
    add_library(equiliser_core_shared SHARED ${EQ_CORE_SOURCES} ${EQ_CORE_HEADERS})
    set_target_properties(equiliser_core_shared PROPERTIES
        OUTPUT_NAME equiliser_core
        VERSION ${PROJECT_VERSION}
        SOVERSION 1
    )
    target_compile_definitions(equiliser_core_shared
        PRIVATE EQ_CORE_BUILDING_SHARED=1
        INTERFACE EQ_CORE_USING_SHARED=1
    )
    eq_core_configure_target(equiliser_core_shared)
    add_library(equiliser_core::shared ALIAS equiliser_core_shared)
endif()

if(EQ_CORE_BUILD_TESTS AND NOT EMSCRIPTEN)
    enable_testing()
    add_executable(equiliser_core_tests tests/test_equiliser_core.cpp)
    target_link_libraries(equiliser_core_tests PRIVATE equiliser_core_static)
    target_compile_features(equiliser_core_tests PRIVATE cxx_std_20)
    if(MSVC)
        target_compile_options(equiliser_core_tests PRIVATE /W4 /permissive- /GR-)
        target_compile_definitions(equiliser_core_tests PRIVATE _USE_MATH_DEFINES NOMINMAX)
    else()
        target_compile_options(equiliser_core_tests PRIVATE -Wall -Wextra -Wpedantic -fno-exceptions -fno-rtti)
    endif()
    add_test(NAME equiliser_core_unit_tests COMMAND equiliser_core_tests)

    add_executable(equiliser_audio_qa_benchmarks tests/test_audio_qa_benchmarks.cpp)
    target_link_libraries(equiliser_audio_qa_benchmarks PRIVATE equiliser_core_static)
    target_compile_features(equiliser_audio_qa_benchmarks PRIVATE cxx_std_20)
    if(MSVC)
        target_compile_options(equiliser_audio_qa_benchmarks PRIVATE /W4 /permissive- /GR-)
        target_compile_definitions(equiliser_audio_qa_benchmarks PRIVATE _USE_MATH_DEFINES NOMINMAX)
    else()
        target_compile_options(equiliser_audio_qa_benchmarks PRIVATE -Wall -Wextra -Wpedantic -fno-exceptions -fno-rtti)
    endif()
    add_test(NAME equiliser_audio_qa_benchmarks COMMAND equiliser_audio_qa_benchmarks)
endif()
