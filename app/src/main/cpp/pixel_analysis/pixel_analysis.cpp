#include "pixel_analysis/pixel_analysis.h"

#include <cmath>
#include <vector>

#include "core/json.h"

namespace pe {
namespace {

void finalizeHist(const std::array<uint64_t, 256>& hist, ChannelStats& s, long long n) {
    if (n <= 0) return;
    double sum = 0, minV = 255, maxV = 0;
    for (int i = 0; i < 256; ++i) {
        sum += double(i) * double(hist[i]);
        if (hist[i] > 0) {
            if (i < minV) minV = i;
            if (i > maxV) maxV = i;
        }
    }
    double mean = sum / double(n);
    double var = 0, entropy = 0;
    for (int i = 0; i < 256; ++i) {
        double p = double(hist[i]) / double(n);
        var += p * (i - mean) * (i - mean);
        if (p > 0) entropy -= p * std::log2(p);
    }
    s.mean = mean;
    s.stdDev = std::sqrt(var);
    s.min = int(minV);
    s.max = int(maxV);
    s.entropy = entropy;
}

}  // namespace

Error analyzePixels(const Image& img, const JobContext& job, PixelAnalysis& out) {
    if (!img.valid()) return Error::fail("E_BUFFER", "Invalid RGBA buffer");
    const int w = img.width, h = img.height;
    const long long n = 1LL * w * h;
    std::vector<uint8_t> luma(static_cast<size_t>(n));

    long long alphaCount = 0;
    for (int y = 0; y < h; ++y) {
        if ((y & 127) == 0) {
            if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
            job.report("pixel_analysis", y, h);
        }
        const uint8_t* row = img.at(0, y);
        for (int x = 0; x < w; ++x) {
            const uint8_t* p = row + x * 4;
            out.histR[p[0]]++;
            out.histG[p[1]]++;
            out.histB[p[2]]++;
            uint8_t l = static_cast<uint8_t>(lumaOf(p));
            out.histL[l]++;
            luma[static_cast<size_t>(y) * w + x] = l;
            if (p[3] > 0) alphaCount++;
        }
    }
    out.pixels = n;
    out.alphaCoverage = n > 0 ? double(alphaCount) / double(n) : 0;
    finalizeHist(out.histR, out.r, n);
    finalizeHist(out.histG, out.g, n);
    finalizeHist(out.histB, out.b, n);
    finalizeHist(out.histL, out.luma, n);

    // Immerkaer noise estimate on luminance.
    double noiseSum = 0;
    long long noiseCount = 0;
    for (int y = 1; y + 1 < h; y += 1) {
        if ((y & 127) == 0 && job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
        for (int x = 1; x + 1 < w; ++x) {
            int c = luma[static_cast<size_t>(y) * w + x];
            int t = luma[static_cast<size_t>(y - 1) * w + x];
            int b = luma[static_cast<size_t>(y + 1) * w + x];
            int l = luma[static_cast<size_t>(y) * w + x - 1];
            int r = luma[static_cast<size_t>(y) * w + x + 1];
            int tl = luma[static_cast<size_t>(y - 1) * w + x - 1];
            int tr = luma[static_cast<size_t>(y - 1) * w + x + 1];
            int bl = luma[static_cast<size_t>(y + 1) * w + x - 1];
            int br = luma[static_cast<size_t>(y + 1) * w + x + 1];
            int conv = 4 * c - 2 * (t + b + l + r) + (tl + tr + bl + br);
            noiseSum += std::abs(conv);
            ++noiseCount;
        }
    }
    if (noiseCount > 0) {
        out.noiseSigma = std::sqrt(M_PI / 2.0) / 6.0 * (noiseSum / double(noiseCount));
    }

    // Sobel edge density, Laplacian sharpness and 8x8 blockiness.
    long long edgeCount = 0;
    double lapSum = 0, lapSqSum = 0;
    long long lapCount = 0;
    double boundarySum = 0, interiorSum = 0;
    long long boundaryCount = 0, interiorCount = 0;
    const int edgeStride = (n > 12000000LL) ? 2 : 1;
    for (int y = 1; y + 1 < h; y += edgeStride) {
        if ((y & 127) == 0 && job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
        for (int x = 1; x + 1 < w; x += edgeStride) {
            int c = luma[static_cast<size_t>(y) * w + x];
            int t = luma[static_cast<size_t>(y - 1) * w + x];
            int b = luma[static_cast<size_t>(y + 1) * w + x];
            int l = luma[static_cast<size_t>(y) * w + x - 1];
            int r = luma[static_cast<size_t>(y) * w + x + 1];
            int tl = luma[static_cast<size_t>(y - 1) * w + x - 1];
            int tr = luma[static_cast<size_t>(y - 1) * w + x + 1];
            int bl = luma[static_cast<size_t>(y + 1) * w + x - 1];
            int br = luma[static_cast<size_t>(y + 1) * w + x + 1];
            int gx = (tr + 2 * r + br) - (tl + 2 * l + bl);
            int gy = (bl + 2 * b + br) - (tl + 2 * t + tr);
            if (std::abs(gx) + std::abs(gy) > 96) ++edgeCount;
            int lap = 4 * c - (t + b + l + r);
            lapSum += lap;
            lapSqSum += double(lap) * lap;
            ++lapCount;

            int dh = std::abs(r - c);
            int dv = std::abs(b - c);
            // The gradient between x and x+1 crosses a block edge when x+1 is a
            // multiple of 8 (same for y). Bucketing on x itself measured the
            // wrong side of the boundary.
            if (((x + 1) % 8) == 0) {
                boundarySum += dh;
                ++boundaryCount;
            } else {
                interiorSum += dh;
                ++interiorCount;
            }
            if (((y + 1) % 8) == 0) {
                boundarySum += dv;
                ++boundaryCount;
            } else {
                interiorSum += dv;
                ++interiorCount;
            }
        }
    }
    if (lapCount > 0) {
        double lapMean = lapSum / double(lapCount);
        out.sharpness = lapSqSum / double(lapCount) - lapMean * lapMean;
        out.edgeDensity = double(edgeCount) / double(lapCount);
    }
    if (boundaryCount > 0 && interiorCount > 0) {
        double bAvg = boundarySum / double(boundaryCount);
        double iAvg = interiorSum / double(interiorCount);
        // Normalized excess in [-1, 1]: 0 means boundary gradients match the
        // interior, 1 means discontinuities exist only on 8x8 block edges.
        // The previous b/i ratio divided by zero for perfectly blocked images
        // (interior gradient 0) and reported "no blocking" instead.
        double denom = bAvg + iAvg;
        out.blockiness = denom > 1e-9 ? (bAvg - iAvg) / denom : 0.0;
    }
    job.report("pixel_analysis", h, h);
    return Error::none();
}

std::string pixelAnalysisJson(const PixelAnalysis& a) {
    Json j;
    j.beginObject();
    j.key("histograms");
    j.beginObject();
    auto emitHist = [&](const char* name, const std::array<uint64_t, 256>& h) {
        j.key(name);
        j.beginArray();
        for (auto v : h) j.value(static_cast<long long>(v));
        j.endArray();
    };
    emitHist("r", a.histR);
    emitHist("g", a.histG);
    emitHist("b", a.histB);
    emitHist("luma", a.histL);
    j.endObject();

    auto emitStats = [&](const char* name, const ChannelStats& s) {
        j.key(name);
        j.beginObject();
        j.field("mean", s.mean);
        j.field("stdDev", s.stdDev);
        j.field("min", s.min);
        j.field("max", s.max);
        j.field("entropy", s.entropy);
        j.endObject();
    };
    j.key("channelStats");
    j.beginObject();
    emitStats("r", a.r);
    emitStats("g", a.g);
    emitStats("b", a.b);
    emitStats("luma", a.luma);
    j.endObject();

    j.field("alphaCoverage", a.alphaCoverage);
    j.field("noiseSigma", a.noiseSigma);
    j.field("edgeDensity", a.edgeDensity);
    j.field("sharpness", a.sharpness);
    j.field("blockiness", a.blockiness);
    j.field("pixels", a.pixels);
    j.endObject();
    return j.str();
}

}  // namespace pe
