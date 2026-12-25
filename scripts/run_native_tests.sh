#!/usr/bin/env bash
# Builds and runs the standalone C++ engine harness on the synthetic fixture.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${PE_HARNESS_BUILD:-$ROOT/app/src/main/cpp/harness/build}"
FIXTURE="$ROOT/test_images/clean_photo.png"
OUT_DIR="$(mktemp -d)"
LOG_FILE="$(mktemp)"

if [[ ! -f "$FIXTURE" ]]; then
  echo "Missing fixture: $FIXTURE" >&2
  exit 1
fi

echo "== Configuring harness in $BUILD_DIR"
cmake -S "$ROOT/app/src/main/cpp/harness" -B "$BUILD_DIR" -DCMAKE_BUILD_TYPE=Release >/dev/null
echo "== Building"
cmake --build "$BUILD_DIR" -j"$(nproc 2>/dev/null || echo 2)" >/dev/null

echo "== Running"
"$BUILD_DIR/pe_harness" "$FIXTURE" "$OUT_DIR" | tee "$LOG_FILE"

fail() {
  echo "CHECK FAILED: $1" >&2
  exit 1
}

grep -q "DETECT_CLEAN status=NotDetected" "$LOG_FILE" || fail "clean image was not rejected"
grep -q "DETECT_MARKED status=Detected" "$LOG_FILE" || fail "embedded mark was not detected"
grep -q "DETECT_WRONG_KEY status=NotDetected" "$LOG_FILE" || fail "wrong key produced a false positive"
grep -q "QUALITY_IDENTICAL identical=1 psnrInfinite=1" "$LOG_FILE" || fail "identical buffers not reported as such"
grep -q "QUALITY_EMBED .*psnr=5[0-9]\." "$LOG_FILE" || fail "embed fidelity below 50 dB"
grep -q "ENCODE_PNG ok=1" "$LOG_FILE" || fail "PNG encode failed"
grep -q "ENCODE_JPEG ok=1" "$LOG_FILE" || fail "JPEG encode failed"
grep -q "DETECT_AFTER_JPEG95 status=Detected" "$LOG_FILE" || fail "mark did not survive JPEG q95"

echo "== All native checks passed. Artifacts: $OUT_DIR"
echo "== Running the 100-check engine suite"
"$ROOT/scripts/run_engine_tests.sh"
echo "== Running the generated-image fixture suite"
"$ROOT/scripts/run_fixture_tests.sh"
echo "== Running the regression suite"
"$ROOT/scripts/run_regression_tests.sh"
