# Native engine benchmark / evidence run

Recorded from the standalone host harness (no Android, no emulator). Timings are indicative only and
depend on the machine; correctness values are deterministic for the fixture.

## Environment

| Item | Value |
|---|---|
| Host | Linux x86_64 cloud sandbox, 4 vCPU, ~7 GB RAM |
| Compiler | g++ (C++20, `-O2`) |
| Engine | `0.1.0-native.3` |
| Fixture | `test_images/clean_photo.png` — 640×480 RGB, 359,529 bytes |
| Detector | `pe-ss-dct-qim-1.0` |
| Key | `pe-test-key` (harness), strength 40 |
| Command | `./app/src/main/cpp/harness/build/pe_harness test_images/clean_photo.png /tmp` |

## Raw output

```
ENGINE_VERSION 0.1.0-native.3
INSPECT {"fileName":"test_images/clean_photo.png","format":"PNG","mime":"image/png","fileSize":359529,"width":640,"height":480,"hasAlpha":false,"progressive":false,"truncatedPrefix":false,"detail":"bit depth 8, RGB","structurallyValid":true,"segments":[{"name":"IHDR","bytes":13},{"name":"IDAT","bytes":359472},{"name":"IEND","bytes":0}],"metadataPresence":{"exif":false,"xmp":false,"iptc":false,"iccProfile":false,"c2pa":false,"adobeMarker":false},"notes":["No EXIF/XMP container found. Absence of metadata does not imply absence of AI origin."]}
DECODE ok=1 format=PNG 640x480 ms=9.3
PIXEL ok=1 ms=4.5 noise=4.083 edges=0.0124 sharpness=505.90 blockiness=0.007
FREQ ok=1 ms=18.5 fft=256 dctHigh=0.0328 dwt1=0.0017
DETECT_CLEAN status=NotDetected z=0.717 match=0.5055 blocks=4301
EMBED ms=8.5 blocks=4800 marked=4301
DETECT_MARKED status=Detected z=65.582 match=1.0000 ber=0.0000 conf=1.000
DETECT_WRONG_KEY status=NotDetected z=-0.396
QUALITY_EMBED mse=0.320 psnr=53.080 ssim=0.99548 maxdiff=2
RESTORE ms=167.0 ops=["edge-preserving denoise (35)","compression artifact smoothing (15)","unsharp mask (15)","contrast (5)","saturation (5)"]
QUALITY_RESTORE mse=21.764 psnr=34.753 ssim=0.86224
DETECT_AFTER_RESTORE status=NotDetected z=0.810
QUALITY_IDENTICAL identical=1 psnrInfinite=1 ssim=1.000
ENCODE_PNG ok=1 bytes=578022
ENCODE_JPEG ok=1 bytes=119912
WROTE /tmp/harness_marked.png
DETECT_AFTER_JPEG95 status=Detected z=65.460
```

## Summary

| Check | Expected | Observed | Pass |
|---|---|---|---|
| Container walk | PNG, IHDR/IDAT/IEND, no metadata | Exactly that | ✅ |
| Clean detection | NotDetected, z < 5 | NotDetected, z = 0.717 | ✅ |
| Embed coverage | Most active blocks marked | 4301 / 4800 blocks | ✅ |
| Marked detection | Detected, z ≥ 8 | Detected, z = 65.582, match 1.0000 | ✅ |
| Wrong key | NotDetected | NotDetected, z = −0.396 | ✅ |
| Embed quality | PSNR > 45 dB, SSIM > 0.99 | 53.08 dB, 0.99548, max Δ = 2 | ✅ |
| Restoration runs | All 5 ops applied | All 5 listed | ✅ |
| Restoration disrupts own signal | NotDetected | NotDetected, z = 0.810 | ✅ |
| Identical buffers | PSNR ∞, SSIM 1, identical | All true | ✅ |
| PNG encode | Valid PNG | 578,022 bytes | ✅ |
| JPEG encode | Valid JPEG | 119,912 bytes | ✅ |
| Detector after JPEG 95 | Survives moderate recompression | Detected, z = 65.460 | ✅ |
| Blocking score | Near 0 for a natural image, −1..1 | 0.007 | ✅ |

## Interpretation (honest scope)

- **Detection is key-conditioned and self-referential.** The positive result proves the encoder and
  detector agree on our own lattice; it says nothing about any third-party watermark.
- The wrong-key result and the clean result are the important negative controls: both stay below the
  `z < 5` threshold, so the detector is not simply reporting structure as a watermark.
- The strong z-score after embedding is expected because the fixture is smooth and nearly all selected
  blocks pass the activity gate. Natural, heavily textured images produce lower but still positive
  scores until recompression or resizing destroys the lattice.
- Restoration is ordinary filtering. It **degrades** our own signal (z falls to 0.81), which is expected
  since bilateral smoothing and perturbation attack the DCT coefficient. This is not evidence of
  watermark removal for any third-party system, and the UI never claims it.
- PSNR 53 dB at strength 40 illustrates the expected perceptual footprint (max channel delta 2).

## Native engine suite (100 checks)

`app/src/main/cpp/tests/engine_tests.cpp` contains exactly 100 deterministic checks (compile-time
`static_assert` guarantees the count) covering base64, JSON emission, container identification, header
parsing, decoding, metadata inspection, pixel statistics, frequency analysis, quality metrics, watermark
research and restoration. All inputs are generated in-process; no fixtures or network.

Recorded run on the same host:

```
TESTS 100 PASS 100 FAIL 0
```

The suite caught and drove fixes for: AVIF/HEIF major-brand offset, 1×1/small-image SSIM silently
reporting 1.0, 8×8 blocking attribution on the wrong side of the boundary, C2PA text being counted as
XMP, and an undocumented decode error code. See `docs/testing.md`.

## Re-running

```bash
./scripts/run_native_tests.sh   # harness checks + 100-check engine suite
./scripts/run_engine_tests.sh   # engine suite only
```

`run_native_tests.sh` rebuilds the harness with CMake and fails if any printed check line does not match
the expected markers (clean NotDetected, marked Detected, wrong-key NotDetected, identical PSNR
infinity), then runs the 100-check suite and requires `PASS 100 FAIL 0`.
