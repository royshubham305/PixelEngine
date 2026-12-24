#pragma once
#include <string>

#include "core/image.h"

namespace pe {

struct QualityMetrics {
    double mse = 0;
    double psnr = 0;
    double ssim = 0;
    int maxAbsDiff = 0;
    bool identical = false;
    bool psnrInfinite = false;
    long long pixels = 0;
    int width = 0;
    int height = 0;
};

Error compareImages(const Image& a, const Image& b, QualityMetrics& out);
std::string qualityJson(const QualityMetrics& q);

}  // namespace pe
