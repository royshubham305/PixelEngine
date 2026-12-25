#pragma once
#include <string>

#include "core/image.h"
#include "core/job.h"

namespace pe {

struct RestoreParams {
    int denoise = 0;            // 0..100 edge-preserving strength
    int sharpen = 0;            // 0..100 unsharp mask
    int contrast = 0;           // -100..100
    int saturation = 0;         // -100..100
    int artifactReduction = 0;  // 0..100 deblocking along the 8x8 JPEG grid
};

RestoreParams restoreParamsFromJson(const std::string& json);

// Applies optional, user-selected ordinary restoration. Never marketed as
// watermark removal. Dimensions and alpha are preserved.
Error restoreImage(Image& img, const RestoreParams& p, const JobContext& job, std::string& opsJson);

}  // namespace pe
