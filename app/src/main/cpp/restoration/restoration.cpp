#include "restoration/restoration.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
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
    // Range weights by squared RGB distance. Summing signed channel differences
    // instead would let opposite changes cancel and blur equal-sum color edges.
    std::vector<float> rangeW(3 * 255 * 255 + 1);
    for (size_t i = 0; i < rangeW.size(); ++i) rangeW[i] = std::exp(-0.5f * float(i) * invR);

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
                    int dr = p[0] - center[0], dg = p[1] - center[1], db = p[2] - center[2];
                    float w = kernelS[dy + radius][dx + radius] * rangeW[dr * dr + dg * dg + db * db];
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

// Finds which column (or row) phase carries the 8x8 block edges. It is 0 for an
// untouched JPEG, but cropping or rotating a decoded image shifts the grid.
int gridPhase(const Image& img, bool columns) {
    const int len = columns ? img.width : img.height;
    const int other = columns ? img.height : img.width;
    double sum[8] = {0};
    long long count[8] = {0};
    const int stride = std::max(1, other / 512);
    for (int o = 0; o < other; o += stride) {
        int prev = lumaOf(columns ? img.at(0, o) : img.at(o, 0));
        for (int i = 1; i < len; ++i) {
            int cur = lumaOf(columns ? img.at(i, o) : img.at(o, i));
            // Cap each step so real edges do not outvote block edges.
            sum[i & 7] += std::min(std::abs(cur - prev), 24);
            ++count[i & 7];
            prev = cur;
        }
    }
    int best = 0;
    double bestAvg = -1;
    for (int k = 0; k < 8; ++k) {
        double avg = count[k] ? sum[k] / double(count[k]) : 0;
        if (avg > bestAvg) { bestAvg = avg; best = k; }
    }
    const double zero = count[0] ? sum[0] / double(count[0]) : 0;
    return bestAvg > zero * 1.05 ? best : 0;
}

// Ramps a small step across a block edge over three pixels on each side.
// Large steps (real edges) and textured sides are left alone.
inline void deblockEdge(uint8_t* q0, ptrdiff_t step, int stepLimit, int flatLimit) {
    for (int c = 0; c < 3; ++c) {
        uint8_t* q = q0 + c;
        const int p0 = q[-step], p1 = q[-2 * step], p2 = q[-3 * step];
        const int a0 = q[0], a1 = q[step], a2 = q[2 * step];
        const int d = a0 - p0;
        if (d == 0 || std::abs(d) > stepLimit) continue;
        if (std::abs(p1 - p0) > flatLimit || std::abs(p2 - p1) > flatLimit ||
            std::abs(a1 - a0) > flatLimit || std::abs(a2 - a1) > flatLimit) continue;
        q[-3 * step] = clamp8(int(std::lround(p2 + d * 0.125f)));
        q[-2 * step] = clamp8(int(std::lround(p1 + d * 0.25f)));
        q[-step] = clamp8(int(std::lround(p0 + d * 0.375f)));
        q[0] = clamp8(int(std::lround(a0 - d * 0.375f)));
        q[step] = clamp8(int(std::lround(a1 - d * 0.25f)));
        q[2 * step] = clamp8(int(std::lround(a2 - d * 0.125f)));
    }
}

void deblock(Image& img, int amount, const JobContext& job) {
    if (amount <= 0 || img.width < 16 || img.height < 16) return;
    const int stepLimit = 4 + amount * 28 / 100;  // 4..32 code values
    const int flatLimit = 1 + stepLimit / 4;
    const int phaseX = gridPhase(img, true);
    const int phaseY = gridPhase(img, false);
    for (int y = 0; y < img.height; ++y) {
        if ((y & 63) == 0) {
            job.report("restore_artifacts", y, 2LL * img.height);
            if (job.cancelled()) return;
        }
        for (int x = phaseX < 3 ? phaseX + 8 : phaseX; x + 2 < img.width; x += 8)
            deblockEdge(img.at(x, y), 4, stepLimit, flatLimit);
    }
    const ptrdiff_t row = ptrdiff_t(img.width) * 4;
    for (int y = phaseY < 3 ? phaseY + 8 : phaseY; y + 2 < img.height; y += 8) {
        if (job.cancelled()) return;
        job.report("restore_artifacts", img.height + y, 2LL * img.height);
        for (int x = 0; x < img.width; ++x) deblockEdge(img.at(x, y), row, stepLimit, flatLimit);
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
        deblock(img, p.artifactReduction, job);
        if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
        ops.value("8x8 block-edge smoothing (" + std::to_string(p.artifactReduction) + ")");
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
