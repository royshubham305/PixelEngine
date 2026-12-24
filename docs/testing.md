# Native engine test suite (100 checks)

`app/src/main/cpp/tests/engine_tests.cpp` is a dependency-free host test binary covering the full native
engine. Every input is generated in-process (gradients, deterministic noise, checkerboards, simulated
JPEG blocking, hand-crafted container headers), so the suite needs no fixtures, no Android and no
network. A compile-time `static_assert` keeps the suite at exactly 100 checks.

## Run

```bash
./scripts/run_engine_tests.sh     # builds in /tmp and requires PASS 100 FAIL 0
# or the full native entry point:
./scripts/run_native_tests.sh     # harness checks, then the 100-check suite
```

## Coverage

| Group | Checks | What is asserted |
|---|---|---|
| Base64 | 5 | Padding, 3-byte blocks, round-trip for 9 lengths |
| JSON writer | 8 | Scalars, nesting, comma placement, escapes, control chars, `null` for non-finite, raw fragments |
| Format identification | 8 | JPEG, PNG, WebP, BMP, GIF, AVIF, HEIF major brands, unknown bytes |
| Header parsing | 8 | PNG color types, baseline/progressive SOF, WebP VP8X alpha, BMP, GIF |
| Decoder | 8 | PNG/JPEG round-trips, alpha preservation, WebP rejection, garbage, truncation, oversized dimensions, non-square |
| Metadata inspector | 14 | eXIf, iCCP, XMP text, C2PA text, APP1 Exif/XMP, APP13 IPTC, APP2 ICC, APP14 Adobe, clean note, unknown container, truncated prefix, 48-segment cap |
| Pixel analysis | 10 | Flat/gradient statistics, histogram totals, alpha coverage, Immerkær noise, Sobel edges, Laplacian sharpness, 8×8 blockiness, pixel count |
| Frequency analysis | 8 | Power-of-two bounded FFT, preview payload size, radial normalization, DCT DC variance, high-band ordering, wavelet range, tiny-image rejection, determinism |
| Quality | 10 | Identical buffers, MSE/PSNR formulas, max channel delta, dimension/buffer errors, SSIM range, near-identical SSIM, alpha contribution, 1×1 fallback |
| Watermark research | 15 | Size/key/buffer errors, clean and wrong-key controls, marked detection z ≥ 8, zero BER, fidelity (PSNR > 45), alpha untouched, determinism, key separation, JPEG 95 survival, JSON contract, block accounting, 64×64 behaviour |
| Restoration | 6 | No-op, denoise effectiveness, alpha/dimension preservation, contrast + saturation, cancellation |

## First run: 92/100

```
[010/100] FAIL json non-finite becomes null      <- test bug (missing beginObject)
[019/100] FAIL format AVIF brand
[020/100] FAIL format HEIF brand
[035/100] FAIL decode truncated header
[036/100] FAIL decode oversized dimensions       <- test bug (fixture lacked IDAT)
[042/100] FAIL inspect PNG C2PA text
[060/100] FAIL pixel blockiness
[079/100] FAIL quality 1x1 SSIM
TESTS 100 PASS 92 FAIL 8
```

## Defects found and fixed

| # | Defect | Fix |
|---|---|---|
| 1 | AVIF/HEIF never identified: the ISO-BMFF helper read the box type (`ftyp`) instead of the major brand at offset 8 | read `d + 8` |
| 2 | Header failure returned an undocumented `E_DECODE_HEADER` | unified to documented `E_DECODE` |
| 3 | 1×1 … 7×7 images reported SSIM 1.0 even for black vs white (window loop never ran) | whole-image SSIM fallback when no 8×8 window fits |
| 4 | Blockiness compared gradients on the wrong side of each 8×8 boundary, so real JPEG-style blocking read as *negative* blocking | bucket the x→x+1 crossing when `(x+1) % 8 == 0` |
| 5 | Blockiness divided by the interior gradient, so perfectly blocked images (interior 0) reported 0 | normalized `(b − i) / (b + i)` score in −1..1 |
| 6 | C2PA text chunks were reported as XMP presence | separate XMP (`XML:com.adobe.xmp`) and C2PA detection |
| 7 | `decodeImage` silently truncated `size_t` to `int` for very large inputs | reject > `INT_MAX` with `E_MEMORY` |
| 8 | JPEG end-of-image detection only looked at the last 64 bytes; files with benign trailing bytes were flagged structurally invalid | inspect the last 1 KiB |
| 9 | SOF parsing accepted `segLen == 7` while reading the component byte at offset 9 | require `segLen >= 8` |

## Watermark robustness changes

- Encoder and detector now share one block gate: standard deviation ≥ 2 **and** mean luma in 24..231.
  Both sides evaluate the same predicate, so block counts stay in sync; near-black/near-white blocks
  where clamping corrupts the QIM lattice are excluded instead of silently producing errors.
- `blocksSkipped` is reported in both embed and detect JSON. When no block qualifies, embed JSON adds an
  explicit note instead of implying a successful mark.
- The recorded harness run is unchanged for the natural fixture (match 1.0000, z 65.582, 53.08 dB), which
  confirms the gate does not weaken ordinary images.

## Final run

```
TESTS 100 PASS 100 FAIL 0
```

The suite is deterministic: fixed seeds, no timings in assertions, no file or network I/O.

---

# Field set: generated images

Five images were generated with the project's image generation tool and committed under
`test_images/generated/`: a 1536×1024 landscape, a 1024×1024 portrait, a 1024×1536 night street, a
1024×768 flat poster and a 1280×1024 fabric macro. Derivative files cover the formats the app must
accept: baseline JPEG q92, progressive JPEG, JPEG with EXIF (Make/Model/Software/DateTime/DateTimeOriginal
and Orientation = 6), WebP q90, indexed PNG and grayscale+alpha PNG.

Every generated PNG carries a `caBX` chunk containing a JUMBF box whose description is `jumdc2pa` — a
real C2PA manifest container. The engine reports `c2pa: true` and explicitly keeps verification
`Unsupported`. It does **not** claim the images are AI-generated, and absence of C2PA would say nothing
either way.

## Measured on the engine (harness, strength 40)

| Fixture | Size | noise σ | clean z | marked z | embed PSNR | after restore | after JPEG-95 |
|---|---|---|---|---|---|---|---|
| lake | 1536×1024 | 2.83 | 0.97 | 134.5 | 53.83 dB | Detected | Detected |
| portrait | 1024×1024 | 2.16 | −0.54 | 86.8 | 55.78 dB | Detected | Detected |
| night | 1024×1536 | 1.88 | 0.37 | 93.2 | 57.00 dB | Detected | Detected |
| poster | 1024×768 | 1.96 | 1.04 | 55.6 | 58.52 dB | NotDetected (z 4.16) | Detected |
| fabric | 1280×1024 | 3.15 | 0.19 | 133.7 | 53.09 dB | Detected | Detected |
| lake q92 JPEG | 1536×1024 | 2.19 | 0.34 | 128.0 | 53.92 dB | Detected | Detected |
| portrait EXIF JPEG | 1024×1024 | 1.81 | 0.38 | 86.8 | 55.59 dB | Detected | Detected |
| poster palette PNG | 1024×768 | 1.93 | 0.93 | 46.0 | 60.11 dB | NotDetected | Detected |
| portrait gray+α PNG | 1024×1024 | 2.12 | −0.55 | 87.3 | 55.75 dB | Detected | Detected |

Observations:

- Clean controls stay far below the `z < 5` threshold (max 1.04); wrong keys do the same.
- The mark survives real JPEG-95 recompression on every fixture.
- Restoration is ordinary filtering: it degrades the signal on smooth images (poster → NotDetected) but
  not on textured ones. The UI reports this honestly; it is not removal evidence for third-party marks.
- Progressive JPEG, palette PNG, grayscale+alpha PNG and EXIF JPEG all decode to the declared dimensions.
- WebP is inspected natively (1024×1536, VP8) and the native decoder returns `E_CODEC_UNSUPPORTED` by
  design; the Android layer uses the platform WebP codec.

## Defects this field set exposed

| Defect | Fix |
|---|---|
| A truncated `caBX` header (prefix inspection of a large PNG) lost the C2PA signal because presence was only read after a full chunk-length check | mark `p.c2pa` on the `caBX` type in the truncated branch too |
| C2PA presence relied only on a byte scan; segment names said `caBX` with no meaning | label carriers `C2PA / JUMBF (caBX)`, `APP11 / JUMBF (C2PA)`, `C2PA / JUMBF`; set presence from the carrier type |
| 42 consecutive `IDAT` chunks per PNG filled the 48-entry segment budget | coalesce consecutive IDAT into `IDAT (N chunks)` |
| JPEG APP11 JUMBF was indistinguishable from other APP11 data | detect the `jumdc2pa` description box |

## Fixture suite

`app/src/main/cpp/tests/fixtures_tests.cpp` turns these observations into 108 regression assertions
(formats, dimensions, C2PA labels, IDAT coalescing, decode paths, clean/marked/wrong-key controls,
fidelity, JPEG-95 survival, bounded-prefix C2PA).

```bash
./scripts/run_fixture_tests.sh
# FIXTURE TESTS TOTAL 108 FAIL 0
./scripts/run_native_tests.sh   # harness + 100 synthetic checks + fixture suite
```

---

# Stress set: 25 generated images

A second, broader field set of twenty-five generated images was run through the harness to look for
defects outside the five-image fixture set. It mixes photos, flat UI, line art, pixel art, text pages,
star fields, texture and a 1792×1024 panorama (31.7 MP total).

```bash
python3 scripts/stress_batch.py test_images/stress
# STRESS TOTAL 25 PASS 25 FAIL 0
```

All 25 decoded as structurally valid PNGs, all clean and wrong-key controls stayed `NotDetected`
(max clean z 1.83), every marked image was `Detected` (z 35.5..139.4) with PSNR 53.07..62.26 dB and a
max channel delta of 2, and every mark survived JPEG-95. No engine defect was reproduced, so the engine
binary was not changed. Restoration lowered the mark below the detection floor on three flat images
(UI, line art, product cut-out) and to Inconclusive on two others (z ≈ 7); this is the intended effect
of the optional filter and is reported honestly.

The detailed table, restoration analysis, generator size deviations, and the C2PA presence-only note
are in [`docs/stress-test.md`](stress-test.md). Raw measurements are in `docs/stress-results.csv` and
`docs/stress-results.json`; the contact sheet is `docs/stress-contact-sheet.jpg`.
