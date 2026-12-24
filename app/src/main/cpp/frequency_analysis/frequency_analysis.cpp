#include "frequency_analysis/frequency_analysis.h"

#include <algorithm>
#include <cmath>
#include <complex>

#include "core/base64.h"
#include "core/json.h"

namespace pe {
namespace {

using cd = std::complex<double>;

void fft(std::vector<cd>& a) {
    const size_t n = a.size();
    for (size_t i = 1, j = 0; i < n; ++i) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) std::swap(a[i], a[j]);
    }
    for (size_t len = 2; len <= n; len <<= 1) {
        double ang = -2.0 * M_PI / double(len);
        cd wlen(std::cos(ang), std::sin(ang));
        for (size_t i = 0; i < n; i += len) {
            cd w(1.0);
            for (size_t j = 0; j < len / 2; ++j) {
                cd u = a[i + j];
                cd v = a[i + j + len / 2] * w;
                a[i + j] = u + v;
                a[i + j + len / 2] = u - v;
                w *= wlen;
            }
        }
    }
}

int chooseN(int w, int h) {
    int m = std::min(w, h);
    if (m < 8) return 0;
    int n = 8;
    while (n * 2 <= m && n < 256) n *= 2;
    return n;
}

std::vector<float> downsampleLuma(const Image& img, int n) {
    std::vector<float> out(static_cast<size_t>(n) * n, 0.f);
    for (int oy = 0; oy < n; ++oy) {
        int y0 = int((long long)oy * img.height / n);
        int y1 = std::max(y0 + 1, int((long long)(oy + 1) * img.height / n));
        for (int ox = 0; ox < n; ++ox) {
            int x0 = int((long long)ox * img.width / n);
            int x1 = std::max(x0 + 1, int((long long)(ox + 1) * img.width / n));
            double sum = 0;
            long long cnt = 0;
            for (int y = y0; y < y1 && y < img.height; ++y) {
                for (int x = x0; x < x1 && x < img.width; ++x) {
                    sum += lumaOf(img.at(x, y));
                    ++cnt;
                }
            }
            out[static_cast<size_t>(oy) * n + ox] = cnt ? float(sum / cnt) : 0.f;
        }
    }
    return out;
}

void computeDct(const std::vector<float>& luma, int n, FrequencyAnalysis& out) {
    double cosT[8][8];
    for (int u = 0; u < 8; ++u)
        for (int x = 0; x < 8; ++x)
            cosT[u][x] = std::cos((2 * x + 1) * u * M_PI / 16.0) * (u == 0 ? std::sqrt(1.0 / 8) : std::sqrt(2.0 / 8));

    double lowEnergy = 0, midEnergy = 0, highEnergy = 0, dcSum = 0, dcSqSum = 0;
    int blocks = 0;
    double tmp[8][8];
    double coef[8][8];
    for (int by = 0; by + 8 <= n; by += 8) {
        for (int bx = 0; bx + 8 <= n; bx += 8) {
            for (int y = 0; y < 8; ++y)
                for (int x = 0; x < 8; ++x)
                    tmp[y][x] = luma[static_cast<size_t>(by + y) * n + bx + x];
            for (int v = 0; v < 8; ++v) {
                for (int u = 0; u < 8; ++u) {
                    double s = 0;
                    for (int y = 0; y < 8; ++y)
                        for (int x = 0; x < 8; ++x) s += tmp[y][x] * cosT[u][x] * cosT[v][y];
                    coef[v][u] = s;
                }
            }
            double dc = coef[0][0];
            dcSum += dc;
            dcSqSum += dc * dc;
            for (int v = 0; v < 8; ++v) {
                for (int u = 0; u < 8; ++u) {
                    if (u == 0 && v == 0) continue;
                    double e = coef[v][u] * coef[v][u];
                    int band = u + v;
                    if (band <= 2) lowEnergy += e;
                    else if (band <= 7) midEnergy += e;
                    else highEnergy += e;
                }
            }
            ++blocks;
        }
    }
    double total = lowEnergy + midEnergy + highEnergy;
    if (blocks > 0) {
        double dcMean = dcSum / blocks;
        out.dctDcVariance = dcSqSum / blocks - dcMean * dcMean;
    }
    if (total > 1e-9) {
        out.dctMidFreqRatio = midEnergy / total;
        out.dctHighFreqRatio = highEnergy / total;
    }
    out.blocksAnalyzed = blocks;
}

double waveletDetailRatio(std::vector<float> ll, int n) {
    double detailE = 0, approxE = 0;
    int hn = n / 2;
    std::vector<float> next(static_cast<size_t>(hn) * hn);
    for (int y = 0; y < hn; ++y) {
        for (int x = 0; x < hn; ++x) {
            float a = ll[static_cast<size_t>(2 * y) * n + 2 * x];
            float b = ll[static_cast<size_t>(2 * y) * n + 2 * x + 1];
            float c = ll[static_cast<size_t>(2 * y + 1) * n + 2 * x];
            float d = ll[static_cast<size_t>(2 * y + 1) * n + 2 * x + 1];
            next[static_cast<size_t>(y) * hn + x] = (a + b + c + d) * 0.25f;
            float h = (a - b + c - d) * 0.5f;
            float v = (a + b - c - d) * 0.5f;
            float diag = (a - b - c + d) * 0.5f;
            detailE += double(h) * h + double(v) * v + double(diag) * diag;
            approxE += double(a) * a + double(b) * b + double(c) * c + double(d) * d;
        }
    }
    (void)next;
    double total = detailE + approxE;
    return total > 1e-9 ? detailE / total : 0.0;
}

void computeWavelet(const std::vector<float>& luma, int n, FrequencyAnalysis& out) {
    if (n < 32) return;
    std::vector<float> cur = luma;
    int size = n;
    double ratios[3] = {0, 0, 0};
    for (int level = 0; level < 3 && size >= 16; ++level) {
        ratios[level] = waveletDetailRatio(cur, size);
        int hn = size / 2;
        std::vector<float> next(static_cast<size_t>(hn) * hn);
        for (int y = 0; y < hn; ++y)
            for (int x = 0; x < hn; ++x) {
                float a = cur[static_cast<size_t>(2 * y) * size + 2 * x];
                float b = cur[static_cast<size_t>(2 * y) * size + 2 * x + 1];
                float c = cur[static_cast<size_t>(2 * y + 1) * size + 2 * x];
                float d = cur[static_cast<size_t>(2 * y + 1) * size + 2 * x + 1];
                next[static_cast<size_t>(y) * hn + x] = (a + b + c + d) * 0.25f;
            }
        cur.swap(next);
        size = hn;
    }
    out.waveletL1 = ratios[0];
    out.waveletL2 = ratios[1];
    out.waveletL3 = ratios[2];
}

}  // namespace

Error computeFrequency(const Image& img, const JobContext& job, FrequencyAnalysis& out) {
    if (!img.valid()) return Error::fail("E_BUFFER", "Invalid RGBA buffer");
    const int n = chooseN(img.width, img.height);
    if (n < 8) return Error::fail("E_TOO_SMALL", "Image too small for frequency analysis");
    out.fftN = n;

    std::vector<float> luma = downsampleLuma(img, n);
    job.report("frequency_prepare", 1, 4);
    if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");

    // Windowed FFT on the downsampled plane.
    std::vector<cd> buf(static_cast<size_t>(n) * n);
    std::vector<cd> col(static_cast<size_t>(n));
    for (int y = 0; y < n; ++y) {
        double wy = 0.5 - 0.5 * std::cos(2 * M_PI * y / (n - 1));
        for (int x = 0; x < n; ++x) {
            double wx = 0.5 - 0.5 * std::cos(2 * M_PI * x / (n - 1));
            buf[static_cast<size_t>(y) * n + x] = cd(luma[static_cast<size_t>(y) * n + x] * wx * wy, 0);
        }
    }
    // Row FFTs then column FFTs.
    for (int y = 0; y < n; ++y) {
        std::vector<cd> row(buf.begin() + static_cast<size_t>(y) * n, buf.begin() + static_cast<size_t>(y + 1) * n);
        fft(row);
        std::copy(row.begin(), row.end(), buf.begin() + static_cast<size_t>(y) * n);
        if ((y & 31) == 0 && job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
    }
    for (int x = 0; x < n; ++x) {
        for (int y = 0; y < n; ++y) col[y] = buf[static_cast<size_t>(y) * n + x];
        fft(col);
        for (int y = 0; y < n; ++y) buf[static_cast<size_t>(y) * n + x] = col[y];
        if ((x & 31) == 0) job.report("frequency_fft", x, n);
    }
    if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");

    auto magAt = [&](int fy, int fx) {
        return std::log1p(std::abs(buf[static_cast<size_t>((fy + n) % n) * n + ((fx + n) % n)]));
    };

    // Center-shifted preview (128x128 max).
    const int pw = std::min(128, n);
    const int ph = pw;
    out.previewWidth = pw;
    out.previewHeight = ph;
    std::vector<uint8_t> preview(static_cast<size_t>(pw) * ph);
    double maxMag = 1e-9;
    std::vector<double> vals(static_cast<size_t>(pw) * ph);
    for (int py = 0; py < ph; ++py) {
        int fy = int((long long)py * n / ph) - n / 2;
        for (int px = 0; px < pw; ++px) {
            int fx = int((long long)px * n / pw) - n / 2;
            double m = magAt(fy, fx);
            vals[static_cast<size_t>(py) * pw + px] = m;
            if (m > maxMag) maxMag = m;
        }
    }
    for (size_t i = 0; i < vals.size(); ++i) {
        preview[i] = static_cast<uint8_t>(clampf(static_cast<float>(vals[i] / maxMag * 255.0), 0, 255));
    }
    out.previewBase64 = base64Encode(preview.data(), preview.size());
    job.report("frequency_dct", 2, 4);

    // Radial power spectrum, 64 bins over [0, n/2).
    const int bins = 64;
    std::vector<double> radSum(bins, 0), radCnt(bins, 0);
    for (int fy = 0; fy < n; ++fy) {
        for (int fx = 0; fx < n; ++fx) {
            int dy = fy <= n / 2 ? fy : fy - n;
            int dx = fx <= n / 2 ? fx : fx - n;
            double r = std::sqrt(double(dx) * dx + double(dy) * dy);
            int bin = int(r / (n * 0.5) * bins);
            if (bin < bins) {
                radSum[bin] += magAt(fy, fx);
                radCnt[bin] += 1;
            }
        }
    }
    double maxRad = 1e-9;
    out.radial.assign(bins, 0.f);
    for (int i = 0; i < bins; ++i) {
        out.radial[i] = radCnt[i] > 0 ? float(radSum[i] / radCnt[i]) : 0.f;
        if (out.radial[i] > maxRad) maxRad = out.radial[i];
    }
    for (auto& v : out.radial) v = float(v / maxRad);

    job.report("frequency_dwt", 3, 4);
    computeDct(luma, n, out);
    computeWavelet(luma, n, out);
    job.report("frequency_dwt", 4, 4);
    return Error::none();
}

std::string frequencyAnalysisJson(const FrequencyAnalysis& f) {
    Json j;
    j.beginObject();
    j.field("fftSize", f.fftN);
    j.field("samplingNote", "Downsampled luminance plane; not a full-resolution global FFT.");
    j.field("previewWidth", f.previewWidth);
    j.field("previewHeight", f.previewHeight);
    j.field("previewBase64", f.previewBase64);
    j.key("radial");
    j.beginArray();
    for (float v : f.radial) j.value(double(v));
    j.endArray();
    j.key("dct");
    j.beginObject();
    j.field("blocks", f.blocksAnalyzed);
    j.field("midFrequencyRatio", f.dctMidFreqRatio);
    j.field("highFrequencyRatio", f.dctHighFreqRatio);
    j.field("dcVariance", f.dctDcVariance);
    j.endObject();
    j.key("wavelet");
    j.beginObject();
    j.field("level1DetailRatio", f.waveletL1);
    j.field("level2DetailRatio", f.waveletL2);
    j.field("level3DetailRatio", f.waveletL3);
    j.endObject();
    j.endObject();
    return j.str();
}

}  // namespace pe
