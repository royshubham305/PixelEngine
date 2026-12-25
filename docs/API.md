# PixelEngine native API

The engine is plain C++20 with no Android dependency except `native_bridge.cpp`. All long-running
operations accept a `JobContext` for cooperative cancellation and progress.

```
core/image.h          RGBA8 Image, Error, safety limits
core/json.h           minimal JSON writer (strings escaped)
core/job.h            JobRegistry + JobContext
core/base64.h         preview encoder
decoder/              format identification, header parsing, stb decode
metadata/             byte-level container inspection
pixel_analysis/       histograms and spatial statistics
frequency_analysis/   sampled FFT, DCT bands, Haar wavelets
watermark_research/   own QIM encoder + key-conditioned detector
restoration/          ordinary restoration pipeline
quality/              MSE / PSNR / SSIM
encoder/              PNG / JPEG output
```

## Image

```cpp
struct Image {
    int width, height;
    std::vector<uint8_t> rgba;  // tightly packed RGBA8, sRGB
    bool valid() const;
    uint8_t* at(int x, int y);
};
```

`Image` is always RGBA8. Alpha is preserved where the operation supports it; JPEG encoding composites
transparency on a caller-supplied background color.

## Job control

```cpp
auto state = pe::JobRegistry::create(jobId);            // Android: one per JNI job
pe::JobContext job(jobId, state, [](stage, done, total) { /* progress */ });
// … long operation …
pe::JobRegistry::cancel(jobId);                          // from another thread
```

Operations check `job.cancelled()` at row granularity and report stage progress. Stage names currently
emitted:

`pixel_analysis`, `frequency_prepare`, `frequency_fft`, `frequency_dct`, `frequency_dwt`,
`watermark_embed`, `watermark_detect`, `restore_denoise`, `restore_artifacts`, `restore_color`,
`restore_done`.

## Inspection JSON

```cpp
std::string pe::inspectBinary(const uint8_t* data, size_t len,
                              const std::string& fileName, bool truncatedPrefix);
```

```json
{
  "fileName": "photo.png",
  "format": "PNG",
  "mime": "image/png",
  "fileSize": 359529,
  "width": 640,
  "height": 480,
  "hasAlpha": false,
  "progressive": false,
  "truncatedPrefix": false,
  "detail": "bit depth 8, RGB",
  "structurallyValid": true,
  "segments": [
    { "name": "IHDR", "bytes": 13 },
    { "name": "IDAT", "bytes": 359472 },
    { "name": "IEND", "bytes": 0 }
  ],
  "metadataPresence": {
    "exif": false, "xmp": false, "iptc": false,
    "iccProfile": false, "c2pa": false, "adobeMarker": false
  },
  "notes": ["No EXIF/XMP container found. …"]
}
```

Unknown containers return `format: "Unknown"`, `structurallyValid: false` and an explanatory note.

Segment list:
- Consecutive PNG `IDAT` chunks are coalesced into one entry, named `IDAT (N chunks)`, so large files do
  not exhaust the 48-entry budget with pixel data alone.
- C2PA carriers are labelled by role: PNG `caBX` → `C2PA / JUMBF (caBX)`, JPEG APP11 JUMBF whose
  description box starts with `jumdc2pa` → `APP11 / JUMBF (C2PA)`, WebP `C2PA` chunk →
  `C2PA / JUMBF`. A truncated `caBX` header during prefix inspection is still reported as C2PA.
- `metadataPresence.c2pa` is set by those carriers or a `c2pa` label in a metadata segment. Pixel data is
  never scanned. Presence is an
  observation only; signatures are never verified and the note states `Unsupported`.

## Analysis JSON

```cpp
std::string pe::pixelAnalysisJson(const pe::PixelAnalysis&);
std::string pe::frequencyAnalysisJson(const pe::FrequencyAnalysis&);
```

The JNI layer merges them:

```json
{
  "engineVersion": "0.2.0-native.4",
  "reportSchema": 1,
  "jobId": "…",
  "dimensions": { "width": 640, "height": 480 },
  "colorSpace": "sRGB 8-bit RGBA (decoded by platform; ICC applied where supported)",
  "analysisMetrics": {
    "pixel": {
      "histograms": {
        "r": [ …256… ], "g": [ … ], "b": [ … ], "luma": [ … ]
      },
      "channelStats": {
        "r": { "mean": …, "stdDev": …, "min": …, "max": …, "entropy": … },
        "g": { … }, "b": { … }, "luma": { … }
      },
      "alphaCoverage": 1.0,
      "noiseSigma": 4.08,
      "edgeDensity": 0.0124,
      "sharpness": 505.9,
      "blockiness": 0.007,
      "pixels": 307200
    },
    "frequency": {
      "fftSize": 256,
      "samplingNote": "Downsampled luminance plane; not a full-resolution global FFT.",
      "previewWidth": 128, "previewHeight": 128,
      "previewBase64": "…",
      "radial": [ …64 normalized bins… ],
      "dct": { "blocks": …, "midFrequencyRatio": …, "highFrequencyRatio": …, "dcVariance": … },
      "wavelet": { "level1DetailRatio": …, "level2DetailRatio": …, "level3DetailRatio": … }
    }
  }
}
```

The report currently has no `warnings` array; the parser treats it as optional.

Pixel statistics:
- entropy is computed over 256-bin luma histogram (bits/pixel).
- noise uses the Immerkær 3×3 kernel approximation.
- edge density uses a Sobel threshold.
- sharpness is variance of the Laplacian.
- blockiness is a normalized 8×8 boundary-excess score in −1..1: `(boundary − interior) / (boundary + interior)` over luma gradients. 0 means boundaries match the interior; 1 means discontinuities exist only on block edges (JPEG-style blocking). The gradient crossing from x to x+1 is attributed to the boundary when `(x+1) % 8 == 0`.

Frequency statistics:
- FFT works on a Hann-windowed, ≤256×256 downsampled luma plane; the preview is 128×128 8-bit
  log-magnitude, base64-encoded row-major.
- DCT band ratios are measured on 8×8 blocks of that plane. Haar ratios are each level's share of the
  plane's non-DC energy.

## Watermark research

```cpp
constexpr const char* pe::kDetectorVersion = "pe-ss-dct-qim-1.0";

pe::Error pe::embedWatermark(Image&, const std::string& key, int strength,
                             const JobContext&, WatermarkResult&);
pe::Error pe::detectWatermark(const Image&, const std::string& key, int strength,
                              const JobContext&, WatermarkResult&);
```

- Requires width and height ≥ 64.
- `strength` is clamped to 1..100; quantization step `q = 6 + 0.3·strength`.
- Detection **must** use the same `strength` as embedding.
- Status calibration: `z ≥ 8 → Detected`, `5 ≤ z < 8 → Inconclusive`, `z < 5 → NotDetected`.
- `keyHash` is a 32-bit truncation of the internal FNV-1a seed, for UI correlation only.

Detection JSON:

```json
{
  "detector": "pe-ss-dct-qim-1.0",
  "detectorScope": "Own test encoder only (QIM, key-selected DCT coefficient).",
  "status": "Detected",
  "blocksEvaluated": 4301,
  "blocksSkipped": 0,
  "matchRate": 1.0,
  "ber": 0.0,
  "zScore": 65.582,
  "confidence": 1.0,
  "keyHash": "…",
  "calibration": "z >= 8 Detected, 5 <= z < 8 Inconclusive, z < 5 NotDetected (one-sided, key-conditioned).",
  "limitations": "No proprietary detector access. …"
}
```

Embed JSON adds `embedded`, `strength`, `blocksMarked`, `blocksSkipped`, nested `detectAfterEmbed`, and `note`.

Encoder and detector share one block gate: standard deviation ≥ 2 (skip flat blocks) and mean luma in
24..231 (skip near-black/near-white blocks where rounding and clamping make the lattice unreliable).
Because both sides evaluate the same predicate, block counts stay in sync. When no block qualifies,
`blocksMarked` is 0, `detectAfterEmbed.status` is `Inconclusive`, and the note states why.

## Restoration

```json
{ "denoise": 35, "artifactReduction": 15, "sharpen": 15, "contrast": 5, "saturation": 5 }
```

| Field | Range | Effect |
|---|---|---|
| `denoise` | 0–100 | Bilateral filter, radius 2, range σ scaling with strength |
| `artifactReduction` | 0–100 | Deblocking: ramps small steps across the detected 8×8 grid, leaves real edges and texture |
| `sharpen` | 0–100 | Unsharp mask against 3×3 blur |
| `contrast` | −100–100 | Linear contrast about 128 |
| `saturation` | −100–100 | Mix around luma |

Result JSON: `{ "engineVersion", "operationsApplied": [...], "dimensionsPreserved": true, "note" }`.
Alpha and dimensions are preserved; values are clamped to 8-bit.

## Quality

```cpp
pe::Error pe::compareImages(const Image& a, const Image& b, QualityMetrics&);
```

Buffers must have identical dimensions. Returns MSE, PSNR (with `psnrInfinite` when MSE is zero), 8×8
SSIM on luma with stride 4 (last row/column mirrored when partial), max absolute channel delta and an
`identical` flag.

## Encoder

```cpp
pe::Error pe::encodeImage(const Image&, const std::string& format, int quality,
                          uint8_t bgR, uint8_t bgG, uint8_t bgB, std::vector<uint8_t>& out);
```

- `PNG`: lossless, alpha preserved.
- `JPEG`: quality 1–100, alpha composited on the supplied background.
- `WEBP` and anything else: `E_ENCODER_UNSUPPORTED` (Android uses `Bitmap.compress` instead).

## JNI surface

`com.pixelengine.engine.NativeEngine` (Kotlin) ↔ `native_bridge.cpp`:

| Kotlin | JNI symbol | Notes |
|---|---|---|
| `nativeVersion(): String` | `Java_com_pixelengine_engine_NativeEngine_nativeVersion` | engine string |
| `nativeSelfTest(): String` | `…_nativeSelfTest` | runs a small internal pipeline |
| `nativeInspect(bytes, name, truncated)` | `…_nativeInspect` | JSON inspection |
| `nativeAnalyze(buffer, w, h, jobId, progress)` | `…_nativeAnalyze` | direct RGBA buffer |
| `nativeDetect(buffer, w, h, key, strength, jobId, progress)` | `…_nativeDetect` | JSON detection |
| `nativeEmbed(buffer, w, h, key, strength, jobId, progress)` | `…_nativeEmbed` | modifies buffer in place |
| `nativeRestore(buffer, w, h, paramsJson, jobId, progress)` | `…_nativeRestore` | modifies buffer in place |
| `nativeCompare(a, b, w, h)` | `…_nativeCompare` | JSON quality |
| `nativeEncode(buffer, w, h, format, quality, background)` | `…_nativeEncode` | returns bytes or throws |
| `nativeConvertAlpha(buffer, w, h, premultiply)` | `…_nativeConvertAlpha` | in-place premultiplied/straight alpha |
| `nativeAbort(jobId)` | `…_nativeAbort` | cooperative cancellation |

All pixel buffers are **direct** `ByteBuffer`s holding tightly packed RGBA8. Native code copies into an
internal `Image` before processing, so the caller's buffer position is never relied upon.

Progress callback:

```kotlin
fun interface NativeProgress {
    fun onProgress(stage: String, completed: Long, total: Long)
}
```

Errors are JSON `{"errorCode":"E_*","errorMessage":"…"}`. `nativeEncode` throws
`java.lang.IllegalStateException` on failure because its return type is `byte[]`.

Error codes:

`E_FORMAT`, `E_CODEC_UNSUPPORTED`, `E_DECODE`, `E_DIMENSIONS`, `E_MEMORY`, `E_BUFFER`, `E_CANCELLED`,
`E_KEY`, `E_TOO_SMALL`, `E_ENCODE`, `E_ENCODER_UNSUPPORTED`, `E_INTERNAL`, `E_NATIVE`, `E_IO`
(Android side for unreadable URIs).

## Host harness

`harness/main.cpp` links every module except JNI and drives the engine on files. It prints one line per
step (`INSPECT`, `DECODE`, `PIXEL`, `FREQ`, `DETECT_CLEAN`, `EMBED`, …) and writes working PNGs to the
output directory. See `docs/benchmark.md` for the recorded run.
