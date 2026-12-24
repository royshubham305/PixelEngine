#!/usr/bin/env bash
# Runs the fixture suite over the generated-image field set in
# test_images/generated (PNG with C2PA caBX, progressive/EXIF JPEG,
# palette and grayscale+alpha PNG, WebP).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${PE_TESTS_BUILD:-/tmp/pixelengine-tests-build}"
FIXTURES="$ROOT/test_images/generated"

if [[ ! -d "$FIXTURES" ]]; then
  echo "Missing fixtures directory: $FIXTURES" >&2
  exit 1
fi

echo "== Configuring tests in $BUILD_DIR"
cmake -S "$ROOT/app/src/main/cpp/tests" -B "$BUILD_DIR" -DCMAKE_BUILD_TYPE=Release >/dev/null
echo "== Building"
cmake --build "$BUILD_DIR" -j"$(nproc 2>/dev/null || echo 2)" >/dev/null

echo "== Running fixture suite"
OUT="$(mktemp)"
"$BUILD_DIR/pe_fixture_tests" "$FIXTURES" | tee "$OUT"

if ! grep -q "FIXTURE TESTS TOTAL .* FAIL 0$" "$OUT"; then
  echo "FIXTURE TESTS FAILED" >&2
  exit 1
fi
echo "== Fixture suite passed"
