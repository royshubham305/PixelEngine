# Watermark research notes

PixelEngine ships an **experimental test encoder and detector** so that watermark behaviour can be
studied honestly on-device. It is not a product for detecting or removing third-party watermarks.

## What is implemented

### Signal

- Domain: 8×8 luminance blocks, orthonormal 8×8 DCT basis.
- Payload: one bit per selected block.
- Carrier: one coefficient `(u,v)` chosen from 15 mid-frequency positions (u,v ∈ 1..5).
- Keying: an FNV-1a seed derived from the user key drives a SplitMix64 generator that decides, for
  every block and independently:
  - whether the block is used (p ≈ 0.90),
  - which carrier position is used,
  - the bit value.
- Activity gate: blocks with luminance standard deviation < 2.0 are skipped by both encoder and detector.
- Embedding: QIM (quantization index modulation). With step `q = 6 + 0.3·strength`, coefficient `c` is
  moved to the nearest lattice point representing the desired bit. The spatial adjustment is
  `Δ · basis_u(x) · basis_v(y)`, added equally to R, G and B so hue is roughly preserved.
- Detection: recompute the same carrier, decode the nearest lattice class, count matches with the
  key's sign pattern and compute a one-sided binomial z-score.

### Calibration

| z-score | Status |
|---|---|
| ≥ 8 | Detected |
| 5 – 8 | Inconclusive |
| < 5 | NotDetected |

The number of evaluated blocks is reported. If fewer than 32 blocks pass the activity gate the result
is `Inconclusive` with confidence 0.

### Why key-conditioned?

A detector that looks at "suspicious frequency peaks" without a key will fire on textures, JPEG
blocking and sharpening. Key conditioning gives a concrete null hypothesis: under the wrong key, each
decoded bit is effectively a coin flip, so matches concentrate around `n/2` and `z ≈ 0`. Our harness
verifies this on the clean fixture and with a deliberately wrong key.

## Reported fields

- `status`, `blocksEvaluated`, `matchRate`, `ber`, `zScore`, `confidence`
- `keyHash` (32-bit truncation; not a security hash)
- `calibration` and `limitations` strings, shown verbatim in the UI

## What it deliberately does not do

- **No SynthID, C2PA, SteganoGAN, Meta, Google or vendor detector.** There is no access to those
  systems, no signature verification, and no emulation of their algorithms.
- **No removal claim.** Restoration filters can perturb our own signal; that is reported as a quality
  experiment, not as removal. The app never says a third-party watermark was removed.
- **No "AI-generated" verdict.** Frequency statistics describe the image, not its origin. Absence of
  metadata is not evidence of human origin.

## Failure modes / expected behaviour

| Transformation | Expected effect on our mark |
|---|---|
| PNG round-trip | Survives (lossless) |
| JPEG q95 | Usually survives; harness detects z = 65.46 |
| Heavy JPEG / small resize | Lattice destroyed, z falls toward 0 |
| Crop by non-multiple of 8 | Block grid shifts; detector sees noise |
| Bilateral denoise + sharpening | Signal degrades; harness z = 0.81 |
| Wrong key / strength mismatch | `NotDetected` |

`strength` must match between embed and detect because it sets the lattice step.

## Evaluation recipe

1. Run `scripts/run_native_tests.sh` for the deterministic host checks.
2. In the app, load an image in **Watermark lab**.
3. Note the baseline detection on the original (should be `NotDetected`).
4. Embed at strength 40, verify `Detected` and inspect PSNR/SSIM.
5. Change the key and re-detect; confirm `NotDetected`.
6. Apply restoration in the workspace, save the copy, and re-import it in the lab to observe whether
   the mark survives. Record the result instead of assuming removal.

Keep records of key, strength, transformations and z-scores so claims remain testable.
