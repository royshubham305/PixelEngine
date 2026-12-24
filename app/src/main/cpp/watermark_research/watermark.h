#pragma once
#include <string>

#include "core/image.h"
#include "core/job.h"

namespace pe {

constexpr const char* kDetectorVersion = "pe-ss-dct-qim-1.0";

struct WatermarkResult {
    bool embedded = false;
    long long blocksEvaluated = 0;
    long long blocksMarked = 0;
    long long blocksSkipped = 0;  // skipped for low activity, clipping or luma range
    double matchRate = 0;
    double zScore = 0;
    double ber = 0;
    double confidence = 0;
    std::string status;  // Detected / NotDetected / Inconclusive
    std::string keyHash;
    int strength = 0;
};

// Test-only spread-spectrum style encoder for our OWN signals (QIM on a
// key-selected mid-frequency DCT coefficient per 8x8 luminance block).
// This is research code. It does not detect, remove or emulate SynthID or any
// other proprietary watermark system.
Error embedWatermark(Image& img, const std::string& key, int strength, const JobContext& job,
                     WatermarkResult& out);

Error detectWatermark(const Image& img, const std::string& key, int strength, const JobContext& job,
                      WatermarkResult& out);

std::string watermarkDetectJson(const WatermarkResult& r);
std::string watermarkEmbedJson(const WatermarkResult& r, const WatermarkResult& after);

}  // namespace pe
