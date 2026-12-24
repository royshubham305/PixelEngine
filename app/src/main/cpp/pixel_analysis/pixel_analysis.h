#pragma once
#include <array>
#include <cstdint>
#include <string>

#include "core/image.h"
#include "core/job.h"

namespace pe {

struct ChannelStats {
    double mean = 0;
    double stdDev = 0;
    int min = 0;
    int max = 0;
    double entropy = 0;  // bits over the 256-bin histogram
};

struct PixelAnalysis {
    std::array<uint64_t, 256> histR{};
    std::array<uint64_t, 256> histG{};
    std::array<uint64_t, 256> histB{};
    std::array<uint64_t, 256> histL{};
    ChannelStats r, g, b, luma;
    double alphaCoverage = 1.0;  // fraction of pixels with alpha > 0
    double noiseSigma = 0;
    double edgeDensity = 0;   // fraction of strong Sobel edges
    double sharpness = 0;     // variance of Laplacian (luma)
    double blockiness = 0;    // 8x8 boundary gradient excess
    long long pixels = 0;
};

Error analyzePixels(const Image& img, const JobContext& job, PixelAnalysis& out);

std::string pixelAnalysisJson(const PixelAnalysis& a);

}  // namespace pe
