cmake_minimum_required(VERSION 3.22)
project(aiplayer_native LANGUAGES C CXX)

include(FetchContent)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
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

FetchContent_Declare(whisper_src
    URL https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/refs/tags/v1.5.4
    TLS_VERIFY TRUE TIMEOUT 120 SOURCE_SUBDIR aiplayer_unused)
FetchContent_MakeAvailable(whisper_src)
file(GLOB whisper_cpu "${whisper_src_SOURCE_DIR}/ggml*.c")
add_library(aiplayer_whisper SHARED speech_language.cpp
    ${whisper_src_SOURCE_DIR}/whisper.cpp ${whisper_cpu})
target_include_directories(aiplayer_whisper PRIVATE ${whisper_src_SOURCE_DIR})
target_compile_features(aiplayer_whisper PRIVATE cxx_std_17)
set_target_properties(aiplayer_whisper PROPERTIES C_VISIBILITY_PRESET hidden CXX_VISIBILITY_PRESET hidden)
target_link_libraries(aiplayer_whisper PRIVATE log)
