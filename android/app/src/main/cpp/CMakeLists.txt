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

# Pinned llama.cpp release. Fetched at configure time; only the C++ library is built.
FetchContent_Declare(llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG        v1.0.0-b12359-b1b770d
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
target_include_directories(lexiforge_llama PRIVATE
    ${llama_cpp_SOURCE_DIR}/include
    ${llama_cpp_SOURCE_DIR}/ggml/include
)
target_link_libraries(lexiforge_llama llama log)
