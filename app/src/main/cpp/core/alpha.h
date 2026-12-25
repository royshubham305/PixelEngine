#pragma once
#include <cstddef>
#include <cstdint>

namespace pe {

// Android bitmaps store premultiplied color, while pe::Image (and PNG) use
// straight alpha. These convert tightly packed RGBA8 in place.

inline void premultiplyRgba(uint8_t* p, size_t pixels) {
    for (size_t i = 0; i < pixels; ++i, p += 4) {
        const unsigned a = p[3];
        if (a == 255) continue;
        for (int c = 0; c < 3; ++c) p[c] = static_cast<uint8_t>((p[c] * a + 127) / 255);
    }
}

inline void unpremultiplyRgba(uint8_t* p, size_t pixels) {
    for (size_t i = 0; i < pixels; ++i, p += 4) {
        const unsigned a = p[3];
        if (a == 255) continue;
        if (a == 0) {
            p[0] = p[1] = p[2] = 0;
            continue;
        }
        for (int c = 0; c < 3; ++c) {
            const unsigned v = (p[c] * 255u + a / 2) / a;
            p[c] = static_cast<uint8_t>(v > 255 ? 255 : v);
        }
    }
}

}  // namespace pe
