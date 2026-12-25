// PixelEngine native test suite: exactly 100 deterministic checks.
// Build with tests/CMakeLists.txt, or run scripts/run_engine_tests.sh.
// No network, no fixtures on disk: every input is generated in-process.
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <functional>
#include <limits>
#include <string>
#include <vector>

#include "core/base64.h"
#include "core/json.h"
#include "decoder/decoder.h"
#include "encoder/encoder.h"
#include "frequency_analysis/frequency_analysis.h"
#include "metadata/inspector.h"
#include "pixel_analysis/pixel_analysis.h"
#include "quality/quality.h"
#include "restoration/restoration.h"
#include "watermark_research/watermark.h"

using namespace pe;

// ---------------------------------------------------------------- framework

struct Ctx {
    std::vector<std::string> fails;
    bool ok() const { return fails.empty(); }
};
static Ctx* g_ctx = nullptr;

#define CHECK(cond)                                                            \
    do {                                                                       \
        if (!(cond)) g_ctx->fails.push_back(std::string("line ") +             \
                                            std::to_string(__LINE__) + ": " +  \
                                            #cond);                            \
    } while (0)

static bool near(double a, double b, double eps) { return std::fabs(a - b) <= eps; }

struct TestJob {
    std::shared_ptr<JobState> state = std::make_shared<JobState>();
    JobContext ctx;
    TestJob()
        : ctx("unittest", state, [](const std::string&, long long, long long) {}) {}
};

// ---------------------------------------------------------------- helpers

struct Rng64 {
    uint64_t s;
    explicit Rng64(uint64_t seed) : s(seed ? seed : 0x9E3779B97F4A7C15ULL) {}
    uint64_t next() {
        uint64_t z = (s += 0x9E3779B97F4A7C15ULL);
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ULL;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBULL;
        return z ^ (z >> 31);
    }
    int range(int lo, int hi) { return lo + int(next() % uint64_t(hi - lo + 1)); }
};

static Image makeImage(int w, int h, const std::function<void(int, int, uint8_t*)>& fn) {
    Image img;
    img.width = w;
    img.height = h;
    img.rgba.assign(size_t(w) * h * 4, 0);
    for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x) fn(x, y, img.at(x, y));
    return img;
}

static Image makeSolid(int w, int h, int r, int g, int b, int a = 255) {
    return makeImage(w, h, [=](int, int, uint8_t* p) {
        p[0] = uint8_t(r);
        p[1] = uint8_t(g);
        p[2] = uint8_t(b);
        p[3] = uint8_t(a);
    });
}

static Image makeGradient(int w, int h) {
    return makeImage(w, h, [=](int x, int y, uint8_t* p) {
        int v = w > 1 ? x * 255 / (w - 1) : 0;
        p[0] = uint8_t(v);
        p[1] = uint8_t(v);
        p[2] = uint8_t((y * 255) / std::max(1, h - 1));
        p[3] = 255;
    });
}

static Image makeNoise(int w, int h, uint64_t seed) {
    Rng64 rng(seed);
    return makeImage(w, h, [&](int, int, uint8_t* p) {
        p[0] = uint8_t(rng.range(0, 255));
        p[1] = uint8_t(rng.range(0, 255));
        p[2] = uint8_t(rng.range(0, 255));
        p[3] = 255;
    });
}

static Image makeChecker(int w, int h, int block, int v0, int v1) {
    return makeImage(w, h, [=](int x, int y, uint8_t* p) {
        int v = (((x / block) + (y / block)) & 1) ? v1 : v0;
        p[0] = p[1] = p[2] = uint8_t(v);
        p[3] = 255;
    });
}

// Per-8x8-block constant offsets: the signature of JPEG-style blocking.
static Image makeBlockOffset(int w, int h, uint64_t seed) {
    Rng64 rng(seed);
    std::vector<int> off(size_t((w + 7) / 8) * ((h + 7) / 8));
    for (auto& v : off) v = rng.range(-7, 7);
    int bw = (w + 7) / 8;
    return makeImage(w, h, [=, &off](int x, int y, uint8_t* p) {
        int o = off[size_t(y / 8) * bw + size_t(x / 8)];
        int v = std::clamp(128 + o, 0, 255);
        p[0] = p[1] = p[2] = uint8_t(v);
        p[3] = 255;
    });
}

static std::vector<uint8_t> encodeOrEmpty(const Image& img, const std::string& fmt, int q) {
    std::vector<uint8_t> out;
    Error e = encodeImage(img, fmt, q, 0, 0, 0, out);
    if (!e.ok()) out.clear();
    return out;
}

static size_t countOccurrences(const std::string& hay, const std::string& needle) {
    if (needle.empty()) return 0;
    size_t n = 0, pos = 0;
    while ((pos = hay.find(needle, pos)) != std::string::npos) {
        ++n;
        pos += needle.size();
    }
    return n;
}

static bool has(const std::string& hay, const std::string& needle) {
    return hay.find(needle) != std::string::npos;
}

// Standard base64 decoder, used to verify the encoder output.
static std::vector<uint8_t> base64Decode(const std::string& in) {
    auto val = [](char c) -> int {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    };
    std::vector<uint8_t> out;
    uint32_t buf = 0;
    int bits = 0;
    for (char c : in) {
        if (c == '=') break;
        int v = val(c);
        if (v < 0) continue;
        buf = (buf << 6) | uint32_t(v);
        bits += 6;
        if (bits >= 8) {
            bits -= 8;
            out.push_back(uint8_t((buf >> bits) & 0xFF));
        }
    }
    return out;
}

static std::vector<uint8_t> pngChunk(const std::string& type, const std::vector<uint8_t>& data) {
    std::vector<uint8_t> c;
    uint32_t len = uint32_t(data.size());
    c.push_back(uint8_t(len >> 24));
    c.push_back(uint8_t(len >> 16));
    c.push_back(uint8_t(len >> 8));
    c.push_back(uint8_t(len));
    c.insert(c.end(), type.begin(), type.end());
    c.insert(c.end(), data.begin(), data.end());
    for (int i = 0; i < 4; ++i) c.push_back(0);  // CRC is not verified by the inspector
    return c;
}

static std::vector<uint8_t> pngSignature() {
    return {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
}

static std::vector<uint8_t> pngIhdr(uint32_t w, uint32_t h, int bitDepth, int colorType) {
    std::vector<uint8_t> d = {uint8_t(w >> 24), uint8_t(w >> 16), uint8_t(w >> 8), uint8_t(w),
                              uint8_t(h >> 24), uint8_t(h >> 16), uint8_t(h >> 8), uint8_t(h),
                              uint8_t(bitDepth), uint8_t(colorType), 0, 0, 0};
    return pngChunk("IHDR", d);
}

static std::vector<uint8_t> pngMinimal(uint32_t w, uint32_t h, int bitDepth, int colorType) {
    auto out = pngSignature();
    auto ihdr = pngIhdr(w, h, bitDepth, colorType);
    out.insert(out.end(), ihdr.begin(), ihdr.end());
    out.insert(out.end(), {0, 0, 0, 0, 'I', 'E', 'N', 'D', 0, 0, 0, 0});
    return out;
}

static std::vector<uint8_t> insertPngChunk(const std::vector<uint8_t>& png,
                                           const std::vector<uint8_t>& chunk) {
    // PNG signature + IHDR (25 bytes) are always at the front of our encodes.
    std::vector<uint8_t> out(png.begin(), png.begin() + 33);
    out.insert(out.end(), chunk.begin(), chunk.end());
    out.insert(out.end(), png.begin() + 33, png.end());
    return out;
}

static std::vector<uint8_t> jpegWithSegment(const std::vector<uint8_t>& jpeg, uint8_t marker,
                                            const std::vector<uint8_t>& payload) {
    std::vector<uint8_t> out(jpeg.begin(), jpeg.begin() + 2);
    out.push_back(0xFF);
    out.push_back(marker);
    size_t len = payload.size() + 2;
    out.push_back(uint8_t(len >> 8));
    out.push_back(uint8_t(len & 0xFF));
    out.insert(out.end(), payload.begin(), payload.end());
    out.insert(out.end(), jpeg.begin() + 2, jpeg.end());
    return out;
}

static std::vector<uint8_t> asciiBytes(const std::string& s) {
    return std::vector<uint8_t>(s.begin(), s.end());
}

static std::vector<uint8_t> basePng640();  // defined in the metadata section

// ---------------------------------------------------------------- T001-T005 base64

static void t001() { CHECK(base64Encode(nullptr, 0).empty()); }

static void t002() {
    const uint8_t b = 'a';
    CHECK(base64Encode(&b, 1) == "YQ==");
}

static void t003() {
    const uint8_t b[2] = {'a', 'b'};
    CHECK(base64Encode(b, 2) == "YWI=");
}

static void t004() {
    const uint8_t b[3] = {'a', 'b', 'c'};
    CHECK(base64Encode(b, 3) == "YWJj");
}

static void t005() {
    Rng64 rng(11);
    for (int len : {0, 1, 2, 3, 4, 5, 16, 31, 64}) {
        std::vector<uint8_t> data;
        data.resize(size_t(len));
        for (auto& v : data) v = uint8_t(rng.next() & 0xFF);
        auto decoded = base64Decode(base64Encode(data.data(), data.size()));
        CHECK(decoded == data);
    }
}

// ---------------------------------------------------------------- T006-T013 JSON

static void t006() {
    Json j;
    j.beginObject();
    j.field("a", 1);
    j.field("b", true);
    j.field("c", 2.5);
    j.endObject();
    CHECK(j.str() == "{\"a\":1,\"b\":true,\"c\":2.5}");
}

static void t007() {
    Json j;
    j.beginObject();
    j.key("outer");
    j.beginArray();
    j.beginObject();
    j.field("x", 1);
    j.endObject();
    j.beginObject();
    j.field("x", 2);
    j.endObject();
    j.endArray();
    j.field("tail", 3);
    j.endObject();
    CHECK(j.str() == "{\"outer\":[{\"x\":1},{\"x\":2}],\"tail\":3}");
}

static void t008() {
    Json j;
    j.value(std::string("q\"b\\n\n\t"));
    CHECK(j.str() == "\"q\\\"b\\\\n\\n\\t\"");
}

static void t009() {
    Json j;
    j.value(std::string("\x01", 1));
    CHECK(j.str() == "\"\\u0001\"");
}

static void t010() {
    Json j;
    j.beginObject();
    j.field("nan", std::nan(""));
    j.field("inf", std::numeric_limits<double>::infinity());
    j.endObject();
    CHECK(j.str() == "{\"nan\":null,\"inf\":null}");
}

static void t011() {
    Json j;
    j.value(7);
    CHECK(j.str() == "7");
    Json k;
    k.value(1234567890123LL);
    CHECK(k.str() == "1234567890123");
}

static void t012() {
    Json j;
    j.beginObject();
    j.fieldRaw("nested", "{\"k\":[1,2]}");
    j.endObject();
    CHECK(j.str() == "{\"nested\":{\"k\":[1,2]}}");
}

static void t013() {
    CHECK(jsonString("a\"b") == "\"a\\\"b\"");
    CHECK(jsonNumber(1.25) == "1.25");
}

// ---------------------------------------------------------------- T014-T021 format ID

static void t014() {
    const uint8_t d[12] = {0xFF, 0xD8, 0xFF, 0xE0, 0, 0, 0, 0, 0, 0, 0, 0};
    CHECK(identifyFormat(d, 12) == Format::Jpeg);
}

static void t015() {
    auto d = pngSignature();
    d.resize(12, 0);
    CHECK(identifyFormat(d.data(), d.size()) == Format::Png);
}

static void t016() {
    const uint8_t d[16] = {'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};
    CHECK(identifyFormat(d, 16) == Format::WebP);
}

static void t017() {
    const uint8_t d[16] = {'B', 'M', 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    CHECK(identifyFormat(d, 16) == Format::Bmp);
}

static void t018() {
    const uint8_t d[16] = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0, 0, 0, 0};
    CHECK(identifyFormat(d, 16) == Format::Gif);
}

static void t019() {
    const uint8_t d[16] = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'a', 'v', 'i', 'f', 0, 0, 0, 0};
    CHECK(identifyFormat(d, 16) == Format::Avif);
}

static void t020() {
    const uint8_t d[16] = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0, 0, 0};
    CHECK(identifyFormat(d, 16) == Format::Heif);
}

static void t021() {
    const uint8_t d[16] = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
    CHECK(identifyFormat(d, 16) == Format::Unknown);
}

// ---------------------------------------------------------------- T022-T029 header parse

static void t022() {
    auto d = pngMinimal(640, 480, 8, 2);
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.format == Format::Png);
    CHECK(h.width == 640 && h.height == 480);
    CHECK(!h.hasAlpha);
}

static void t023() {
    auto d = pngMinimal(64, 32, 8, 6);
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.hasAlpha);
    CHECK(h.width == 64 && h.height == 32);
}

static void t024() {
    auto d = pngMinimal(16, 16, 8, 3);
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(!h.hasAlpha);
    CHECK(has(h.detail, "indexed"));
}

static void t025() {
    std::vector<uint8_t> d = {0xFF, 0xD8, 0xFF, 0xC0, 0x00, 0x11, 0x08,
                              0x01, 0xE0, 0x02, 0x80, 0x03, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.format == Format::Jpeg);
    CHECK(h.width == 640 && h.height == 480);
    CHECK(!h.progressive);
    CHECK(has(h.detail, "3 components"));
}

static void t026() {
    std::vector<uint8_t> d = {0xFF, 0xD8, 0xFF, 0xC2, 0x00, 0x11, 0x08,
                              0x00, 0x64, 0x00, 0xC8, 0x03, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.progressive);
    CHECK(h.width == 200 && h.height == 100);
}

static void t027() {
    std::vector<uint8_t> d(40, 0);
    const char* riff = "RIFF";
    const char* webp = "WEBPVP8X";
    std::memcpy(d.data(), riff, 4);
    std::memcpy(d.data() + 8, webp, 8);
    d[20] = 0x10;  // alpha flag
    d[24] = 127;   // width-1 = 127 -> 128
    d[27] = 95;    // height-1 = 95 -> 96
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.format == Format::WebP);
    CHECK(h.width == 128 && h.height == 96);
    CHECK(h.hasAlpha);
}

static void t028() {
    std::vector<uint8_t> d(32, 0);
    d[0] = 'B';
    d[1] = 'M';
    d[18] = 128;
    d[22] = 96;
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.format == Format::Bmp);
    CHECK(h.width == 128 && h.height == 96);
}

static void t029() {
    std::vector<uint8_t> d = {'G', 'I', 'F', '8', '9', 'a', 0x40, 0x01, 0xF0, 0x00,
                              0, 0, 0, 0};
    HeaderInfo h = parseHeader(d.data(), d.size());
    CHECK(h.format == Format::Gif);
    CHECK(h.width == 320 && h.height == 240);
}

// ---------------------------------------------------------------- T030-T037 decoder

static void t030() {
    Image src = makeGradient(40, 30);
    auto png = encodeOrEmpty(src, "PNG", 95);
    CHECK(!png.empty());
    Image out;
    Error e = decodeImage(png.data(), png.size(), out);
    CHECK(e.ok());
    CHECK(out.width == 40 && out.height == 30);
    CHECK(out.rgba.size() == 40u * 30u * 4u);
}

static void t031() {
    Image src = makeNoise(50, 40, 7);
    auto jpg = encodeOrEmpty(src, "JPEG", 90);
    CHECK(!jpg.empty());
    Image out;
    Error e = decodeImage(jpg.data(), jpg.size(), out);
    CHECK(e.ok());
    CHECK(out.width == 50 && out.height == 40);
}

static void t032() {
    Image src = makeImage(33, 17, [](int x, int y, uint8_t* p) {
        p[0] = uint8_t(x * 7);
        p[1] = uint8_t(y * 13);
        p[2] = uint8_t(x + y);
        p[3] = uint8_t((x * 3 + y * 5) % 256);
    });
    auto png = encodeOrEmpty(src, "PNG", 95);
    Image out;
    CHECK(decodeImage(png.data(), png.size(), out).ok());
    bool alphaExact = out.rgba.size() == src.rgba.size();
    for (size_t i = 3; alphaExact && i < src.rgba.size(); i += 4) alphaExact = out.rgba[i] == src.rgba[i];
    CHECK(alphaExact);
}

static void t033() {
    std::vector<uint8_t> d(40, 0);
    std::memcpy(d.data(), "RIFF", 4);
    std::memcpy(d.data() + 8, "WEBPVP8X", 8);
    Image out;
    Error e = decodeImage(d.data(), d.size(), out);
    CHECK(!e.ok());
    CHECK(e.code == "E_CODEC_UNSUPPORTED");
}

static void t034() {
    const uint8_t d[16] = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
    Image out;
    Error e = decodeImage(d, sizeof d, out);
    CHECK(e.code == "E_FORMAT");
}

static void t035() {
    auto png = pngMinimal(32, 32, 8, 2);
    Image out;
    Error e = decodeImage(png.data(), 24, out);  // header cut inside the first chunk
    CHECK(!e.ok());
    CHECK(e.code == "E_DECODE");
}

static void t036() {
    // Valid PNG structure with an IHDR patched to an unsafe pixel count.
    // 9000x9000 = 81 MP, above the engine's 64 MP hard ceiling.
    auto png = basePng640();
    uint32_t w = 9000, h = 9000;
    png[16] = uint8_t(w >> 24);
    png[17] = uint8_t(w >> 16);
    png[18] = uint8_t(w >> 8);
    png[19] = uint8_t(w);
    png[20] = uint8_t(h >> 24);
    png[21] = uint8_t(h >> 16);
    png[22] = uint8_t(h >> 8);
    png[23] = uint8_t(h);
    Image out;
    Error e = decodeImage(png.data(), png.size(), out);
    CHECK(!e.ok());
    CHECK(e.code == "E_DIMENSIONS");
}

static void t037() {
    Image src = makeGradient(160, 96);
    auto png = encodeOrEmpty(src, "PNG", 95);
    Image out;
    CHECK(decodeImage(png.data(), png.size(), out).ok());
    CHECK(out.width == 160 && out.height == 96);
}

// ---------------------------------------------------------------- T038-T051 metadata

static std::vector<uint8_t> basePng640() {
    Image img = makeGradient(64, 48);
    return encodeOrEmpty(img, "PNG", 95);
}

static void t038() {
    auto png = basePng640();
    std::string j = inspectBinary(png.data(), png.size(), "clean.png", false);
    CHECK(has(j, "\"format\":\"PNG\""));
    CHECK(has(j, "\"width\":64"));
    CHECK(has(j, "\"height\":48"));
    CHECK(has(j, "\"exif\":false"));
    CHECK(has(j, "\"xmp\":false"));
    CHECK(has(j, "\"structurallyValid\":true"));
}

static void t039() {
    auto png = insertPngChunk(basePng640(), pngChunk("eXIf", asciiBytes("II*\0rawtiff")));
    std::string j = inspectBinary(png.data(), png.size(), "exif.png", false);
    CHECK(has(j, "\"exif\":true"));
}

static void t040() {
    auto png = insertPngChunk(basePng640(), pngChunk("iCCP", asciiBytes("sRGB profile\0x")));
    std::string j = inspectBinary(png.data(), png.size(), "icc.png", false);
    CHECK(has(j, "\"iccProfile\":true"));
}

static void t041() {
    auto png = insertPngChunk(
        basePng640(), pngChunk("tEXt", asciiBytes(std::string("XML:com.adobe.xmp\0<x:xmpmeta/>", 30))));
    std::string j = inspectBinary(png.data(), png.size(), "xmp.png", false);
    CHECK(has(j, "\"xmp\":true"));
}

static void t042() {
    auto png = insertPngChunk(basePng640(), pngChunk("tEXt", asciiBytes("c2pa.claim manifest")));
    std::string j = inspectBinary(png.data(), png.size(), "c2pa.png", false);
    CHECK(has(j, "\"c2pa\":true"));
    CHECK(has(j, "\"xmp\":false"));  // C2PA bytes must not be reported as XMP
    CHECK(has(j, "Unsupported"));
}

static std::vector<uint8_t> baseJpeg() {
    Image img = makeGradient(64, 48);
    return encodeOrEmpty(img, "JPEG", 90);
}

static void t043() {
    auto jpg = jpegWithSegment(baseJpeg(), 0xE1, asciiBytes(std::string("Exif\0\0MM\0*", 10)));
    std::string j = inspectBinary(jpg.data(), jpg.size(), "exif.jpg", false);
    CHECK(has(j, "\"exif\":true"));
    CHECK(has(j, "\"format\":\"JPEG\""));
}

static void t044() {
    const std::string url = "http://ns.adobe.com/xap/1.0/";
    auto jpg = jpegWithSegment(baseJpeg(), 0xE1,
                               asciiBytes(url + std::string("\0<x:xmpmeta/>", 13)));
    std::string j = inspectBinary(jpg.data(), jpg.size(), "xmp.jpg", false);
    CHECK(has(j, "\"xmp\":true"));
}

static void t045() {
    auto jpg = jpegWithSegment(baseJpeg(), 0xED, asciiBytes(std::string("Photoshop 3.0\0" "8BIM\x04\x04\0\0\0\0\0\0", 26)));
    std::string j = inspectBinary(jpg.data(), jpg.size(), "iptc.jpg", false);
    CHECK(has(j, "\"iptc\":true"));
}

static void t046() {
    auto jpg = jpegWithSegment(baseJpeg(), 0xE2, asciiBytes("ICC_PROFILE\0sRGB"));
    std::string j = inspectBinary(jpg.data(), jpg.size(), "icc.jpg", false);
    CHECK(has(j, "\"iccProfile\":true"));
}

static void t047() {
    auto jpg = jpegWithSegment(baseJpeg(), 0xEE, asciiBytes("Adobe"));
    std::string j = inspectBinary(jpg.data(), jpg.size(), "adobe.jpg", false);
    CHECK(has(j, "\"adobeMarker\":true"));
}

static void t048() {
    auto jpg = baseJpeg();
    std::string j = inspectBinary(jpg.data(), jpg.size(), "clean.jpg", false);
    CHECK(has(j, "\"exif\":false"));
    CHECK(has(j, "Absence of metadata"));
}

static void t049() {
    const uint8_t junk[32] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                              17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32};
    std::string j = inspectBinary(junk, sizeof junk, "junk.bin", false);
    CHECK(has(j, "\"format\":\"Unknown\""));
    CHECK(has(j, "\"structurallyValid\":false"));
    CHECK(has(j, "Unrecognized container"));
}

static void t050() {
    auto png = basePng640();
    std::string j = inspectBinary(png.data(), 100, "prefix.png", true);
    CHECK(has(j, "\"truncatedPrefix\":true"));
    CHECK(has(j, "bounded prefix"));
    CHECK(has(j, "\"width\":64"));
}

static void t051() {
    std::vector<uint8_t> png = basePng640();
    for (int i = 0; i < 60; ++i) {
        png = insertPngChunk(png, pngChunk("tEXt", asciiBytes("k" + std::to_string(i) + "\0v")));
    }
    std::string j = inspectBinary(png.data(), png.size(), "many.png", false);
    CHECK(countOccurrences(j, "\"bytes\"") <= 48);
    CHECK(countOccurrences(j, "\"bytes\"") > 10);
}

// ---------------------------------------------------------------- T052-T061 pixel analysis

static PixelAnalysis analyze(const Image& img) {
    TestJob tj;
    PixelAnalysis a;
    Error e = analyzePixels(img, tj.ctx, a);
    CHECK(e.ok());
    return a;
}

static void t052() {
    PixelAnalysis a = analyze(makeSolid(32, 24, 128, 128, 128));
    CHECK(near(a.luma.stdDev, 0.0, 1e-9));
    CHECK(near(a.luma.entropy, 0.0, 1e-9));
    CHECK(near(a.luma.mean, 128.0, 0.5));
    CHECK(a.luma.min == 128 && a.luma.max == 128);
}

static void t053() {
    Image img = makeGradient(64, 16);
    PixelAnalysis a = analyze(img);
    CHECK(a.r.mean > 120 && a.r.mean < 135);
    CHECK(a.r.stdDev > 60);
    CHECK(a.r.min == 0 && a.r.max == 255);
}

static void t054() {
    PixelAnalysis a = analyze(makeNoise(40, 30, 3));
    uint64_t sr = 0, sg = 0, sb = 0, sl = 0;
    for (auto v : a.histR) sr += v;
    for (auto v : a.histG) sg += v;
    for (auto v : a.histB) sb += v;
    for (auto v : a.histL) sl += v;
    CHECK(sr == 1200 && sg == 1200 && sb == 1200 && sl == 1200);
    CHECK(a.pixels == 1200);
}

static void t055() {
    PixelAnalysis a = analyze(makeSolid(16, 16, 10, 20, 30, 255));
    CHECK(near(a.alphaCoverage, 1.0, 1e-12));
}

static void t056() {
    Image img = makeImage(40, 20, [](int x, int, uint8_t* p) {
        p[0] = p[1] = p[2] = 200;
        p[3] = x < 20 ? 0 : 255;
    });
    PixelAnalysis a = analyze(img);
    CHECK(near(a.alphaCoverage, 0.5, 1e-12));
}

static void t057() {
    PixelAnalysis smooth = analyze(makeGradient(64, 64));
    PixelAnalysis noisy = analyze(makeNoise(64, 64, 21));
    CHECK(smooth.noiseSigma < 0.5);
    CHECK(noisy.noiseSigma > 5.0);
}

static void t058() {
    PixelAnalysis solid = analyze(makeSolid(64, 64, 128, 128, 128));
    PixelAnalysis checker = analyze(makeChecker(64, 64, 8, 20, 235));
    CHECK(solid.edgeDensity < 0.01);
    CHECK(checker.edgeDensity > 0.1);
}

static void t059() {
    PixelAnalysis solid = analyze(makeSolid(64, 64, 128, 128, 128));
    PixelAnalysis checker = analyze(makeChecker(64, 64, 8, 20, 235));
    CHECK(solid.sharpness < 1e-6);
    CHECK(checker.sharpness > 100.0);
}

static void t060() {
    PixelAnalysis flat = analyze(makeSolid(64, 64, 128, 128, 128));
    PixelAnalysis blocked = analyze(makeBlockOffset(64, 64, 5));
    CHECK(near(flat.blockiness, 0.0, 1e-9));
    CHECK(blocked.blockiness > 0.8);  // boundary steps with no interior gradient
}

static void t061() {
    PixelAnalysis a = analyze(makeGradient(48, 36));
    CHECK(a.pixels == 48LL * 36LL);
}

// ---------------------------------------------------------------- T062-T069 frequency

static FrequencyAnalysis freq(const Image& img) {
    TestJob tj;
    FrequencyAnalysis f;
    Error e = computeFrequency(img, tj.ctx, f);
    CHECK(e.ok());
    return f;
}

static void t062() {
    FrequencyAnalysis f = freq(makeGradient(96, 96));
    CHECK(f.fftN >= 8 && f.fftN <= 256);
    CHECK((f.fftN & (f.fftN - 1)) == 0);
    CHECK(f.fftN <= 96);
}

static void t063() {
    FrequencyAnalysis f = freq(makeGradient(96, 96));
    auto raw = base64Decode(f.previewBase64);
    CHECK(raw.size() == size_t(f.previewWidth) * size_t(f.previewHeight));
    CHECK(f.previewWidth == f.previewHeight);
}

static void t064() {
    FrequencyAnalysis f = freq(makeNoise(96, 96, 9));
    CHECK(f.radial.size() == 64);
    double mx = 0;
    for (float v : f.radial) {
        CHECK(v >= 0.f && v <= 1.0001f);
        mx = std::max(mx, double(v));
    }
    CHECK(near(mx, 1.0, 1e-5));
}

static void t065() {
    FrequencyAnalysis f = freq(makeGradient(128, 128));
    CHECK(f.dctDcVariance > 1.0);
    CHECK(f.blocksAnalyzed > 0);
}

static void t066() {
    FrequencyAnalysis smooth = freq(makeGradient(96, 96));
    FrequencyAnalysis noisy = freq(makeNoise(96, 96, 4));
    CHECK(noisy.dctHighFreqRatio > smooth.dctHighFreqRatio + 0.05);
}

static void t067() {
    FrequencyAnalysis f = freq(makeNoise(128, 128, 8));
    CHECK(f.waveletL1 >= 0 && f.waveletL1 <= 1);
    CHECK(f.waveletL2 >= 0 && f.waveletL2 <= 1);
    CHECK(f.waveletL3 >= 0 && f.waveletL3 <= 1);
    CHECK(f.waveletL1 > 0.1);
}

static void t068() {
    TestJob tj;
    FrequencyAnalysis f;
    Error e = computeFrequency(makeSolid(4, 4, 0, 0, 0), tj.ctx, f);
    CHECK(!e.ok());
    CHECK(e.code == "E_TOO_SMALL");
}

static void t069() {
    Image img = makeNoise(80, 80, 12);
    TestJob a, b;
    FrequencyAnalysis fa, fb;
    CHECK(computeFrequency(img, a.ctx, fa).ok());
    CHECK(computeFrequency(img, b.ctx, fb).ok());
    CHECK(fa.previewBase64 == fb.previewBase64);
    CHECK(near(fa.dctHighFreqRatio, fb.dctHighFreqRatio, 0.0));
    CHECK(fa.radial == fb.radial);
}

// ---------------------------------------------------------------- T070-T079 quality

static void t070() {
    Image a = makeNoise(32, 24, 1);
    QualityMetrics q;
    CHECK(compareImages(a, a, q).ok());
    CHECK(q.identical);
    CHECK(q.psnrInfinite);
    CHECK(near(q.ssim, 1.0, 1e-12));
    CHECK(q.maxAbsDiff == 0);
    CHECK(q.mse == 0.0);
}

static void t071() {
    Image a = makeSolid(10, 10, 100, 100, 100);
    Image b = a;
    b.at(3, 4)[1] = 110;
    QualityMetrics q;
    CHECK(compareImages(a, b, q).ok());
    CHECK(q.maxAbsDiff == 10);
    CHECK(near(q.mse, 100.0 / 400.0, 1e-9));
    CHECK(!q.identical);
}

static void t072() {
    Image a = makeSolid(8, 8, 0, 0, 0);
    Image b = makeSolid(8, 8, 10, 10, 10);
    QualityMetrics q;
    CHECK(compareImages(a, b, q).ok());
    CHECK(q.mse > 0);
    CHECK(near(q.psnr, 10.0 * std::log10(255.0 * 255.0 / q.mse), 1e-9));
}

static void t073() {
    Image a = makeSolid(8, 8, 50, 60, 70, 255);
    Image b = makeSolid(8, 8, 50, 60, 70, 255);
    b.at(0, 0)[2] = 0;
    b.at(7, 7)[3] = 200;
    QualityMetrics q;
    CHECK(compareImages(a, b, q).ok());
    CHECK(q.maxAbsDiff == 70);
}

static void t074() {
    QualityMetrics q;
    Error e = compareImages(makeSolid(8, 8, 0, 0, 0), makeSolid(8, 9, 0, 0, 0), q);
    CHECK(!e.ok());
    CHECK(e.code == "E_DIMENSIONS");
}

static void t075() {
    Image bad;
    QualityMetrics q;
    Error e = compareImages(bad, makeSolid(8, 8, 0, 0, 0), q);
    CHECK(!e.ok());
    CHECK(e.code == "E_BUFFER");
}

static void t076() {
    QualityMetrics q;
    CHECK(compareImages(makeNoise(32, 32, 1), makeNoise(32, 32, 2), q).ok());
    CHECK(q.ssim >= -1.0 && q.ssim <= 1.0);
}

static void t077() {
    Image a = makeGradient(64, 64);
    Image b = a;
    for (size_t i = 0; i < b.rgba.size(); i += 4) b.rgba[i] = uint8_t(std::min(255, b.rgba[i] + 1));
    QualityMetrics q;
    CHECK(compareImages(a, b, q).ok());
    CHECK(q.ssim > 0.99);
    CHECK(q.psnr > 40);
}

static void t078() {
    Image a = makeSolid(16, 16, 90, 90, 90, 255);
    Image b = makeSolid(16, 16, 90, 90, 90, 100);
    QualityMetrics q;
    CHECK(compareImages(a, b, q).ok());
    CHECK(q.mse > 0);
    CHECK(q.ssim <= 1.0);
}

static void t079() {
    Image black = makeSolid(1, 1, 0, 0, 0);
    Image white = makeSolid(1, 1, 255, 255, 255);
    QualityMetrics same, diff;
    CHECK(compareImages(black, black, same).ok());
    CHECK(near(same.ssim, 1.0, 1e-12));
    CHECK(compareImages(black, white, diff).ok());
    CHECK(diff.ssim < 0.01);  // a 1x1 black vs white image is not "identical"
    CHECK(diff.psnr < 2.0);
}

// ---------------------------------------------------------------- T080-T094 watermark

static void t080() {
    TestJob tj;
    Image small = makeSolid(32, 32, 100, 100, 100);
    WatermarkResult r;
    Error e = embedWatermark(small, "k", 40, tj.ctx, r);
    CHECK(!e.ok());
    CHECK(e.code == "E_TOO_SMALL");
}

static void t081() {
    TestJob tj;
    Image img = makeGradient(96, 96);
    WatermarkResult r;
    Error e = embedWatermark(img, "", 40, tj.ctx, r);
    CHECK(!e.ok());
    CHECK(e.code == "E_KEY");
}

static void t082() {
    TestJob tj;
    Image bad;
    WatermarkResult r;
    Error e = detectWatermark(bad, "k", 40, tj.ctx, r);
    CHECK(!e.ok());
    CHECK(e.code == "E_BUFFER");
}

static void t083() {
    TestJob tj;
    Image img = makeNoise(160, 120, 31);
    WatermarkResult r;
    CHECK(detectWatermark(img, "pe-test-key", 40, tj.ctx, r).ok());
    CHECK(r.status == "NotDetected");
    CHECK(r.zScore < 5.0);
}

static void t084() {
    TestJob tj;
    Image img = makeNoise(160, 120, 31);
    WatermarkResult embed, det;
    CHECK(embedWatermark(img, "pe-test-key", 40, tj.ctx, embed).ok());
    CHECK(detectWatermark(img, "pe-test-key", 40, tj.ctx, det).ok());
    CHECK(det.status == "Detected");
    CHECK(det.zScore >= 8.0);
    CHECK(det.matchRate > 0.99);
    CHECK(det.confidence > 0.5);
}

static void t085() {
    TestJob tj;
    Image img = makeNoise(160, 120, 31);
    WatermarkResult embed, det;
    CHECK(embedWatermark(img, "pe-test-key", 40, tj.ctx, embed).ok());
    CHECK(detectWatermark(img, "wrong-key", 40, tj.ctx, det).ok());
    CHECK(det.status == "NotDetected");
    CHECK(det.zScore < 5.0);
}

static void t086() {
    TestJob tj;
    Image img = makeNoise(128, 96, 44);
    WatermarkResult embed, det;
    CHECK(embedWatermark(img, "k86", 40, tj.ctx, embed).ok());
    CHECK(detectWatermark(img, "k86", 40, tj.ctx, det).ok());
    CHECK(det.matchRate > 0.999);
    CHECK(near(det.ber, 1.0 - det.matchRate, 1e-12));
}

static void t087() {
    TestJob tj;
    Image img = makeGradient(160, 120);
    Image marked = img;
    WatermarkResult embed;
    CHECK(embedWatermark(marked, "k87", 40, tj.ctx, embed).ok());
    QualityMetrics q;
    CHECK(compareImages(img, marked, q).ok());
    CHECK(q.psnr > 45.0);
    CHECK(q.ssim > 0.99);
}

static void t088() {
    TestJob tj;
    Image img = makeImage(96, 96, [](int x, int y, uint8_t* p) {
        p[0] = uint8_t(x * 2);
        p[1] = uint8_t(y * 2);
        p[2] = uint8_t((x + y) * 2);
        p[3] = uint8_t((x * y) % 256);
    });
    Image marked = img;
    WatermarkResult embed;
    CHECK(embedWatermark(marked, "k88", 40, tj.ctx, embed).ok());
    bool alphaSame = true;
    for (size_t i = 3; i < img.rgba.size(); i += 4) alphaSame = alphaSame && img.rgba[i] == marked.rgba[i];
    CHECK(alphaSame);
}

static void t089() {
    TestJob tj;
    Image a = makeNoise(96, 96, 61), b = a;
    WatermarkResult ra, rb;
    CHECK(embedWatermark(a, "deterministic", 40, tj.ctx, ra).ok());
    CHECK(embedWatermark(b, "deterministic", 40, tj.ctx, rb).ok());
    CHECK(a.rgba == b.rgba);
    CHECK(ra.keyHash == rb.keyHash);
}

static void t090() {
    TestJob tj;
    Image a = makeNoise(96, 96, 62), b = a;
    WatermarkResult ra, rb;
    CHECK(embedWatermark(a, "key-A", 40, tj.ctx, ra).ok());
    CHECK(embedWatermark(b, "key-B", 40, tj.ctx, rb).ok());
    CHECK(a.rgba != b.rgba);
    CHECK(ra.keyHash != rb.keyHash);
}

static void t091() {
    TestJob tj;
    Image img = makeNoise(160, 120, 71);
    WatermarkResult embed;
    CHECK(embedWatermark(img, "k91", 40, tj.ctx, embed).ok());
    auto jpg = encodeOrEmpty(img, "JPEG", 95);
    CHECK(!jpg.empty());
    Image round;
    CHECK(decodeImage(jpg.data(), jpg.size(), round).ok());
    WatermarkResult det;
    CHECK(detectWatermark(round, "k91", 40, tj.ctx, det).ok());
    CHECK(det.status == "Detected");
}

static void t092() {
    WatermarkResult r;
    r.status = "NotDetected";
    r.blocksEvaluated = 10;
    std::string j = watermarkDetectJson(r);
    CHECK(has(j, "\"detector\":\"pe-ss-dct-qim-1.0\""));
    CHECK(has(j, "Own test encoder only"));
    CHECK(has(j, "\"limitations\""));
    CHECK(has(j, "z >= 8 Detected"));
}

static void t093() {
    TestJob tj;
    Image img = makeNoise(128, 128, 81);
    WatermarkResult embed;
    CHECK(embedWatermark(img, "k93", 40, tj.ctx, embed).ok());
    CHECK(embed.blocksMarked <= embed.blocksEvaluated);
    CHECK(embed.blocksEvaluated > 0);
    CHECK(embed.blocksSkipped >= 0);
}

static void t094() {
    TestJob tj;
    Image img = makeNoise(64, 64, 91);
    WatermarkResult embed, det;
    CHECK(embedWatermark(img, "k94", 40, tj.ctx, embed).ok());
    CHECK(detectWatermark(img, "k94", 40, tj.ctx, det).ok());
    CHECK(det.blocksEvaluated >= 40);
    CHECK(det.matchRate > 0.95);
    CHECK(det.status == "Detected" || det.status == "Inconclusive");
}

// ---------------------------------------------------------------- T095-T100 restoration

static void t095() {
    TestJob tj;
    Image img = makeGradient(24, 20);
    Image before = img;
    RestoreParams p;
    std::string ops;
    CHECK(restoreImage(img, p, tj.ctx, ops).ok());
    CHECK(ops == "[]");
    CHECK(img.rgba == before.rgba);
}

static void t096() {
    TestJob tj;
    // Sensor-like noise. (Full-range white noise is all edges to a bilateral filter.)
    Rng64 rng(101);
    Image img = makeImage(64, 64, [&](int, int, uint8_t* px) {
        for (int c = 0; c < 3; ++c) px[c] = uint8_t(128 + rng.range(-20, 20));
        px[3] = 255;
    });
    PixelAnalysis before = analyze(img);
    RestoreParams p;
    p.denoise = 60;
    std::string ops;
    CHECK(restoreImage(img, p, tj.ctx, ops).ok());
    PixelAnalysis after = analyze(img);
    CHECK(after.noiseSigma < before.noiseSigma * 0.5);
    CHECK(has(ops, "edge-preserving denoise"));
}

static void t097() {
    TestJob tj;
    Image img = makeImage(24, 24, [](int x, int y, uint8_t* p) {
        p[0] = uint8_t(x * 10);
        p[1] = uint8_t(y * 10);
        p[2] = 128;
        p[3] = uint8_t((x * y) % 256);
    });
    Image before = img;
    RestoreParams p;
    p.denoise = 20;
    p.artifactReduction = 20;
    p.sharpen = 20;
    p.contrast = 10;
    p.saturation = -10;
    std::string ops;
    CHECK(restoreImage(img, p, tj.ctx, ops).ok());
    bool alphaSame = true;
    for (size_t i = 3; i < img.rgba.size(); i += 4) alphaSame = alphaSame && before.rgba[i] == img.rgba[i];
    CHECK(alphaSame);
}

static void t098() {
    TestJob tj;
    Image img = makeGradient(31, 17);
    RestoreParams p;
    p.denoise = 10;
    p.sharpen = 10;
    std::string ops;
    CHECK(restoreImage(img, p, tj.ctx, ops).ok());
    CHECK(img.width == 31 && img.height == 17);
    CHECK(img.valid());
}

static void t099() {
    TestJob tj;
    Image img = makeGradient(32, 32);
    Image before = img;
    RestoreParams p;
    p.contrast = 50;
    p.saturation = 50;
    std::string ops;
    CHECK(restoreImage(img, p, tj.ctx, ops).ok());
    CHECK(img.rgba != before.rgba);
    CHECK(has(ops, "contrast"));
    CHECK(has(ops, "saturation"));
}

static void t100() {
    TestJob tj;
    tj.state->cancelRequested.store(true);
    Image img = makeNoise(64, 64, 5);
    RestoreParams p;
    p.denoise = 30;
    std::string ops;
    Error e = restoreImage(img, p, tj.ctx, ops);
    CHECK(!e.ok());
    CHECK(e.code == "E_CANCELLED");
}

// ---------------------------------------------------------------- runner

struct TestCase {
    const char* name;
    void (*fn)();
};

static const TestCase kTests[] = {
    {"base64 empty input", t001},
    {"base64 1 byte padding", t002},
    {"base64 2 byte padding", t003},
    {"base64 3 byte block", t004},
    {"base64 round-trip", t005},
    {"json scalars", t006},
    {"json nested containers", t007},
    {"json escapes", t008},
    {"json control characters", t009},
    {"json non-finite becomes null", t010},
    {"json integers", t011},
    {"json raw fragment", t012},
    {"json string helpers", t013},
    {"format JPEG magic", t014},
    {"format PNG signature", t015},
    {"format WebP RIFF", t016},
    {"format BMP magic", t017},
    {"format GIF magic", t018},
    {"format AVIF brand", t019},
    {"format HEIF brand", t020},
    {"format unknown bytes", t021},
    {"header PNG RGB", t022},
    {"header PNG RGBA", t023},
    {"header PNG indexed", t024},
    {"header JPEG baseline", t025},
    {"header JPEG progressive", t026},
    {"header WebP VP8X", t027},
    {"header BMP", t028},
    {"header GIF", t029},
    {"decode PNG round-trip", t030},
    {"decode JPEG round-trip", t031},
    {"decode PNG keeps alpha", t032},
    {"decode WebP unsupported", t033},
    {"decode garbage rejected", t034},
    {"decode truncated header", t035},
    {"decode oversized dimensions", t036},
    {"decode non-square", t037},
    {"inspect clean PNG", t038},
    {"inspect PNG eXIf", t039},
    {"inspect PNG iCCP", t040},
    {"inspect PNG XMP text", t041},
    {"inspect PNG C2PA text", t042},
    {"inspect JPEG Exif", t043},
    {"inspect JPEG XMP", t044},
    {"inspect JPEG IPTC", t045},
    {"inspect JPEG ICC", t046},
    {"inspect JPEG Adobe", t047},
    {"inspect JPEG clean note", t048},
    {"inspect unknown container", t049},
    {"inspect truncated prefix", t050},
    {"inspect segment cap", t051},
    {"pixel flat statistics", t052},
    {"pixel gradient statistics", t053},
    {"pixel histogram totals", t054},
    {"pixel alpha coverage opaque", t055},
    {"pixel alpha coverage half", t056},
    {"pixel noise estimate", t057},
    {"pixel edge density", t058},
    {"pixel sharpness", t059},
    {"pixel blockiness", t060},
    {"pixel count", t061},
    {"frequency FFT size", t062},
    {"frequency preview length", t063},
    {"frequency radial spectrum", t064},
    {"frequency DCT DC variance", t065},
    {"frequency high band ratio", t066},
    {"frequency wavelet ratios", t067},
    {"frequency tiny image", t068},
    {"frequency determinism", t069},
    {"quality identical", t070},
    {"quality single pixel diff", t071},
    {"quality PSNR formula", t072},
    {"quality max channel diff", t073},
    {"quality dimension mismatch", t074},
    {"quality invalid buffer", t075},
    {"quality SSIM range", t076},
    {"quality SSIM near one", t077},
    {"quality alpha affects MSE", t078},
    {"quality 1x1 SSIM", t079},
    {"watermark embed too small", t080},
    {"watermark empty key", t081},
    {"watermark detect invalid", t082},
    {"watermark clean control", t083},
    {"watermark marked detected", t084},
    {"watermark wrong key", t085},
    {"watermark zero BER", t086},
    {"watermark fidelity", t087},
    {"watermark alpha untouched", t088},
    {"watermark deterministic", t089},
    {"watermark key separation", t090},
    {"watermark survives JPEG95", t091},
    {"watermark JSON contract", t092},
    {"watermark block accounting", t093},
    {"watermark 64x64 image", t094},
    {"restore no-op", t095},
    {"restore denoise reduces noise", t096},
    {"restore preserves alpha", t097},
    {"restore preserves dimensions", t098},
    {"restore contrast and saturation", t099},
    {"restore cancellation", t100},
};

static_assert(sizeof(kTests) / sizeof(kTests[0]) == 100, "suite must contain exactly 100 tests");

int main(int argc, char** argv) {
    bool verbose = argc > 1 && std::string(argv[1]) == "--verbose";
    int passed = 0, failed = 0;
    for (size_t i = 0; i < sizeof(kTests) / sizeof(kTests[0]); ++i) {
        Ctx ctx;
        g_ctx = &ctx;
        kTests[i].fn();
        g_ctx = nullptr;
        if (ctx.ok()) {
            ++passed;
            if (verbose) std::printf("[%03zu/100] PASS %s\n", i + 1, kTests[i].name);
        } else {
            ++failed;
            std::printf("[%03zu/100] FAIL %s\n", i + 1, kTests[i].name);
            for (size_t k = 0; k < ctx.fails.size() && k < 4; ++k)
                std::printf("        %s\n", ctx.fails[k].c_str());
        }
    }
    std::printf("TESTS 100 PASS %d FAIL %d\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
