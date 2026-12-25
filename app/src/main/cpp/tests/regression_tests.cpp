// One check group per defect found in the v0.2.0 audit (see docs/audit.md).
// Usage: pe_regression_tests [fixtures-dir]
#include <cmath>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

#include "core/alpha.h"
#include "decoder/decoder.h"
#include "encoder/encoder.h"
#include "frequency_analysis/frequency_analysis.h"
#include "metadata/inspector.h"
#include "pixel_analysis/pixel_analysis.h"
#include "quality/quality.h"
#include "restoration/restoration.h"
#include "watermark_research/watermark.h"

using namespace pe;

static int g_total = 0, g_fail = 0;
static const char* g_case = "";
#define CHECK(cond)                                                       \
    do {                                                                  \
        ++g_total;                                                        \
        if (!(cond)) {                                                    \
            ++g_fail;                                                     \
            std::printf("  FAILED %s: %s (line %d)\n", g_case, #cond, __LINE__); \
        }                                                                 \
    } while (0)

using Bytes = std::vector<uint8_t>;

struct Job {
    std::shared_ptr<JobState> state = std::make_shared<JobState>();
    JobContext ctx{"regression", state, {}};
};

static bool has(const std::string& s, const std::string& n) { return s.find(n) != std::string::npos; }
static std::string inspect(const Bytes& b) { return inspectBinary(b.data(), b.size(), "f", false); }
static void append(Bytes& b, const std::string& s) { b.insert(b.end(), s.begin(), s.end()); }
static void append(Bytes& b, const Bytes& s) { b.insert(b.end(), s.begin(), s.end()); }
static void be32(Bytes& b, uint32_t v) {
    for (int s = 24; s >= 0; s -= 8) b.push_back(uint8_t(v >> s));
}
static Bytes box(const std::string& type, const Bytes& body) {
    Bytes b;
    be32(b, uint32_t(body.size() + 8));
    append(b, type);
    append(b, body);
    return b;
}
static Bytes readFile(const std::string& path) {
    std::ifstream f(path, std::ios::binary);
    return Bytes((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}
static Image texture(int w, int h) {
    Image img;
    img.width = w;
    img.height = h;
    img.rgba.resize(size_t(w) * h * 4);
    for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x) {
            uint8_t* p = img.at(x, y);
            p[0] = clamp8(int(128 + 50 * std::sin(x * 0.07) + 30 * std::cos(y * 0.05)));
            p[1] = clamp8(int(120 + 45 * std::sin((x + y) * 0.04)));
            p[2] = clamp8(int(110 + 40 * std::cos(x * 0.03 - y * 0.06)));
            p[3] = 255;
        }
    return img;
}
static Bytes jpeg(const Image& img, int q) {
    Bytes out;
    encodeImage(img, "JPEG", q, 0, 0, 0, out);
    return out;
}
static Bytes withSegment(const Bytes& j, uint8_t marker, const std::string& payload) {
    Bytes b(j.begin(), j.begin() + 2);
    b.push_back(0xFF);
    b.push_back(marker);
    b.push_back(uint8_t((payload.size() + 2) >> 8));
    b.push_back(uint8_t(payload.size() + 2));
    append(b, payload);
    b.insert(b.end(), j.begin() + 2, j.end());
    return b;
}
static double psnr(const Image& a, const Image& b) {
    QualityMetrics q;
    compareImages(a, b, q);
    return q.psnr;
}

int main(int argc, char** argv) {
    const std::string dir = argc > 1 ? argv[1] : "test_images/generated";
    Job job;

    g_case = "embed report nests the detection as an object";
    {
        Image img = texture(256, 256);
        WatermarkResult r, after;
        CHECK(embedWatermark(img, "k", 40, job.ctx, r).ok());
        CHECK(detectWatermark(img, "k", 40, job.ctx, after).ok());
        CHECK(has(watermarkEmbedJson(r, after), "\"detectAfterEmbed\":{\"detector\""));
    }

    g_case = "JPEG with trailing data (motion photo) stays valid";
    {
        Bytes b = jpeg(texture(128, 96), 90);
        const std::string clean = inspect(b);
        CHECK(has(clean, "\"structurallyValid\":true"));
        CHECK(!has(clean, "bytes follow the end"));
        CHECK(!has(clean, "Marker 0xFF196"));  // was decimal after a hex prefix
        CHECK(has(clean, "Huffman tables (DHT)"));
        b.insert(b.end(), 50000, 0x11);
        const std::string motion = inspect(b);
        CHECK(has(motion, "\"structurallyValid\":true"));
        CHECK(has(motion, "50000 bytes follow the end"));
    }

    g_case = "truncated JPEG and WebP are flagged";
    {
        Bytes b = jpeg(texture(128, 96), 90);
        b.resize(b.size() / 2);
        CHECK(has(inspect(b), "\"structurallyValid\":false"));
        Bytes w = readFile(dir + "/night_q90.webp");
        CHECK(has(inspect(w), "\"structurallyValid\":true"));
        w.resize(w.size() / 2);
        CHECK(has(inspect(w), "\"structurallyValid\":false"));
    }

    g_case = "progressive scans are walked to the end";
    {
        const std::string j = inspect(readFile(dir + "/lake_progressive.jpg"));
        CHECK(has(j, "\"structurallyValid\":true"));
        CHECK(has(j, "Scan (SOS) ("));
    }

    g_case = "Photoshop APP13 without IPTC is not IPTC";
    {
        const Bytes base = jpeg(texture(64, 64), 90);
        const std::string ps("Photoshop 3.0\0" "8BIM\x03\xED\0\0\0\0\0\0", 26);
        CHECK(has(inspect(withSegment(base, 0xED, ps)), "\"iptc\":false"));
        const std::string iptc("Photoshop 3.0\0" "8BIM\x04\x04\0\0\0\0\0\0", 26);
        CHECK(has(inspect(withSegment(base, 0xED, iptc)), "\"iptc\":true"));
    }

    g_case = "c2pa bytes inside pixel data are not a manifest";
    {
        Bytes b = jpeg(texture(64, 64), 90);
        Bytes noisy(b.begin(), b.end() - 2);
        append(noisy, "c2pa");
        noisy.push_back(0xFF);
        noisy.push_back(0xD9);
        CHECK(has(inspect(noisy), "\"c2pa\":false"));
        CHECK(has(inspect(withSegment(b, 0xEB, "JP jumb jumdc2pa")), "\"c2pa\":true"));
    }

    g_case = "chunk names are always printable ASCII";
    {
        Bytes png;
        encodeImage(texture(16, 16), "PNG", 0, 0, 0, 0, png);
        Bytes b(png.begin(), png.begin() + 33);
        be32(b, 0);
        append(b, Bytes{0xC3, 0x28, 0xFF, 0x80});
        be32(b, 0);
        b.insert(b.end(), png.begin() + 33, png.end());
        bool ascii = true;
        for (unsigned char c : inspect(b)) ascii = ascii && c < 0x80;
        CHECK(ascii);
    }

    g_case = "HEIC structure and dimensions";
    {
        Bytes ftyp;
        append(ftyp, "heic");
        be32(ftyp, 0);
        append(ftyp, "mif1heic");
        auto ispe = [](uint32_t w, uint32_t h) {
            Bytes d;
            be32(d, 0);
            be32(d, w);
            be32(d, h);
            return box("ispe", d);
        };
        Bytes meta;
        be32(meta, 0);
        append(meta, ispe(512, 512));
        append(meta, ispe(4032, 3024));
        append(meta, "Exif");
        Bytes f = box("ftyp", ftyp);
        append(f, box("meta", meta));
        append(f, box("mdat", Bytes(64, 7)));
        const std::string j = inspect(f);
        CHECK(has(j, "\"format\":\"HEIF\""));
        CHECK(has(j, "\"width\":4032") && has(j, "\"height\":3024"));
        CHECK(has(j, "\"structurallyValid\":true"));
        CHECK(has(j, "\"exif\":true"));
        CHECK(has(j, "\"name\":\"mdat\""));
        f.resize(f.size() - 20);
        CHECK(has(inspect(f), "\"structurallyValid\":false"));

        Bytes avif;
        append(avif, "mif1");
        be32(avif, 0);
        append(avif, "mif1avif");
        Bytes g = box("ftyp", avif);
        CHECK(identifyFormat(g.data(), g.size()) == Format::Avif);
    }

    g_case = "alpha conversion";
    {
        Bytes px = {200, 100, 50, 128, 10, 20, 30, 255, 9, 9, 9, 0, 255, 255, 255, 64};
        const Bytes orig = px;
        premultiplyRgba(px.data(), 4);
        CHECK(px[0] == 100 && px[1] == 50 && px[2] == 25 && px[3] == 128);
        CHECK(px[4] == 10 && px[5] == 20 && px[6] == 30);
        CHECK(px[8] == 0 && px[12] == 64);
        unpremultiplyRgba(px.data(), 4);
        bool closeEnough = true;
        for (size_t i : {0, 1, 2, 4, 5, 6, 12, 13, 14}) closeEnough = closeEnough && std::abs(px[i] - orig[i]) <= 1;
        CHECK(closeEnough);
    }

    g_case = "denoise keeps equal-sum color edges";
    {
        Image img = texture(32, 32);
        for (int y = 0; y < 32; ++y)
            for (int x = 0; x < 32; ++x) {
                uint8_t* p = img.at(x, y);
                p[0] = x < 16 ? 200 : 40;
                p[1] = x < 16 ? 40 : 200;
                p[2] = 60;
            }
        RestoreParams rp;
        rp.denoise = 50;
        std::string ops;
        CHECK(restoreImage(img, rp, job.ctx, ops).ok());
        CHECK(img.at(15, 16)[0] >= 198 && img.at(16, 16)[0] <= 42);
    }

    g_case = "deblocking improves a low-quality JPEG";
    for (const char* name : {"/lake.png", "/portrait.png", "/night.png"}) {
        Bytes src = readFile(dir + name);
        Image clean, low;
        CHECK(decodeImage(src.data(), src.size(), clean).ok());
        Bytes lowBytes = jpeg(clean, 15);
        CHECK(decodeImage(lowBytes.data(), lowBytes.size(), low).ok());
        // Shift the grid as a crop would: the filter must find the new phase.
        auto crop = [](const Image& s, int dx, int dy) {
            Image o;
            o.width = s.width - dx;
            o.height = s.height - dy;
            o.rgba.resize(o.byteSize());
            for (int y = 0; y < o.height; ++y)
                for (int x = 0; x < o.width; ++x)
                    for (int c = 0; c < 4; ++c) o.at(x, y)[c] = s.at(x + dx, y + dy)[c];
            return o;
        };
        for (int shift : {0, 3}) {
            const Image ref = crop(clean, shift, shift);
            Image work = crop(low, shift, shift);
            const double before = psnr(ref, work);
            RestoreParams rp;
            rp.artifactReduction = 60;
            std::string ops;
            CHECK(restoreImage(work, rp, job.ctx, ops).ok());
            const double after = psnr(ref, work);
            std::printf("  deblock %s shift=%d: %.3f -> %.3f dB\n", name, shift, before, after);
            CHECK(after > before + 0.05);
        }
    }

    g_case = "deblocking leaves strong edges alone";
    {
        Image img = texture(64, 64);
        for (int y = 0; y < 64; ++y)
            for (int x = 0; x < 64; ++x)
                for (int c = 0; c < 3; ++c) img.at(x, y)[c] = x < 32 ? 20 : 220;
        const Image before = img;
        RestoreParams rp;
        rp.artifactReduction = 100;
        std::string ops;
        CHECK(restoreImage(img, rp, job.ctx, ops).ok());
        CHECK(img.rgba == before.rgba);
    }

    g_case = "wavelet shares are fractions of AC energy";
    {
        FrequencyAnalysis a, b;
        Image img = texture(256, 256);
        CHECK(computeFrequency(img, job.ctx, a).ok());
        CHECK(a.waveletL1 + a.waveletL2 + a.waveletL3 <= 1.0 + 1e-6);
        CHECK(a.waveletL3 > a.waveletL1);  // smooth content sits in coarse levels
        for (size_t i = 0; i < img.rgba.size(); ++i)
            if (i % 4 != 3) img.rgba[i] = clamp8(img.rgba[i] + 20);
        CHECK(computeFrequency(img, job.ctx, b).ok());
        CHECK(std::abs(a.waveletL3 - b.waveletL3) < 0.01);  // brightness must not matter
    }

    std::printf("REGRESSION TESTS TOTAL %d FAIL %d\n", g_total, g_fail);
    return g_fail == 0 ? 0 : 1;
}
