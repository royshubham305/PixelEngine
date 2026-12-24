# Stress set: 25 generated images

Twenty-five varied images were generated with the image tool, copied to
`test_images/stress/`, and run through the native harness. The set deliberately mixes photographs,
flat UI, line art, pixel art, product cut-outs, text-heavy pages, low-light star fields, gradients and
fine repeating texture. Total input area is 31.7 MP; the largest image is 1792×1024.

The harness exercises the full native path on each file: container inspection, decode to RGBA, pixel and
frequency analysis, controlled mark embed/detect, wrong-key control, restoration, quality comparison,
PNG/JPEG encode and a JPEG-95 round-trip detect.

![Stress set contact sheet](stress-contact-sheet.jpg)

## Result

```
STRESS TOTAL 25 PASS 25 FAIL 0
```

No engine defect was reproduced by this batch, so no engine code was changed. The reproducible runner
and raw measurements are `scripts/stress_batch.py`, `docs/stress-results.csv` and
`docs/stress-results.json`.

| # | Image | Size | noise σ | clean z | active blocks | marked z | embed PSNR | restore (z) | JPEG-95 |
|---|---|---|---|---|---|---|---|---|---|
| 01 | s01_ui | 1024×768 | 1.77 | -0.93 | 1,261 | 35.5 | 62.26 dB | NotDetected (4.01) | Detected |
| 02 | s02_lineart | 1024×1024 | 3.06 | -1.32 | 3,593 | 59.9 | 59.44 dB | NotDetected (3.81) | Detected |
| 03 | s03_pixelart | 1024×1024 | 0.68 | -0.51 | 12,074 | 109.9 | 53.47 dB | Detected (22.56) | Detected |
| 04 | s04_product | 1024×1024 | 0.69 | +0.11 | 4,285 | 65.3 | 58.26 dB | NotDetected (3.47) | Detected |
| 05 | s05_fog | 1536×1024 | 1.90 | -0.19 | 14,487 | 120.3 | 54.82 dB | Detected (11.48) | Detected |
| 06 | s06_stars | 1536×1024 | 2.62 | +0.11 | 5,376 | 73.3 | 59.13 dB | Inconclusive (7.00) | Detected |
| 07 | s07_city | 1792×1024 | 2.19 | -0.15 | 19,437 | 139.4 | 54.20 dB | Detected (30.63) | Detected |
| 08 | s08_portrait | 768×1024 | 1.47 | -0.23 | 6,038 | 77.7 | 55.48 dB | Detected (11.70) | Detected |
| 09 | s09_food | 1280×1024 | 4.52 | +0.60 | 15,463 | 124.3 | 53.84 dB | Detected (33.20) | Detected |
| 10 | s10_dog | 1024×1024 | 1.91 | -0.30 | 13,647 | 116.8 | 53.07 dB | Detected (26.13) | Detected |
| 11 | s11_flower | 1024×1024 | 1.27 | -0.55 | 10,396 | 102.0 | 54.21 dB | Detected (17.76) | Detected |
| 12 | s12_facade | 1024×1536 | 1.23 | -0.37 | 15,180 | 123.2 | 54.30 dB | Detected (23.79) | Detected |
| 13 | s13_water | 1536×1024 | 0.94 | +1.53 | 16,170 | 127.2 | 54.02 dB | Detected (49.76) | Detected |
| 14 | s14_bokeh | 1024×1536 | 0.57 | -0.04 | 2,270 | 47.6 | 62.04 dB | Detected (9.21) | Detected |
| 15 | s15_comic | 1200×896 | 3.81 | -1.00 | 11,347 | 106.5 | 54.32 dB | Detected (21.21) | Detected |
| 16 | s16_document | 1024×1280 | 3.10 | -0.24 | 12,247 | 110.6 | 54.62 dB | Detected (19.32) | Detected |
| 17 | s17_typography | 768×1024 | 3.64 | +0.97 | 11,026 | 105.0 | 53.11 dB | Detected (9.02) | Detected |
| 18 | s18_milkyway | 1792×1024 | 4.07 | +1.66 | 18,624 | 136.5 | 54.48 dB | Detected (14.99) | Detected |
| 19 | s19_mountain | 1536×1024 | 3.08 | -1.30 | 19,363 | 139.1 | 53.45 dB | Detected (25.68) | Detected |
| 20 | s20_3drender | 1024×1024 | 1.09 | +0.91 | 6,753 | 82.1 | 56.10 dB | Inconclusive (7.05) | Detected |
| 21 | s21_textile | 1280×1024 | 2.48 | +1.59 | 16,508 | 128.5 | 53.37 dB | Detected (44.58) | Detected |
| 22 | s22_fish | 1024×768 | 3.18 | +1.57 | 9,775 | 98.9 | 53.51 dB | Detected (24.56) | Detected |
| 23 | s23_dunes | 1536×1024 | 1.62 | +0.01 | 15,969 | 126.3 | 54.18 dB | Detected (26.18) | Detected |
| 24 | s24_neon | 1024×1536 | 1.96 | +1.83 | 14,474 | 120.3 | 54.77 dB | Detected (38.74) | Detected |
| 25 | s25_rainbow | 1024×1024 | 1.68 | -0.08 | 11,577 | 107.6 | 53.76 dB | Detected (18.11) | Detected |

`clean z` and `marked z` are one-sided key-conditioned scores. Detector bands are
`z ≥ 8` Detected, `5 ≤ z < 8` Inconclusive, `z < 5` NotDetected.

## What passed

| Check | Result |
|---|---|
| Decode / structural validity | 25/25 decoded, 25/25 structurally valid |
| Format | 25/25 PNG, 8-bit RGB, sizes preserved |
| C2PA carrier presence | 25/25 `caBX` JUMBF chunks detected, labelled `C2PA / JUMBF (caBX)`; verification remains `Unsupported` |
| Clean control | 25/25 NotDetected; z range −1.32..+1.83 |
| Wrong-key control | 25/25 NotDetected; z range −2.12..+2.03 |
| Marked detect | 25/25 Detected; z range 35.5..139.4, BER 0, match 1.0000 |
| Embed fidelity | PSNR 53.07..62.26 dB; max channel delta 2 on every image |
| PNG + JPEG encode | 25/25 both succeed |
| JPEG-95 round-trip | 25/25 Detected; z range 35.3..138.3 |
| Active-block gate | 1,261..19,437 blocks marked (all above the 100-block evidence floor) |

## Restoration behaviour

Restoration uses the harness parameters denoise 35, artifact reduction 15, sharpen 15, contrast 5,
saturation 5. On this set it leaves the controlled mark detectable on 20 images, brings 2 to
Inconclusive (z ≈ 7.0) and removes it from 3 flat images (z 3.47..4.01). That is the intended direction
of the feature, not a detector failure: the detector's post-restore status is reported honestly.

The three removals are the images with the least mid-tone texture — a UI screenshot, line art and a
product cut-out. Their active-block counts (1,261 / 3,593 / 4,285) are the lowest in the set, so the
controlled signal occupies a small fraction of the frame and ordinary edge-preserving smoothing is
enough to push it below the NotDetected boundary. Stars and the 3D render land at z ≈ 7 because the
restoration removes some of the synthetic signal but not enough to reach NotDetected; the engine
reports Inconclusive rather than overclaiming.

Restoration fidelity relative to the *marked* image on this set is PSNR 34.0..38.0 dB with SSIM
0.72..0.997. The low end is the star field, where the denoiser treats small stars as noise; the app
defaults all restoration sliders to 0 and shows the result only after an explicit user-run preview, so
this is a user-selected trade-off, not silent processing.

## Notes and limits

- Two prompts did not return the requested pixel size: `s15_comic` came back 1200×896 instead of
  1024×768, and `s25_rainbow` came back 1024×1024 instead of 2560×1080. The engine decoded and analysed
  the images it was actually given; this is an image-generation limitation.
- The mark is the project's own `pe-ss-dct-qim-1.0` research encoder. These results say nothing about
  third-party or proprietary watermarks, and the engine does not claim removal of them.
- All generated PNGs contain a C2PA/JUMBF `caBX` chunk. The engine reports presence only; signature
  verification is explicitly `Unsupported`. Absence of C2PA would not imply absence of AI origin.
- The 25 originals are 47 MB and are kept out of the source archive; the contact sheet, CSV, JSON and
  runner are shipped so the measurements can be reviewed and reproduced.

## Reproduce

```bash
cmake --build app/src/main/cpp/harness/build -j"$(nproc)"
python3 scripts/stress_batch.py test_images/stress \
  --csv-out docs/stress-results.csv \
  --json-out docs/stress-results.json
```
