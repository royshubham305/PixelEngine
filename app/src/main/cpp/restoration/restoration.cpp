#include "restoration/restoration.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <vector>

#include "core/json.h"

namespace pe {
namespace {

int intField(const std::string& json, const char* key, int def) {
    std::string pat = std::string("\"") + key + "\"";
    size_t p = json.find(pat);
    if (p == std::string::npos) return def;
    p = json.find(':', p);
    if (p == std::string::npos) return def;
    return std::atoi(json.c_str() + p + 1);
}

void bilateral(Image& img, int strength, const JobContext& job) {
    if (strength <= 0) return;
    const int radius = 2;
    const float sigmaS = 2.0f;
    const float sigmaR = 6.0f + strength * 0.5f;  // 6..56
    const float invS = 1.0f / (2 * sigmaS * sigmaS);
    const float invR = 1.0f / (2 * sigmaR * sigmaR);
    float kernelS[5][5];
    for (int dy = -radius; dy <= radius; ++dy)
        for (int dx = -radius; dx <= radius; ++dx)
            kernelS[dy + radius][dx + radius] = std::exp(-(dx * dx + dy * dy) * invS);

    Image src = img;
    for (int y = 0; y < img.height; ++y) {
        if ((y & 31) == 0) {
            job.report("restore_denoise", y, img.height);
            if (job.cancelled()) return;
        }
        for (int x = 0; x < img.width; ++x) {
            const uint8_t* center = src.at(x, y);
            float sum[3] = {0, 0, 0}, wsum = 0;
            for (int dy = -radius; dy <= radius; ++dy) {
                int ny = std::clamp(y + dy, 0, img.height - 1);
                for (int dx = -radius; dx <= radius; ++dx) {
                    int nx = std::clamp(x + dx, 0, img.width - 1);
                    const uint8_t* p = src.at(nx, ny);
                    int diff = (p[0] - center[0]) + (p[1] - center[1]) + (p[2] - center[2]);
                    float w = kernelS[dy + radius][dx + radius] * std::exp(-float(diff * diff) / 3.0f * invR);
                    sum[0] += w * p[0];
                    sum[1] += w * p[1];
                    sum[2] += w * p[2];
                    wsum += w;
                }
            }
            uint8_t* o = img.at(x, y);
            if (wsum > 1e-6f) {
                o[0] = clamp8(int(std::lround(sum[0] / wsum)));
                o[1] = clamp8(int(std::lround(sum[1] / wsum)));
                o[2] = clamp8(int(std::lround(sum[2] / wsum)));
            }
        }
    }
}

void smoothBlend(Image& img, int amount, const JobContext& job) {
    if (amount <= 0) return;
    float k = std::clamp(amount / 100.0f, 0.f, 1.f) * 0.75f;
    Image src = img;
    for (int y = 0; y < img.height; ++y) {
        if ((y & 63) == 0) {
            job.report("restore_artifacts", y, img.height);
            if (job.cancelled()) return;
        }
        for (int x = 0; x < img.width; ++x) {
            int acc[3] = {0, 0, 0};
            int wsum = 0;
            for (int dy = -1; dy <= 1; ++dy) {
                int ny = std::clamp(y + dy, 0, img.height - 1);
                for (int dx = -1; dx <= 1; ++dx) {
                    int nx = std::clamp(x + dx, 0, img.width - 1);
                    int w = (dx == 0 ? 2 : 1) * (dy == 0 ? 2 : 1);
                    const uint8_t* p = src.at(nx, ny);
                    acc[0] += w * p[0];
                    acc[1] += w * p[1];
                    acc[2] += w * p[2];
                    wsum += w;
                }
            }
            uint8_t* o = img.at(x, y);
            for (int c = 0; c < 3; ++c) {
                float blurred = float(acc[c]) / float(wsum);
                o[c] = clamp8(int(std::lround(o[c] * (1 - k) + blurred * k)));
            }
        }
    }
}

void sharpenAndColor(Image& img, const RestoreParams& p, const JobContext& job) {
    if (p.sharpen <= 0 && p.contrast == 0 && p.saturation == 0) return;
    const float sharpAmt = std::clamp(p.sharpen / 100.0f, 0.f, 1.f) * 1.4f;
    const float contrastF = std::clamp((100.0f + p.contrast) / 100.0f, 0.f, 2.f);
    const float satF = std::clamp((100.0f + p.saturation) / 100.0f, 0.f, 2.f);
    Image src = img;
    for (int y = 0; y < img.height; ++y) {
        if ((y & 63) == 0) {
            job.report("restore_color", y, img.height);
            if (job.cancelled()) return;
        }
        for (int x = 0; x < img.width; ++x) {
            const uint8_t* c = src.at(x, y);
            int blurred[3] = {0, 0, 0};
            int wsum = 0;
            for (int dy = -1; dy <= 1; ++dy) {
                int ny = std::clamp(y + dy, 0, img.height - 1);
                for (int dx = -1; dx <= 1; ++dx) {
                    int nx = std::clamp(x + dx, 0, img.width - 1);
                    int w = (dx == 0 ? 2 : 1) * (dy == 0 ? 2 : 1);
                    const uint8_t* q = src.at(nx, ny);
                    blurred[0] += w * q[0];
                    blurred[1] += w * q[1];
                    blurred[2] += w * q[2];
                    wsum += w;
                }
            }
            float rgb[3];
            for (int ch = 0; ch < 3; ++ch) {
                float v = float(c[ch]);
                if (sharpAmt > 0) v += sharpAmt * (v - float(blurred[ch]) / float(wsum));
                v = (v - 128.0f) * contrastF + 128.0f;
                rgb[ch] = v;
            }
            float luma = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2];
            uint8_t* o = img.at(x, y);
            for (int ch = 0; ch < 3; ++ch) {
                float v = luma + (rgb[ch] - luma) * satF;
                o[ch] = clamp8(int(std::lround(v)));
            }
        }
    }
}

}  // namespace

RestoreParams restoreParamsFromJson(const std::string& json) {
    RestoreParams p;
    p.denoise = std::clamp(intField(json, "denoise", 0), 0, 100);
    p.sharpen = std::clamp(intField(json, "sharpen", 0), 0, 100);
    p.contrast = std::clamp(intField(json, "contrast", 0), -100, 100);
    p.saturation = std::clamp(intField(json, "saturation", 0), -100, 100);
    p.artifactReduction = std::clamp(intField(json, "artifactReduction", 0), 0, 100);
    return p;
}

Error restoreImage(Image& img, const RestoreParams& p, const JobContext& job, std::string& opsJson) {
    if (!img.valid()) return Error::fail("E_BUFFER", "Invalid RGBA buffer");
    Json ops;
    ops.beginArray();
    if (p.denoise > 0) {
        bilateral(img, p.denoise, job);
        if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
        ops.value("edge-preserving denoise (" + std::to_string(p.denoise) + ")");
    }
    if (p.artifactReduction > 0) {
        smoothBlend(img, p.artifactReduction, job);
        if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
        ops.value("compression artifact smoothing (" + std::to_string(p.artifactReduction) + ")");
    }
    sharpenAndColor(img, p, job);
    if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
    if (p.sharpen > 0) ops.value("unsharp mask (" + std::to_string(p.sharpen) + ")");
    if (p.contrast != 0) ops.value("contrast (" + std::to_string(p.contrast) + ")");
    if (p.saturation != 0) ops.value("saturation (" + std::to_string(p.saturation) + ")");
    ops.endArray();
    opsJson = ops.str();
    job.report("restore_done", 1, 1);
    return Error::none();
}

}  // namespace pe
