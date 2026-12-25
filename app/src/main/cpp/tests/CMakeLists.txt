cmake_minimum_required(VERSION 3.16)
project(pe_tests LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_executable(pe_tests
    engine_tests.cpp
    ../decoder/decoder.cpp
    ../metadata/inspector.cpp
    ../pixel_analysis/pixel_analysis.cpp
    ../frequency_analysis/frequency_analysis.cpp
    ../watermark_research/watermark.cpp
    ../restoration/restoration.cpp
    ../quality/quality.cpp
    ../encoder/encoder.cpp
)

target_include_directories(pe_tests PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/..
    ${CMAKE_CURRENT_SOURCE_DIR}/../stb
)

target_compile_options(pe_tests PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)

add_executable(pe_fixture_tests
    fixtures_tests.cpp
    ../decoder/decoder.cpp
    ../metadata/inspector.cpp
    ../pixel_analysis/pixel_analysis.cpp
    ../frequency_analysis/frequency_analysis.cpp
    ../watermark_research/watermark.cpp
    ../restoration/restoration.cpp
    ../quality/quality.cpp
    ../encoder/encoder.cpp
)

target_include_directories(pe_fixture_tests PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/..
    ${CMAKE_CURRENT_SOURCE_DIR}/../stb
)

target_compile_options(pe_fixture_tests PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)

add_executable(pe_regression_tests
    regression_tests.cpp
    ../decoder/decoder.cpp
    ../metadata/inspector.cpp
    ../pixel_analysis/pixel_analysis.cpp
    ../frequency_analysis/frequency_analysis.cpp
    ../watermark_research/watermark.cpp
    ../restoration/restoration.cpp
    ../quality/quality.cpp
    ../encoder/encoder.cpp
)

target_include_directories(pe_regression_tests PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/..
    ${CMAKE_CURRENT_SOURCE_DIR}/../stb
)

target_compile_options(pe_regression_tests PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
