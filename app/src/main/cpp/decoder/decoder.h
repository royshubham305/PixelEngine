#pragma once
#include <cstdint>
#include <string>
#include <vector>

#include "core/image.h"

namespace pe {

enum class Format {
    Unknown,
    Jpeg,
    Png,
    WebP,
    Avif,
    Gif,
    Bmp,
    Heif,
};

const char* formatName(Format f);
const char* mimeType(Format f);

Format identifyFormat(const uint8_t* data, size_t len);

struct HeaderInfo {
    Format format = Format::Unknown;
    int width = 0;
    int height = 0;
    bool hasAlpha = false;
    bool progressive = false;
    std::string detail;
};

// Validates headers and extracts dimensions without decoding pixel data.
HeaderInfo parseHeader(const uint8_t* data, size_t len);

// Decodes JPEG/PNG (baseline set supported by stb_image) into RGBA.
// WebP/AVIF/HEIF are reported as unsupported by the native decoder; the
// Android layer decodes them with platform codecs and feeds RGBA buffers in.
Error decodeImage(const uint8_t* data, size_t len, Image& out);

}  // namespace pe
