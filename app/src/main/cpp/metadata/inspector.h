#pragma once
#include <cstddef>
#include <cstdint>
#include <string>

namespace pe {

// Structural inspection of the encoded byte stream. Does not decode pixels.
// Produces a JSON object with container structure, metadata presence flags and
// explicit cautions. Caller may pass a truncated prefix for very large files.
std::string inspectBinary(const uint8_t* data, size_t len, const std::string& fileName,
                          bool truncatedPrefix);

}  // namespace pe
