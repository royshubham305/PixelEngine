#include "decoder/decoder.h"

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <limits>

#define STB_IMAGE_IMPLEMENTATION
#define STBI_NO_STDIO
#define STBI_NO_PSD
#define STBI_NO_PIC
#define STBI_NO_PNM
#define STBI_NO_TGA
#define STBI_NO_HDR
#define STBI_ONLY_JPEG
#define STBI_ONLY_PNG
#define STBI_ONLY_BMP
#include "stb_image.h"

namespace pe {
namespace {

uint32_t be32(const uint8_t* p) {
    return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3];
}
uint32_t le32(const uint8_t* p) {
    return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}
uint16_t le16(const uint8_t* p) { return uint16_t(p[0] | (p[1] << 8)); }

bool isJpegSof(uint8_t marker) {
    switch (marker) {
        case 0xC0: case 0xC1: case 0xC2: case 0xC3:
        case 0xC5: case 0xC6: case 0xC7:
        case 0xC9: case 0xCA: case 0xCB:
        case 0xCD: case 0xCE: case 0xCF:
            return true;
        default:
            return false;
    }
}

void parseJpeg(const uint8_t* d, size_t len, HeaderInfo& info) {
    if (len < 4 || d[0] != 0xFF || d[1] != 0xD8) return;
    size_t i = 2;
    while (i + 4 <= len) {
        if (d[i] != 0xFF) break;
        uint8_t marker = d[i + 1];
        if (marker == 0xFF) { i++; continue; }
        if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
            i += 2;
            continue;
        }
        if (marker == 0xD9) break;
        size_t segLen = (size_t(d[i + 2]) << 8) | d[i + 3];
        if (segLen < 2 || i + 2 + segLen > len) break;
        if (isJpegSof(marker) && segLen >= 8) {
            info.height = (d[i + 5] << 8) | d[i + 6];
            info.width = (d[i + 7] << 8) | d[i + 8];
            info.progressive = marker == 0xC2;
            uint8_t comps = d[i + 9];
            info.hasAlpha = false;
            info.detail = comps == 1 ? "1 component (grayscale)"
                          : comps == 3 ? "3 components (YCbCr)"
                          : comps == 4 ? "4 components (CMYK/YCCK)" : "multi-component";
            return;
        }
        i += 2 + segLen;
    }
}

void parsePng(const uint8_t* d, size_t len, HeaderInfo& info) {
    static const uint8_t sig[8] = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    if (len < 33 || std::memcmp(d, sig, 8) != 0) return;
    info.width = static_cast<int>(be32(d + 16));
    info.height = static_cast<int>(be32(d + 20));
    uint8_t bitDepth = d[24];
    uint8_t colorType = d[25];
    info.hasAlpha = colorType == 4 || colorType == 6;
    info.detail = "bit depth " + std::to_string(bitDepth) +
                  (colorType == 0 ? ", grayscale" :
                   colorType == 2 ? ", RGB" :
                   colorType == 3 ? ", indexed" :
                   colorType == 4 ? ", grayscale+alpha" :
                   colorType == 6 ? ", RGBA" : ", unknown color type");
}

void parseWebp(const uint8_t* d, size_t len, HeaderInfo& info) {
    if (len < 16) return;
    char fourcc[5] = {char(d[12]), char(d[13]), char(d[14]), char(d[15]), 0};
    if (std::strcmp(fourcc, "VP8X") == 0 && len >= 30) {
        uint32_t w = uint32_t(d[24]) | (uint32_t(d[25]) << 8) | (uint32_t(d[26]) << 16);
        uint32_t h = uint32_t(d[27]) | (uint32_t(d[28]) << 8) | (uint32_t(d[29]) << 16);
        info.width = static_cast<int>(w + 1);
        info.height = static_cast<int>(h + 1);
        info.hasAlpha = (d[20] & 0x10) != 0;
        info.detail = "extended WebP (VP8X)";
    } else if (std::strcmp(fourcc, "VP8L") == 0 && len >= 25) {
        uint32_t bits = le32(d + 21);
        info.width = static_cast<int>((bits & 0x3FFF) + 1);
        info.height = static_cast<int>(((bits >> 14) & 0x3FFF) + 1);
        info.hasAlpha = ((bits >> 28) & 1) != 0;
        info.detail = "lossless WebP (VP8L)";
    } else if (std::strcmp(fourcc, "VP8 ") == 0 && len >= 30) {
        info.width = int(le16(d + 26) & 0x3FFF);
        info.height = int(le16(d + 28) & 0x3FFF);
        info.detail = "lossy WebP (VP8)";
    }
}

// Dimensions come from the largest ImageSpatialExtents ("ispe") property: tiles
// and thumbnails carry smaller ones. Pre-rotation, like a JPEG frame header.
void parseBmff(const uint8_t* d, size_t len, HeaderInfo& info) {
    for (const BmffBox& box : bmffBoxes(d, len)) {
        if (box.type != "meta") continue;
        const uint8_t* p = d + box.offset;
        const size_t n = std::min(box.size, len - box.offset);
        long long best = 0;
        for (size_t i = 0; i + 16 <= n; ++i) {
            if (std::memcmp(p + i, "ispe", 4) != 0) continue;
            uint32_t w = be32(p + i + 8), h = be32(p + i + 12);
            if (w == 0 || h == 0 || w > 65535 || h > 65535) continue;
            if (1LL * w * h > best) {
                best = 1LL * w * h;
                info.width = int(w);
                info.height = int(h);
            }
        }
        info.detail = info.format == Format::Avif ? "AV1 still image (ISO-BMFF)"
                                                  : "HEVC still image (ISO-BMFF)";
        return;
    }
}

std::string ftpy(const uint8_t* d, size_t len) {
    // Major brand sits immediately after the 4-byte box type ("ftyp").
    if (len < 12) return "";
    return std::string(reinterpret_cast<const char*>(d + 8), 4);
}

}  // namespace

std::vector<BmffBox> bmffBoxes(const uint8_t* d, size_t len) {
    std::vector<BmffBox> out;
    size_t i = 0;
    while (i + 8 <= len && out.size() < 64) {
        uint64_t size = be32(d + i);
        if (size == 1) {
            if (i + 16 > len) break;
            size = (uint64_t(be32(d + i + 8)) << 32) | be32(d + i + 12);
        } else if (size == 0) {
            size = len - i;  // extends to end of file
        }
        if (size < 8) break;
        out.push_back({std::string(reinterpret_cast<const char*>(d + i + 4), 4), i, size_t(size)});
        if (size > len - i) break;
        i += size_t(size);
    }
    return out;
}

const char* formatName(Format f) {
    switch (f) {
        case Format::Jpeg: return "JPEG";
        case Format::Png: return "PNG";
        case Format::WebP: return "WebP";
        case Format::Avif: return "AVIF";
        case Format::Gif: return "GIF";
        case Format::Bmp: return "BMP";
        case Format::Heif: return "HEIF";
        default: return "Unknown";
    }
}

const char* mimeType(Format f) {
    switch (f) {
        case Format::Jpeg: return "image/jpeg";
        case Format::Png: return "image/png";
        case Format::WebP: return "image/webp";
        case Format::Avif: return "image/avif";
        case Format::Gif: return "image/gif";
        case Format::Bmp: return "image/bmp";
        case Format::Heif: return "image/heif";
        default: return "application/octet-stream";
    }
}

Format identifyFormat(const uint8_t* d, size_t len) {
    if (!d || len < 12) return Format::Unknown;
    if (d[0] == 0xFF && d[1] == 0xD8 && d[2] == 0xFF) return Format::Jpeg;
    static const uint8_t pngSig[8] = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    if (std::memcmp(d, pngSig, 8) == 0) return Format::Png;
    if (std::memcmp(d, "RIFF", 4) == 0 && std::memcmp(d + 8, "WEBP", 4) == 0) return Format::WebP;
    if (std::memcmp(d, "BM", 2) == 0) return Format::Bmp;
    if (std::memcmp(d, "GIF8", 4) == 0) return Format::Gif;
    // ISO BMFF: ....ftyp<brand>
    if (std::memcmp(d + 4, "ftyp", 4) == 0) {
        std::string brand = ftpy(d, len);
        if (brand == "avif" || brand == "avis") return Format::Avif;
        if (brand == "heic" || brand == "heix" || brand == "heim" || brand == "heis" ||
            brand == "hevc" || brand == "hevx") return Format::Heif;
        if (brand == "mif1" || brand == "msf1") {
            // Generic HEIF major brand: the codec is named in the compatible brands.
            size_t box = std::min<size_t>(be32(d), len);
            for (size_t i = 16; i + 4 <= box; i += 4) {
                if (std::memcmp(d + i, "avif", 4) == 0) return Format::Avif;
            }
            return Format::Heif;
        }
    }
    return Format::Unknown;
}

HeaderInfo parseHeader(const uint8_t* d, size_t len) {
    HeaderInfo info;
    info.format = identifyFormat(d, len);
    switch (info.format) {
        case Format::Jpeg: parseJpeg(d, len, info); break;
        case Format::Png: parsePng(d, len, info); break;
        case Format::WebP: parseWebp(d, len, info); break;
        case Format::Bmp:
            if (len >= 26) {
                info.width = static_cast<int>(le32(d + 18));
                // Negative height marks a top-down bitmap.
                info.height = std::abs(static_cast<int>(le32(d + 22)));
                info.detail = "BMP header";
            }
            break;
        case Format::Gif:
            if (len >= 10) {
                info.width = d[6] | (d[7] << 8);
                info.height = d[8] | (d[9] << 8);
                info.detail = "GIF logical screen";
            }
            break;
        case Format::Avif:
        case Format::Heif: parseBmff(d, len, info); break;
        default: break;
    }
    return info;
}

Error decodeImage(const uint8_t* data, size_t len, Image& out) {
    Format f = identifyFormat(data, len);
    if (f == Format::Unknown) return Error::fail("E_FORMAT", "Unrecognized image container");
    if (f != Format::Jpeg && f != Format::Png && f != Format::Bmp) {
        return Error::fail("E_CODEC_UNSUPPORTED",
                           std::string("Native decoder does not support ") + formatName(f) +
                               "; platform codec path required");
    }
    // stb_image takes an int length; refuse inputs that would truncate.
    if (len > size_t(std::numeric_limits<int>::max())) {
        return Error::fail("E_MEMORY", "Encoded file is too large for the native decoder");
    }
    int w = 0, h = 0, comp = 0;
    if (!stbi_info_from_memory(data, static_cast<int>(len), &w, &h, &comp)) {
        return Error::fail("E_DECODE", "Corrupt or truncated image header");
    }
    if (!safePixelCount(w, h)) return Error::fail("E_DIMENSIONS", "Image dimensions rejected by safety limits");
    int reqComp = 4;
    stbi_uc* pixels = stbi_load_from_memory(data, static_cast<int>(len), &w, &h, &comp, reqComp);
    if (!pixels) return Error::fail("E_DECODE", "Pixel decode failed (corrupt or unsupported bitstream)");
    out.width = w;
    out.height = h;
    out.rgba.assign(pixels, pixels + static_cast<size_t>(w) * h * 4u);
    stbi_image_free(pixels);
    return Error::none();
}

}  // namespace pe
