#!/usr/bin/env bash
# Runs the native regression suite: one check group per defect fixed in the
# v0.2.0 audit (docs/audit.md).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${PE_TESTS_BUILD:-/tmp/pixelengine-tests-build}"

cmake -S "$ROOT/app/src/main/cpp/tests" -B "$BUILD_DIR" -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build "$BUILD_DIR" -j"$(nproc 2>/dev/null || echo 2)" >/dev/null
"$BUILD_DIR/pe_regression_tests" "$ROOT/test_images/generated"
