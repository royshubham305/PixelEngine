# Audit, v0.2.0

Every item below was a defect in v0.1.0 and is fixed. "Test" names the check that guards it:
**R** = `regression_tests.cpp`, **A** = `AppFlowTest`, **S** = `ScreensTest`, **M** = `ModelTest`.

## App-breaking

| Defect | Test |
|---|---|
| **No image could be opened.** `loadImage` treated the null that `decodeStream` always returns with `inJustDecodeBounds` as a failure, so analysis, lab and batch all stopped at "Unable to read image header" | A |
| Images above roughly 25 MP would crash the UI: Android refuses to draw bitmaps over about 100 MB. Screens now use a 2048 px preview; the engine still gets every pixel | A, M |
| Out-of-memory was not caught (it is an `Error`, not an `Exception`), and a native allocation failure escaped through JNI | – |
| Non-ASCII chunk names in a damaged file could abort the process in JNI string creation | R |

## Wrong results

| Defect | Test |
|---|---|
| Each analysis overwrote the previous history entry, so a session kept only one | A |
| "Keep source format" exported WebP as PNG (`"WebP"` compared with `"WEBP"`) | A, M |
| Translucent pixels were darkened on export: premultiplied bitmap data was treated as straight alpha | A, R |
| Every JPEG was reported as having EXIF, from size tags the library synthesizes | A |
| HEIC/AVIF photos, and JPEGs with data after the image (motion photos), were shown as structural errors | R |
| C2PA was reported if the bytes `c2pa` occurred by chance in pixel data; any Photoshop block counted as IPTC | R |
| Truncated WebP was reported as valid | R |
| Embed report nested its detection as a string, so the app always lost it | A, R |
| Wavelet "detail share" included mean brightness and read about 0 for every photo | R |
| Denoise blurred edges between colors with equal channel sums (e.g. red to green) | R |
| "Compression artifacts" was a blur over the whole image. It is now a deblocking filter that finds the 8×8 grid even after a crop, and it raises PSNR on quality-15 JPEGs | R |

## App behaviour

| Defect | Test |
|---|---|
| Light theme used dark-theme colors: near-white text on a light background | S |
| Cancelling and restarting let the old job overwrite the new one; analysis and batch shared one job id | A |
| Reopening the restoration workspace discarded the adjusted copy | A |
| Swiping over an image or the compare slider blocked page scrolling; zoomed images could be dragged out of view | S |
| "View all" on Home did nothing; batch results could not be opened and were not in history | S, A |
| Lab marks could not be saved, although `research/README.md` relies on it | S (button only) |
| The progress screen listed two stages that never ran | – |
| JPEG quality default was ignored with "Keep source format"; the memory slider promised sizes the engine rejects | – |
| Failed gallery exports left hidden half-written items; share copies were never cleaned up | – |
| The native library was not aligned for 16 KB page devices (Android 15+) | – |

## Not verified

The app tests run the real Kotlin code and C++ engine on a desktop JVM (Robolectric), not on a phone.
Check these on a device: the system photo picker, saving to the gallery, sharing, pinch-zoom, and
memory use with 48–64 MP photos.

`docs/stress-test.md` and `docs/benchmark.md` record engine `0.1.0-native.3`. The stress images are not
in the repository, so that batch was not repeated; its restoration columns no longer apply.
