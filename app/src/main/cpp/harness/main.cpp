// Standalone, Android-independent test harness for the PixelEngine core.
// Usage: pe_harness <input.png|jpg> [output-dir]
// Runs inspection, pixel/frequency analysis, the controlled watermark
// encoder/detector, restoration and quality verification, and can write
// output artifacts for inspection.
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>

#include "core/version.h"
#include "decoder/decoder.h"
#include "encoder/encoder.h"
#include "frequency_analysis/frequency_analysis.h"
#include "metadata/inspector.h"
#include "pixel_analysis/pixel_analysis.h"
#include "quality/quality.h"
#include "restoration/restoration.h"
#include "watermark_research/watermark.h"

using namespace pe;

static std::vector<uint8_t> readFile(const std::string& path) {
    std::ifstream f(path, std::ios::binary);
    return std::vector<uint8_t>((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}

static bool writeFile(const std::string& path, const std::vector<uint8_t>& data) {
    std::ofstream f(path, std::ios::binary);
    if (!f) return false;
    f.write(reinterpret_cast<const char*>(data.data()), static_cast<std::streamsize>(data.size()));
    return true;
}

static double msSince(std::chrono::steady_clock::time_point t0) {
    return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
}

int main(int argc, char** argv) {
    if (argc < 2) {
        std::fprintf(stderr, "usage: pe_harness <image> [output-dir]\n");
        return 2;
    }
    const std::string path = argv[1];
    const std::string outDir = argc > 2 ? argv[2] : "";
    auto bytes = readFile(path);
    if (bytes.empty()) {
        std::fprintf(stderr, "cannot read %s\n", path.c_str());
        return 1;
    }

    std::string inspect = inspectBinary(bytes.data(), bytes.size(), path, false);
    std::printf("ENGINE_VERSION %s\n", kEngineVersion);
    std::printf("INSPECT %s\n", inspect.c_str());

    Image img;
    auto t0 = std::chrono::steady_clock::now();
    Error e = decodeImage(bytes.data(), bytes.size(), img);
    std::printf("DECODE ok=%d format=%s %dx%d ms=%.1f\n", e.ok() ? 1 : 0,
                formatName(parseHeader(bytes.data(), bytes.size()).format), img.width, img.height,
                msSince(t0));
    if (!e.ok()) {
        std::fprintf(stderr, "decode failed: %s %s\n", e.code.c_str(), e.message.c_str());
        return 1;
    }

    auto state = std::make_shared<JobState>();
    JobContext job("harness", state, [](const std::string&, long long, long long) {});

    PixelAnalysis pa;
    t0 = std::chrono::steady_clock::now();
    e = analyzePixels(img, job, pa);
    std::printf("PIXEL ok=%d ms=%.1f noise=%.3f edges=%.4f sharpness=%.2f blockiness=%.3f\n",
                e.ok() ? 1 : 0, msSince(t0), pa.noiseSigma, pa.edgeDensity, pa.sharpness, pa.blockiness);

    FrequencyAnalysis fa;
    t0 = std::chrono::steady_clock::now();
    e = computeFrequency(img, job, fa);
    std::printf("FREQ ok=%d ms=%.1f fft=%d dctHigh=%.4f dwt1=%.4f\n", e.ok() ? 1 : 0, msSince(t0),
                fa.fftN, fa.dctHighFreqRatio, fa.waveletL1);

    const std::string key = "pe-harness-key";
    const int strength = 40;
    WatermarkResult cleanDetect;
    detectWatermark(img, key, strength, job, cleanDetect);
    std::printf("DETECT_CLEAN status=%s z=%.3f match=%.4f blocks=%lld\n", cleanDetect.status.c_str(),
                cleanDetect.zScore, cleanDetect.matchRate, cleanDetect.blocksEvaluated);

    Image marked = img;
    WatermarkResult embed, markedDetect;
    t0 = std::chrono::steady_clock::now();
    embedWatermark(marked, key, strength, job, embed);
    detectWatermark(marked, key, strength, job, markedDetect);
    std::printf("EMBED ms=%.1f blocks=%lld marked=%lld\n", msSince(t0), embed.blocksEvaluated,
                embed.blocksMarked);
    std::printf("DETECT_MARKED status=%s z=%.3f match=%.4f ber=%.4f conf=%.3f\n",
                markedDetect.status.c_str(), markedDetect.zScore, markedDetect.matchRate,
                markedDetect.ber, markedDetect.confidence);

    WatermarkResult wrongKey;
    detectWatermark(marked, "wrong-key", strength, job, wrongKey);
    std::printf("DETECT_WRONG_KEY status=%s z=%.3f\n", wrongKey.status.c_str(), wrongKey.zScore);

    QualityMetrics qEmbed;
    compareImages(img, marked, qEmbed);
    std::printf("QUALITY_EMBED mse=%.3f psnr=%.3f ssim=%.5f maxdiff=%d\n", qEmbed.mse, qEmbed.psnr,
                qEmbed.ssim, qEmbed.maxAbsDiff);

    Image restored = marked;
    RestoreParams rp;
    rp.denoise = 35;
    rp.sharpen = 15;
    rp.contrast = 5;
    rp.saturation = 5;
    rp.artifactReduction = 15;
    std::string ops;
    t0 = std::chrono::steady_clock::now();
    restoreImage(restored, rp, job, ops);
    std::printf("RESTORE ms=%.1f ops=%s\n", msSince(t0), ops.c_str());
    QualityMetrics qRestore;
    compareImages(marked, restored, qRestore);
    std::printf("QUALITY_RESTORE mse=%.3f psnr=%.3f ssim=%.5f\n", qRestore.mse, qRestore.psnr,
                qRestore.ssim);
    WatermarkResult afterRestore;
    detectWatermark(restored, key, strength, job, afterRestore);
    std::printf("DETECT_AFTER_RESTORE status=%s z=%.3f\n", afterRestore.status.c_str(),
                afterRestore.zScore);

    QualityMetrics qIdentical;
    compareImages(img, img, qIdentical);
    std::printf("QUALITY_IDENTICAL identical=%d psnrInfinite=%d ssim=%.3f\n",
                qIdentical.identical ? 1 : 0, qIdentical.psnrInfinite ? 1 : 0, qIdentical.ssim);

    std::vector<uint8_t> png, jpg;
    e = encodeImage(marked, "PNG", 95, 0, 0, 0, png);
    std::printf("ENCODE_PNG ok=%d bytes=%zu\n", e.ok() ? 1 : 0, png.size());
    e = encodeImage(marked, "JPEG", 95, 16, 18, 22, jpg);
    std::printf("ENCODE_JPEG ok=%d bytes=%zu\n", e.ok() ? 1 : 0, jpg.size());

    if (!outDir.empty()) {
        writeFile(outDir + "/harness_marked.png", png);
        writeFile(outDir + "/harness_marked.jpg", jpg);
        std::vector<uint8_t> restoredPng;
        encodeImage(restored, "PNG", 95, 0, 0, 0, restoredPng);
        writeFile(outDir + "/harness_restored.png", restoredPng);
        std::printf("WROTE %s/harness_marked.png\n", outDir.c_str());
    }

    // Also verify JPEG round-trip detection robustness.
    Image jpegRound;
    Error je = decodeImage(jpg.data(), jpg.size(), jpegRound);
    if (je.ok()) {
        WatermarkResult jpegDetect;
        detectWatermark(jpegRound, key, strength, job, jpegDetect);
        std::printf("DETECT_AFTER_JPEG95 status=%s z=%.3f\n", jpegDetect.status.c_str(),
                    jpegDetect.zScore);
    }
    return 0;
}
