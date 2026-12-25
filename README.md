# PixelEngine

An offline Android application for **image structure inspection, pixel/frequency analysis, ordinary
restoration and controlled watermark research**. It pairs a Jetpack Compose UI with an independently
reusable C++20 native engine built through the NDK.

The app deliberately does **not** claim to detect, verify or remove proprietary watermarks (SynthID,
C2PA signatures, vendor forensic marks). It reports what can actually be measured offline and labels
everything else **Unsupported** or **Not Found**.

---

## What it does

### Analysis
- Magic-byte format identification and container walks:
  - JPEG marker segments (SOI … EOI, SOS scanning)
  - PNG chunks (IHDR, PLTE, IDAT, tEXt/zTXt/iTXt, eXIf, iCCP, …)
  - WebP RIFF chunks (VP8/VP8L/VP8X, EXIF, XMP , ICCP)
- Metadata **presence** for EXIF, XMP, IPTC, ICC and C2PA-like payloads.
  - EXIF values are summarized through `androidx.exifinterface`; GPS is reported as present but
    coordinates are not displayed.
  - C2PA is always shown as **Unsupported**: bytes may be detected, signatures are not verified.
- Pixel statistics: RGB/luma histograms, mean/σ/min/max/entropy, Immerkær noise estimate, Sobel edge
  density, Laplacian sharpness, 8×8 blockiness, alpha coverage.
- Frequency views:
  - 256×256 Hann-windowed FFT (downsampled) with log-magnitude preview and 64-bin radial spectrum.
  - 8×8 DCT band-energy ratios (mid/high) and DC variance over sampled blocks.
  - Three-level Haar wavelet detail ratios.
- Quality metrics between buffers: MSE, PSNR (with explicit ∞ for identical buffers), 8×8/stride-4 SSIM,
  max channel delta.

### Restoration & export
- Edge-preserving bilateral denoise, JPEG block-edge smoothing, unsharp mask, contrast and
  saturation. Every operation is off by default; parameters are clamped and reported back.
- Before/after draggable compare slider and live PSNR/SSIM feedback.
- Export to **Pictures/PixelEngine** through MediaStore (API 29+, `IS_PENDING`),
  a user-chosen document on API 26–28, or share a private cache copy through FileProvider.
- PNG/JPEG encoding is native (stb_image_write). WebP uses the platform encoder because the native
  encoder intentionally reports `E_ENCODER_UNSUPPORTED` for WebP.
- Exports are **new files**. Re-encoding does not carry the source EXIF/XMP/IPTC blocks, and the
  original file is never opened for write.

### Clean metadata
- Shows the hidden file information in one or more pictures (location, camera, software, embedded text,
  Content Credentials) and saves clean copies. Each copy is inspected again before it is saved.
- Copies are re-encoded in the source format where possible (JPEG/WebP at the quality set in Settings).
- File information only: invisible pixel watermarks such as SynthID are neither detected nor removed.

### Watermark research lab (experimental)
- Our own key-seeded QIM encoder writes one bit per 8×8 block into a key-selected mid-frequency DCT
  coefficient, gated by local activity.
- The detector scores key-selected blocks with a one-sided z-test:
  `z ≥ 8 → Detected`, `5 ≤ z < 8 → Inconclusive`, `z < 5 → NotDetected`.
- The UI shows block counts, match rate, BER, z-score, key hash, calibration and limitations.
- It is a **controlled test encoder**, not a third-party detector. Wrong keys and unmarked images are
  expected to return `NotDetected`.

### Batch, history, settings
- Sequential batch analysis with per-item state, cancellation, retry and a memory budget check before
  decode.
- Local-only history (summary + thumbnail) in app storage; deleting history never deletes originals.
- Settings: theme (system/dark/light), default export format, JPEG/WebP quality, decode memory budget.
- Dark premium palette (`#101216`, `#1B1E27`, `#A5B4FC`, `#F5F5F7`, `#9CA3AF`, `#86EFAC`, `#FCD34D`),
  Material 3, 16 dp side margins, 12–20 dp cards, 48 dp touch targets.

---

## Offline guarantees

- **No `INTERNET` permission** is declared in `AndroidManifest.xml`.
- No accounts, analytics, ads, telemetry or remote APIs.
- All mathematical processing happens in the bundled native library.
- Image import uses the system photo picker; the app only receives the selected URI.

Limits worth knowing:
- `BitmapFactory`/`ImageDecoder` may decode AVIF/HEIF on newer devices, but full structural
  inspection covers JPEG, PNG and WebP. HEIF/AVIF get a top-level box walk; other formats are not walked.
- Metadata **absence** is not evidence that an image is not AI-generated. Presence is not proof that it
  is. The app states this in the UI and in reports.

---

## Project layout

```
PixelEngine/
├── app/src/main/
│   ├── java/com/pixelengine/
│   │   ├── PixelEngineApp.kt          # Application + manual container
│   │   ├── MainActivity.kt
│   │   ├── domain/Models.kt
│   │   ├── engine/NativeEngine.kt     # JNI facade
│   │   ├── engine/EngineJson.kt       # JSON → domain parsers
│   │   ├── repository/                # settings, engine bridge
│   │   ├── storage/                   # history, MediaStore export
│   │   ├── viewmodel/AppViewModel.kt
│   │   └── ui/                        # theme, components, navigation, screens
│   ├── cpp/                           # standalone C++20 engine
│   │   ├── core/                      # Image, Json, JobRegistry, base64
│   │   ├── decoder/                   # magic bytes, JPEG/PNG/WebP headers, stb decode
│   │   ├── metadata/                  # container walks + presence
│   │   ├── pixel_analysis/
│   │   ├── frequency_analysis/
│   │   ├── watermark_research/
│   │   ├── restoration/
│   │   ├── quality/
│   │   ├── encoder/
│   │   ├── native_bridge.cpp          # JNI only
│   │   ├── harness/                   # host-only test executable
│   │   ├── tests/                     # 100-check suite + generated-image fixtures
│   │   └── stb/                       # vendored stb_image, stb_image_write
│   └── res/
├── docs/API.md                        # native + JNI contracts
├── docs/benchmark.md                  # measured harness results
├── docs/stress-test.md                # 25-image stress batch report
├── docs/testing.md                    # 100-check native engine suite
├── research/README.md                 # watermark method & limitations
├── scripts/run_native_tests.sh
├── scripts/run_engine_tests.sh
├── scripts/run_fixture_tests.sh
├── scripts/stress_batch.py            # batch harness runner + failure checks
└── test_images/                       # synthetic fixtures + generated/ stress/ sets
```

The native engine does not depend on Android except for `native_bridge.cpp` and the logging library,
which is why the harness can build and run it on a Linux host.

---

## Build

Requirements:
- JDK 17+ (JDK 21 tested)
- Android SDK platform 35, build-tools 35.0.0
- NDK **27.2.12479018**
- CMake 3.22.1 (SDK `cmake;3.22.1`)

`local.properties` must point at the SDK (`sdk.dir=/opt/android-sdk` in CI). Then:

```bash
./gradlew :app:assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

Release build (unsigned unless you supply a keystore):

```bash
./gradlew :app:assembleRelease
```

ABIs: `arm64-v8a` (primary) and `x86_64` (emulators). Min SDK 26, target/compile SDK 35.

A prebuilt debug APK (native engine `0.2.0-native.4`) is included at `dist/PixelEngine-debug.apk`.

### Native host harness

The engine can be tested without Android:

```bash
cd app/src/main/cpp/harness
cmake -S . -B build -DCMAKE_BUILD_TYPE=Release
cmake --build build -j
cd /data/PixelEngine
./app/src/main/cpp/harness/build/pe_harness test_images/clean_photo.png /tmp
```

Or run the wrapper:

```bash
./scripts/run_native_tests.sh
```

The harness inspects the fixture, analyzes it, embeds/detects our test mark, checks wrong-key and
restoration behavior, verifies PSNR/SSIM, encodes PNG/JPEG and re-detects after JPEG quality 95.
Expected key results are recorded in `docs/benchmark.md`.

### Native engine suite

```bash
./scripts/run_engine_tests.sh    # → TESTS 100 PASS 100 FAIL 0
```

Exactly 100 deterministic checks over base64, JSON, container identification, header parsing, decoding,
metadata inspection, pixel/frequency statistics, quality metrics, watermark research and restoration.
Inputs are generated in-process; nothing is downloaded. Details and the defects it caught are in
`docs/testing.md`.

### Generated-image fixture suite

```bash
./scripts/run_fixture_tests.sh   # → FIXTURE TESTS TOTAL 108 FAIL 0
```

Runs the engine over `test_images/generated/`: five generated frames (1536×1024 to 1024×1536) plus
baseline/progressive/EXIF JPEG, WebP, indexed and grayscale+alpha PNG. The PNGs carry real C2PA `caBX`
(JUMBF) chunks, which the inspector reports as presence-only with verification `Unsupported`.
`./scripts/run_native_tests.sh` runs the harness, the 100-check suite, this fixture suite and the
regression suite.

### App tests

```bash
./scripts/run_app_tests.sh
```

Builds the engine for the host JVM and drives the real view model, storage and Compose screens with it
(Robolectric). Screenshots of every screen in both themes land in `app/build/screenshots`. Plain
`./gradlew test` skips the engine-backed tests. Findings and fixes are listed in `docs/audit.md`.

### 25-image stress batch

```bash
python3 scripts/stress_batch.py test_images/stress
# → STRESS TOTAL 25 PASS 25 FAIL 0
```

Runs twenty-five varied generated images (photos, UI, line art, pixel art, text pages, star fields,
texture) through decode, inspection, controlled mark embed/detect, wrong-key control, restoration,
quality and JPEG-95 survival. It exits non-zero on a hard failure: decode/structure error, clean or
wrong-key false positive, marked image not Detected with ≥100 active blocks, PSNR ≤ 40 dB, or loss of
the mark after JPEG-95. Restoration degrading the mark is reported, not failed. Full measurements:
`docs/stress-test.md`, `docs/stress-results.csv`.

---

## Reproducing fixtures

`test_images/` contains small fixtures generated with Python's standard library (no web assets):

- `clean_photo.png` — 640×480 synthetic RGB gradient/checker with noise.
- `generated/` — five frames produced with the project's image generation tool plus format variants
  (JPEG, progressive JPEG, EXIF JPEG, WebP, palette PNG, gray+alpha PNG). These carry real C2PA
  `caBX` chunks and are used by the fixture suite.
- `alpha_shape.png` — 320×240 RGBA with transparency.

They contain no copyrighted material.

---

## Honest limitations

- **No proprietary watermark detection or removal.** There is no SynthID API access, no C2PA
  signature verifier, and no attempt to defeat a third-party system.
- The lab detector only recognizes marks produced by the bundled encoder with the same key.
- Restoration is ordinary image processing. It can degrade a watermark, but that is not verified as
  removal and is not presented as such.
- Metadata presence is a structural observation. It says nothing about authorship or AI generation.
- Structural inspection is bounded (16 MiB prefix in the app; full file in the harness) and reports
  truncation instead of silently guessing.
- Frequency visualization is downsampled for responsiveness; sizes are shown in the UI.

---

## Third-party notices

- `stb_image.h`, `stb_image_write.h` — public domain / MIT (Sean Barrett et al.).
- AndroidX, Jetpack Compose, Kotlin coroutines — Apache License 2.0.
