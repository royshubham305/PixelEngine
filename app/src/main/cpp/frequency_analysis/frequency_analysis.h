#pragma once
#include <cstdint>
#include <string>
#include <vector>

#include "core/image.h"
#include "core/job.h"

namespace pe {

struct FrequencyAnalysis {
    int fftN = 0;
    int previewWidth = 0;
    int previewHeight = 0;
    std::string previewBase64;   // 8-bit log-magnitude, center-shifted
    std::vector<float> radial;   // normalized radial power, 64 bins
    double dctHighFreqRatio = 0;
    double dctMidFreqRatio = 0;
    double dctDcVariance = 0;
    double waveletL1 = 0, waveletL2 = 0, waveletL3 = 0;
    int blocksAnalyzed = 0;
};

// Bounded, explicitly sampled analysis: frequency content is computed from a
// downsampled luminance plane (<= 256x256), never from an unbounded global FFT.
Error computeFrequency(const Image& img, const JobContext& job, FrequencyAnalysis& out);

std::string frequencyAnalysisJson(const FrequencyAnalysis& f);

}  // namespace pe
