#!/usr/bin/env bash
# Builds and runs the 100-check native engine suite. No fixtures or network needed:
# every input is generated in-process.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${PE_TESTS_BUILD:-/tmp/pixelengine-tests-build}"

echo "== Configuring tests in $BUILD_DIR"
cmake -S "$ROOT/app/src/main/cpp/tests" -B "$BUILD_DIR" -DCMAKE_BUILD_TYPE=Release >/dev/null
echo "== Building"
cmake --build "$BUILD_DIR" -j"$(nproc 2>/dev/null || echo 2)" >/dev/null

echo "== Running"
OUT="$(mktemp)"
"$BUILD_DIR/pe_tests" | tee "$OUT"

if ! grep -q "^TESTS 100 PASS 100 FAIL 0$" "$OUT"; then
  echo "ENGINE TESTS FAILED" >&2
  exit 1
fi
echo "== 100/100 native engine checks passed"
