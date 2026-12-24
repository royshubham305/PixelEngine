#pragma once
#include <cstdint>
#include <string>
#include <vector>

#include "core/image.h"

namespace pe {

// Encodes RGB(A) pixels. PNG keeps alpha; JPEG requires an opaque composite
// color (transparent pixels are composited before encoding). WebP encoding is
// delegated to the Android platform encoder, which reports Unsupported here.
Error encodeImage(const Image& img, const std::string& format, int quality,
                  uint8_t bgR, uint8_t bgG, uint8_t bgB, std::vector<uint8_t>& out);

}  // namespace pe
