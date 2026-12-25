#pragma once
#include <cstdint>
#include <cstddef>
#include <vector>
#include <string>

namespace pe {

// Canonical in-memory pixel representation: tightly packed 8-bit RGBA,
// row-major, no padding, R at offset 0 (byte order R,G,B,A).
struct Image {
    int width = 0;
    int height = 0;
    std::vector<uint8_t> rgba;

    size_t byteSize() const { return static_cast<size_t>(width) * height * 4u; }
    bool valid() const {
        return width > 0 && height > 0 && rgba.size() == byteSize();
    }
    uint8_t* at(int x, int y) { return &rgba[(static_cast<size_t>(y) * width + x) * 4u]; }
    const uint8_t* at(int x, int y) const { return &rgba[(static_cast<size_t>(y) * width + x) * 4u]; }
};

struct Error {
    std::string code;
    std::string message;
    bool ok() const { return code.empty(); }
    static Error none() { return {}; }
    static Error fail(std::string c, std::string m) { return {std::move(c), std::move(m)}; }
};

constexpr int kMaxDimension = 32768;
constexpr long long kMaxPixels = 64LL * 1000 * 1000;  // hard safety ceiling

inline bool safePixelCount(int w, int h) {
    if (w <= 0 || h <= 0 || w > kMaxDimension || h > kMaxDimension) return false;
    long long px = static_cast<long long>(w) * h;
    return px <= kMaxPixels;
}

inline uint8_t clamp8(int v) {
    return static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
}
inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline int lumaOf(const uint8_t* p) {
    return (54 * p[0] + 183 * p[1] + 19 * p[2]) >> 8;  // Rec.709 approx
}

}  // namespace pe
