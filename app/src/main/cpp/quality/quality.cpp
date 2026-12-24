#include "quality/quality.h"

#include <cmath>
#include <vector>

#include "core/json.h"

namespace pe {
namespace {

int lumaAt(const Image& img, int x, int y) { return lumaOf(img.at(x, y)); }

}  // namespace

Error compareImages(const Image& a, const Image& b, QualityMetrics& out) {
    if (!a.valid() || !b.valid()) return Error::fail("E_BUFFER", "Invalid comparison buffer");
    if (a.width != b.width || a.height != b.height) {
        return Error::fail("E_DIMENSIONS", "Images must have identical dimensions for comparison");
    }
    const int w = a.width, h = a.height;
    const long long n = 1LL * w * h;
    out.width = w;
    out.height = h;
    out.pixels = n;

    double mseSum = 0;
    int maxDiff = 0;
    for (long long i = 0; i < n; ++i) {
        const uint8_t* pa = &a.rgba[i * 4];
        const uint8_t* pb = &b.rgba[i * 4];
        for (int c = 0; c < 4; ++c) {
            int d = int(pa[c]) - int(pb[c]);
            int ad = d < 0 ? -d : d;
            if (ad > maxDiff) maxDiff = ad;
            mseSum += double(d) * d;
        }
    }
    out.maxAbsDiff = maxDiff;
    out.mse = mseSum / double(n * 4);
    out.identical = (maxDiff == 0);
    if (out.identical || out.mse <= 0.0) {
        out.psnr = 0;
        out.psnrInfinite = true;
        out.ssim = 1.0;
        return Error::none();
    }
    out.psnr = 10.0 * std::log10(255.0 * 255.0 / out.mse);
    out.psnrInfinite = false;

    // Grayscale SSIM over 8x8 windows, stride 4 (box-window approximation).
    const double C1 = (0.01 * 255.0) * (0.01 * 255.0);
    const double C2 = (0.03 * 255.0) * (0.03 * 255.0);
    auto regionSsim = [&](int x0, int y0, int winX, int winY) {
        double ma = 0, mb = 0, va = 0, vb = 0, cov = 0;
        for (int dy = 0; dy < winY; ++dy)
            for (int dx = 0; dx < winX; ++dx) {
                ma += lumaAt(a, x0 + dx, y0 + dy);
                mb += lumaAt(b, x0 + dx, y0 + dy);
            }
        const double N = double(winX) * winY;
        ma /= N;
        mb /= N;
        for (int dy = 0; dy < winY; ++dy)
            for (int dx = 0; dx < winX; ++dx) {
                double pa = lumaAt(a, x0 + dx, y0 + dy) - ma;
                double pb = lumaAt(b, x0 + dx, y0 + dy) - mb;
                va += pa * pa;
                vb += pb * pb;
                cov += pa * pb;
            }
        va /= N;
        vb /= N;
        cov /= N;
        return ((2 * ma * mb + C1) * (2 * cov + C2)) /
               ((ma * ma + mb * mb + C1) * (va + vb + C2));
    };
    double ssimSum = 0;
    long long windows = 0;
    const int win = 8, stride = 4;
    for (int y = 0; y + win <= h; y += stride) {
        for (int x = 0; x + win <= w; x += stride) {
            ssimSum += regionSsim(x, y, win, win);
            ++windows;
        }
    }
    if (windows > 0) {
        out.ssim = ssimSum / double(windows);
    } else {
        // Images smaller than one 8x8 window: use the whole image as one window
        // instead of silently reporting a perfect score.
        out.ssim = regionSsim(0, 0, w, h);
    }
    return Error::none();
}

std::string qualityJson(const QualityMetrics& q) {
    Json j;
    j.beginObject();
    j.field("width", q.width);
    j.field("height", q.height);
    j.field("pixels", q.pixels);
    j.field("mse", q.mse);
    j.field("psnr", q.psnr);
    j.field("psnrInfinite", q.psnrInfinite);
    j.field("ssim", q.ssim);
    j.field("maxAbsDiff", q.maxAbsDiff);
    j.field("identical", q.identical);
    j.field("note", "Similarity metrics only. They do not measure or imply watermark removal.");
    j.endObject();
    return j.str();
}

}  // namespace pe
