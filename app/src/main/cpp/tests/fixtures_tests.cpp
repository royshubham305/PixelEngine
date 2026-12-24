// Fixture-driven regression tests over the generated-image field set.
// These images come from the project's image generator (see
// docs/testing.md) and carry real-world properties: PNG C2PA (caBX) chunks,
// many IDAT chunks, progressive JPEG, EXIF, palette, grayscale+alpha and WebP.
//
// Usage: pe_fixture_tests [fixtures-dir]
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

#include "decoder/decoder.h"
#include "encoder/encoder.h"
#include "metadata/inspector.h"
#include "pixel_analysis/pixel_analysis.h"
#include "quality/quality.h"
#include "watermark_research/watermark.h"

using namespace pe;

static int g_total = 0;
static int g_fail = 0;
static std::string g_case;
static std::vector<std::string> g_messages;

#define CHECK(cond)                                                      \
    do {                                                                 \
        ++g_total;                                                       \
        if (!(cond)) {                                                   \
            ++g_fail;                                                    \
            g_messages.push_back(g_case + ": " #cond);                   \
        }                                                                \
    } while (0)

static std::vector<uint8_t> readFile(const std::string& path) {
    std::ifstream f(path, std::ios::binary);
    return std::vector<uint8_t>((std::istreambuf_iterator<char>(f)),
                                std::istreambuf_iterator<char>());
}

static bool has(const std::string& hay, const std::string& needle) {
    return hay.find(needle) != std::string::npos;
}

static size_t count(const std::string& hay, const std::string& needle) {
    size_t n = 0, p = 0;
    while ((p = hay.find(needle, p)) != std::string::npos) {
        ++n;
        p += needle.size();
    }
    return n;
}

struct Job {
    std::shared_ptr<JobState> state = std::make_shared<JobState>();
    JobContext ctx;
    Job() : ctx("fixture", state, [](const std::string&, long long, long long) {}) {}
};

int main(int argc, char** argv) {
    const std::string dir = argc > 1 ? argv[1] : "test_images/generated";

    struct Fixture {
        const char* file;
        int width;
        int height;
    } pngs[] = {
        {"lake.png", 1536, 1024},
        {"portrait.png", 1024, 1024},
        {"night.png", 1024, 1536},
        {"poster.png", 1024, 768},
        {"fabric.png", 1280, 1024},
    };

    Image lake;
    for (const auto& fx : pngs) {
        g_case = fx.file;
        auto bytes = readFile(dir + "/" + fx.file);
        CHECK(!bytes.empty());
        if (bytes.empty()) continue;

        std::string j = inspectBinary(bytes.data(), bytes.size(), fx.file, false);
        CHECK(has(j, "\"format\":\"PNG\""));
        CHECK(has(j, "\"structurallyValid\":true"));
        CHECK(has(j, "\"c2pa\":true"));                    // caBX carrier
        CHECK(has(j, "C2PA / JUMBF (caBX)"));              // labelled segment
        CHECK(count(j, "\"name\":\"IDAT") == 1);           // coalesced pixel data
        CHECK(has(j, "\"width\":" + std::to_string(fx.width)));
        CHECK(has(j, "\"height\":" + std::to_string(fx.height)));
        CHECK(has(j, "Unsupported"));                      // no fake verification claim

        Image img;
        Error e = decodeImage(bytes.data(), bytes.size(), img);
        CHECK(e.ok());
        CHECK(img.width == fx.width && img.height == fx.height);
        CHECK(img.rgba.size() == size_t(fx.width) * fx.height * 4);
        if (std::strcmp(fx.file, "lake.png") == 0) lake = img;
    }

    // Watermark research on a real 1.5 MP generated frame.
    if (lake.valid()) {
        Job job;
        WatermarkResult clean, embed, det, wrong;
        g_case = "lake-watermark";
        CHECK(detectWatermark(lake, "fixture-key", 40, job.ctx, clean).ok());
        CHECK(clean.status == "NotDetected");
        CHECK(clean.zScore < 5.0);

        Image marked = lake;
        CHECK(embedWatermark(marked, "fixture-key", 40, job.ctx, embed).ok());
        CHECK(embed.blocksMarked > 1000);
        CHECK(detectWatermark(marked, "fixture-key", 40, job.ctx, det).ok());
        CHECK(det.status == "Detected");
        CHECK(det.zScore >= 8.0);

        QualityMetrics q;
        CHECK(compareImages(lake, marked, q).ok());
        CHECK(q.psnr > 45.0);

        CHECK(detectWatermark(marked, "other-key", 40, job.ctx, wrong).ok());
        CHECK(wrong.status == "NotDetected");

        // Real recompression at quality 95 must preserve the mark.
        std::vector<uint8_t> jpg;
        CHECK(encodeImage(marked, "JPEG", 95, 0, 0, 0, jpg).ok());
        Image round;
        CHECK(decodeImage(jpg.data(), jpg.size(), round).ok());
        WatermarkResult after;
        CHECK(detectWatermark(round, "fixture-key", 40, job.ctx, after).ok());
        CHECK(after.status == "Detected");
    }

    // Baseline and progressive JPEG with EXIF.
    {
        g_case = "lake_q92.jpg";
        auto bytes = readFile(dir + "/lake_q92.jpg");
        CHECK(!bytes.empty());
        std::string j = inspectBinary(bytes.data(), bytes.size(), g_case, false);
        CHECK(has(j, "\"format\":\"JPEG\""));
        CHECK(has(j, "\"width\":1536"));
        CHECK(has(j, "\"height\":1024"));
        Image img;
        CHECK(decodeImage(bytes.data(), bytes.size(), img).ok());
        CHECK(img.width == 1536 && img.height == 1024);
    }
    {
        g_case = "lake_progressive.jpg";
        auto bytes = readFile(dir + "/lake_progressive.jpg");
        CHECK(!bytes.empty());
        std::string j = inspectBinary(bytes.data(), bytes.size(), g_case, false);
        CHECK(has(j, "\"progressive\":true"));
        Image img;
        CHECK(decodeImage(bytes.data(), bytes.size(), img).ok());
        CHECK(img.width == 1536 && img.height == 1024);
    }
    {
        g_case = "portrait_exif.jpg";
        auto bytes = readFile(dir + "/portrait_exif.jpg");
        CHECK(!bytes.empty());
        std::string j = inspectBinary(bytes.data(), bytes.size(), g_case, false);
        CHECK(has(j, "\"exif\":true"));
        CHECK(has(j, "APP1 / Exif"));
        Image img;
        CHECK(decodeImage(bytes.data(), bytes.size(), img).ok());
        CHECK(img.width == 1024 && img.height == 1024);
    }

    // WebP is inspected natively but decoded by the platform codec on Android.
    {
        g_case = "night_q90.webp";
        auto bytes = readFile(dir + "/night_q90.webp");
        CHECK(!bytes.empty());
        std::string j = inspectBinary(bytes.data(), bytes.size(), g_case, false);
        CHECK(has(j, "\"format\":\"WebP\""));
        CHECK(has(j, "\"width\":1024"));
        CHECK(has(j, "\"height\":1536"));
        Image img;
        Error e = decodeImage(bytes.data(), bytes.size(), img);
        CHECK(e.code == "E_CODEC_UNSUPPORTED");
    }

    // Indexed and grayscale+alpha PNG.
    {
        g_case = "poster_palette.png";
        auto bytes = readFile(dir + "/poster_palette.png");
        CHECK(!bytes.empty());
        std::string j = inspectBinary(bytes.data(), bytes.size(), g_case, false);
        CHECK(has(j, "indexed"));
        Image img;
        CHECK(decodeImage(bytes.data(), bytes.size(), img).ok());
        CHECK(img.width == 1024 && img.height == 768);
    }
    {
        g_case = "portrait_gray_alpha.png";
        auto bytes = readFile(dir + "/portrait_gray_alpha.png");
        CHECK(!bytes.empty());
        std::string j = inspectBinary(bytes.data(), bytes.size(), g_case, false);
        CHECK(has(j, "\"hasAlpha\":true"));
        CHECK(has(j, "grayscale+alpha"));
        Image img;
        CHECK(decodeImage(bytes.data(), bytes.size(), img).ok());
        CHECK(img.width == 1024 && img.height == 1024);
    }

    // Bounded prefix (the Android inspector reads only the head of large files).
    {
        g_case = "lake-prefix";
        auto bytes = readFile(dir + "/lake.png");
        std::string j = inspectBinary(bytes.data(), 1000, "lake.png", true);
        CHECK(has(j, "\"truncatedPrefix\":true"));
        CHECK(has(j, "\"c2pa\":true"));
        CHECK(has(j, "bounded prefix"));
    }

    std::printf("FIXTURE TESTS TOTAL %d FAIL %d\n", g_total, g_fail);
    for (const auto& m : g_messages) std::printf("  FAILED %s\n", m.c_str());
    return g_fail == 0 ? 0 : 1;
}
