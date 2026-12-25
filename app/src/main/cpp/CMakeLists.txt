cmake_minimum_required(VERSION 3.22)
project(pixelengine LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(pixelengine SHARED
    native_bridge.cpp
    decoder/decoder.cpp
    metadata/inspector.cpp
    pixel_analysis/pixel_analysis.cpp
    frequency_analysis/frequency_analysis.cpp
    watermark_research/watermark.cpp
    restoration/restoration.cpp
    quality/quality.cpp
    encoder/encoder.cpp
)

target_include_directories(pixelengine PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/stb
)

target_compile_features(pixelengine PRIVATE cxx_std_20)
target_compile_options(pixelengine PRIVATE -Wall -Wextra -Wno-unused-parameter)

if(ANDROID)
    find_library(log-lib log)
    target_link_libraries(pixelengine ${log-lib})
else()
    # Host build of the JNI library, loaded by the JVM app tests
    # (scripts/run_app_tests.sh).
    find_package(JNI REQUIRED)
    target_include_directories(pixelengine PRIVATE ${JNI_INCLUDE_DIRS})
endif()
