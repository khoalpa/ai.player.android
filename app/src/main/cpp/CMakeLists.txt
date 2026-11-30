cmake_minimum_required(VERSION 3.22)
project(aiplayer_native LANGUAGES C CXX)

include(FetchContent)
set(AIPLAYER_VULKAN_MODE "OFF" CACHE STRING "Qwen backend: OFF, AUTO, true or false")
string(TOUPPER "${AIPLAYER_VULKAN_MODE}" vulkan_mode)
if (NOT vulkan_mode MATCHES "^(OFF|AUTO|TRUE|FALSE)$")
    message(FATAL_ERROR "aiplayerVulkan must be true or false when explicitly set.")
endif()

set(GGML_VULKAN OFF CACHE BOOL "Build the Vulkan backend" FORCE)
if (ANDROID AND vulkan_mode MATCHES "^(AUTO|TRUE)$")
    if (DEFINED ENV{VULKAN_SDK})
        # Use host SDK headers and shader compiler with the Android NDK loader.
        find_path(aiplayer_vulkan_sdk_include vulkan/vulkan.hpp
            HINTS "$ENV{VULKAN_SDK}/include" "$ENV{VULKAN_SDK}/Include"
            NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH)
        find_program(aiplayer_vulkan_sdk_glslc glslc
            HINTS "$ENV{VULKAN_SDK}/bin" "$ENV{VULKAN_SDK}/Bin"
            NO_CMAKE_FIND_ROOT_PATH)
        if (aiplayer_vulkan_sdk_include)
            set(Vulkan_INCLUDE_DIR "${aiplayer_vulkan_sdk_include}")
        endif()
        if (aiplayer_vulkan_sdk_glslc)
            set(Vulkan_GLSLC_EXECUTABLE "${aiplayer_vulkan_sdk_glslc}")
        endif()
    endif()
    find_package(Vulkan QUIET COMPONENTS glslc)
    find_package(SPIRV-Headers CONFIG QUIET HINTS "$ENV{VULKAN_SDK}" NO_CMAKE_FIND_ROOT_PATH)
    find_program(HOST_C_COMPILER NAMES cl gcc clang NO_CMAKE_FIND_ROOT_PATH)
    find_program(HOST_CXX_COMPILER NAMES cl g++ clang++ NO_CMAKE_FIND_ROOT_PATH)
    if (Vulkan_FOUND AND EXISTS "${Vulkan_INCLUDE_DIR}/vulkan/vulkan.hpp"
            AND TARGET SPIRV-Headers::SPIRV-Headers AND HOST_C_COMPILER AND HOST_CXX_COMPILER)
        set(GGML_VULKAN ON CACHE BOOL "Build the Vulkan backend" FORCE)
    else()
        set(vulkan_requirements "Vulkan C++ headers, glslc, SPIRV-Headers CMake package and host C/C++ compilers")
        if (vulkan_mode STREQUAL "TRUE")
            message(FATAL_ERROR "Vulkan requested but build tools are incomplete. Install ${vulkan_requirements} and set VULKAN_SDK.")
        endif()
        message(STATUS "Qwen Vulkan disabled for this build. To enable it, install ${vulkan_requirements} and set VULKAN_SDK.")
    endif()
endif()
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if (NOT vulkan_mode STREQUAL "OFF")
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    FetchContent_Declare(llama_cpp
        URL https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b12675
        TLS_VERIFY TRUE
        TIMEOUT 120
        INACTIVITY_TIMEOUT 25)
    FetchContent_MakeAvailable(llama_cpp)

    add_library(aiplayer_context SHARED context_translation.cpp)
    target_compile_features(aiplayer_context PRIVATE cxx_std_17)
    target_link_libraries(aiplayer_context PRIVATE llama log)
endif()

set(SPM_ENABLE_SHARED OFF CACHE BOOL "" FORCE)
set(SPM_ENABLE_TCMALLOC OFF CACHE BOOL "" FORCE)
FetchContent_Declare(sentencepiece
    URL https://codeload.github.com/google/sentencepiece/tar.gz/refs/tags/v0.2.1
    TLS_VERIFY TRUE
    TIMEOUT 120)
FetchContent_MakeAvailable(sentencepiece)
if(ANDROID)
    target_link_libraries(sentencepiece-static PUBLIC log)
    # Scope known diagnostics from the pinned upstream code to the affected files.
    if (CMAKE_CXX_COMPILER_ID STREQUAL "Clang")
        set_property(SOURCE "${sentencepiece_SOURCE_DIR}/src/builder.cc"
            TARGET_DIRECTORY sentencepiece-static APPEND PROPERTY COMPILE_OPTIONS -Wno-unused-const-variable)
        set_property(SOURCE "${sentencepiece_SOURCE_DIR}/src/sentencepiece_trainer.cc"
            TARGET_DIRECTORY sentencepiece-static APPEND PROPERTY COMPILE_OPTIONS -Wno-inconsistent-missing-override)
    endif()
endif()

add_library(aiplayer_m2m SHARED m2m_tokenizer.cpp)
target_compile_features(aiplayer_m2m PRIVATE cxx_std_17)
target_include_directories(aiplayer_m2m PRIVATE ${sentencepiece_SOURCE_DIR}/src)
target_link_libraries(aiplayer_m2m PRIVATE sentencepiece-static)
