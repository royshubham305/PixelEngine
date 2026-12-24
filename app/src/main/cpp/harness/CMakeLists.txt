cmake_minimum_required(VERSION 3.16)
project(pe_harness LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_executable(pe_harness
    main.cpp
    ../decoder/decoder.cpp
    ../metadata/inspector.cpp
    ../pixel_analysis/pixel_analysis.cpp
    ../frequency_analysis/frequency_analysis.cpp
    ../watermark_research/watermark.cpp
    ../restoration/restoration.cpp
    ../quality/quality.cpp
    ../encoder/encoder.cpp
)

target_include_directories(pe_harness PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/..
    ${CMAKE_CURRENT_SOURCE_DIR}/../stb
)

target_compile_options(pe_harness PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
