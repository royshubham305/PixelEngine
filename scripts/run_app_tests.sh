#!/usr/bin/env bash
# Runs the Android app tests on the JVM (Robolectric) against the real C++ engine:
# builds libpixelengine.so for this host, then runs the Gradle unit tests with it.
# Needs a JDK, CMake, a C++20 compiler and the Android SDK (local.properties).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIB_DIR="${PE_HOST_LIB_BUILD:-/tmp/pixelengine-host-jni}"

cmake -S "$ROOT/app/src/main/cpp" -B "$LIB_DIR" -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build "$LIB_DIR" -j"$(nproc 2>/dev/null || echo 2)" >/dev/null
cd "$ROOT"
./gradlew :app:testDebugUnitTest "-Ppe.hostLibDir=$LIB_DIR" "$@"
