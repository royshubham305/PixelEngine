#include "encoder/encoder.h"

#include <cstring>

#define STB_IMAGE_WRITE_IMPLEMENTATION
#define STBI_WRITE_NO_STDIO
#include "stb_image_write.h"

namespace pe {
namespace {

void appendBytes(void* context, void* data, int size) {
    auto* out = static_cast<std::vector<uint8_t>*>(context);
    const uint8_t* p = static_cast<const uint8_t*>(data);
    out->insert(out->end(), p, p + size);
}

}  // namespace

Error encodeImage(const Image& img, const std::string& format, int quality,
                  uint8_t bgR, uint8_t bgG, uint8_t bgB, std::vector<uint8_t>& out) {
    if (!img.valid()) return Error::fail("E_BUFFER", "Invalid RGBA buffer");
    out.clear();
    if (format == "PNG") {
        int rc = stbi_write_png_to_func(appendBytes, &out, img.width, img.height, 4,
                                        img.rgba.data(), img.width * 4);
        if (rc == 0) return Error::fail("E_ENCODE", "PNG encoder failed");
        return Error::none();
    }
    if (format == "JPEG" || format == "JPG") {
        std::vector<uint8_t> rgb(static_cast<size_t>(img.width) * img.height * 3);
        for (size_t i = 0; i < static_cast<size_t>(img.width) * img.height; ++i) {
            const uint8_t* p = &img.rgba[i * 4];
            uint8_t a = p[3];
            rgb[i * 3 + 0] = uint8_t((p[0] * a + bgR * (255 - a)) / 255);
            rgb[i * 3 + 1] = uint8_t((p[1] * a + bgG * (255 - a)) / 255);
            rgb[i * 3 + 2] = uint8_t((p[2] * a + bgB * (255 - a)) / 255);
        }
        int q = quality < 1 ? 90 : (quality > 100 ? 100 : quality);
        int rc = stbi_write_jpg_to_func(appendBytes, &out, img.width, img.height, 3,
                                        rgb.data(), q);
        if (rc == 0) return Error::fail("E_ENCODE", "JPEG encoder failed");
        return Error::none();
    }
    return Error::fail("E_ENCODER_UNSUPPORTED",
                       "Native encoder supports PNG and JPEG; use the platform WebP encoder");
}

}  // namespace pe
