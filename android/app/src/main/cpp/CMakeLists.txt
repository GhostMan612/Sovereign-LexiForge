// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

cmake_minimum_required(VERSION 3.22.1)
project(lexiforge_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Gradle's Debug build defaults to -O0; llama.cpp needs optimization to be usable on-device.
set(CMAKE_C_FLAGS_DEBUG "-O3 -g")
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -g")

include(FetchContent)

# Pinned llama.cpp release (full commit SHA; resolves tag v1.0.0-b12359-b1b770d,
# verified live via the GitHub API at apply time). Fetched at configure time;
# only the C++ library is built.
FetchContent_Declare(llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG        b1b770d90d94cad9e9ea5b993bdbc383a522fb28
    GIT_SHALLOW    TRUE
)

set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL           OFF CACHE BOOL "" FORCE)
set(GGML_CUDA            OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN          OFF CACHE BOOL "" FORCE)

FetchContent_MakeAvailable(llama_cpp)

add_library(lexiforge_llama SHARED jni.cpp)
# GD-P1 (16 KB ELF alignment; Play blocks API 35+ updates from 1 Feb 2027):
# pass the page-size linker flags explicitly. NDK r27 defaults to 4 KB, so
# the flags stay explicit even if the NDK is later bumped to r28+ (whose
# 16 KB default is only trusted once scripts/check_16kb.py proves it for
# this exact toolchain -- see GD-M1). These flags cover only libraries built
# by this CMake project (lexiforge_llama and the llama.cpp static libs
# linked into it). Prebuilt .so files shipped inside AARs (the NDK's
# libc++_shared.so, androidx.sqlite's bundled SQLite) are NOT rebuilt by
# this flag; the gate script checks every .so in the assembled APK, so a
# 4 KB prebuilt .so fails the gate instead of shipping silently.
target_link_options(lexiforge_llama PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)
target_include_directories(lexiforge_llama PRIVATE
    ${llama_cpp_SOURCE_DIR}/include
    ${llama_cpp_SOURCE_DIR}/ggml/include
)
target_link_libraries(lexiforge_llama llama log)
