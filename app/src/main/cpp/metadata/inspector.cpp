#include "metadata/inspector.h"

#include <cstdio>
#include <cstring>
#include <vector>

#include "core/json.h"
#include "decoder/decoder.h"

namespace pe {
namespace {

bool contains(const uint8_t* d, size_t len, const char* needle, size_t nlen) {
    if (nlen == 0 || len < nlen) return false;
    for (size_t i = 0; i + nlen <= len; ++i) {
        if (d[i] == static_cast<uint8_t>(needle[0]) && std::memcmp(d + i, needle, nlen) == 0)
            return true;
    }
    return false;
}
bool containsStr(const uint8_t* d, size_t len, const char* needle) {
    return contains(d, len, needle, std::strlen(needle));
}

uint32_t be32(const uint8_t* p) {
    return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3];
}
uint32_t le32(const uint8_t* p) {
    return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}

struct Presence {
    bool exif = false;
    bool xmp = false;
    bool iptc = false;
    bool icc = false;
    bool c2pa = false;
    bool adobe = false;
};

struct Segment {
    std::string name;
    long long size = 0;
    int chunks = 1;  // coalesced consecutive IDAT chunks
};

// Chunk/box types come straight from the file. Keep them printable: raw high
// bytes are not valid UTF-8 and would abort JNI's NewStringUTF.
std::string printable(std::string id) {
    for (char& c : id)
        if (c < 0x20 || c > 0x7E) c = '?';
    return id;
}

// Repeated carriers (IDAT, progressive scans, ...) share one entry so the
// segment budget stays informative.
void addMerged(std::vector<Segment>& segs, const std::string& name, long long size) {
    for (auto& s : segs) {
        if (s.name == name) {
            s.size += size;
            s.chunks += 1;
            return;
        }
    }
    segs.push_back({name, size});
}

std::string jpegMarkerName(uint8_t marker) {
    switch (marker) {
        case 0xC4: return "Huffman tables (DHT)";
        case 0xDB: return "Quantization tables (DQT)";
        case 0xDD: return "Restart interval (DRI)";
        case 0xFE: return "Comment (COM)";
        default: {
            char buf[16];
            std::snprintf(buf, sizeof buf, "Marker 0xFF%02X", marker);
            return buf;
        }
    }
}

// True when a Photoshop APP13 payload holds the IPTC-NAA resource (8BIM 0x0404).
// Photoshop also writes APP13 for resources unrelated to IPTC.
bool hasIptcResource(const uint8_t* p, size_t len) {
    for (size_t i = 0; i + 6 <= len; ++i)
        if (std::memcmp(p + i, "8BIM\x04\x04", 6) == 0) return true;
    return false;
}

// Returns the offset of the next real marker inside entropy-coded data,
// skipping stuffed zeros and restart markers; len if there is none.
size_t skipEntropyData(const uint8_t* d, size_t len, size_t i) {
    while (i + 1 < len) {
        const void* hit = std::memchr(d + i, 0xFF, len - i - 1);
        if (!hit) return len;
        i = static_cast<size_t>(static_cast<const uint8_t*>(hit) - d);
        const uint8_t next = d[i + 1];
        if (next == 0x00 || (next >= 0xD0 && next <= 0xD7)) i += 2;
        else if (next == 0xFF) i += 1;
        else return i;
    }
    return len;
}

void inspectJpeg(const uint8_t* d, size_t len, Presence& p, std::vector<Segment>& segs, bool& validEnd,
                 size_t& trailing) {
    size_t i = 2;
    while (i + 2 <= len) {
        if (d[i] != 0xFF) break;
        uint8_t marker = d[i + 1];
        if (marker == 0xFF) { ++i; continue; }
        if (marker == 0xD9) {
            validEnd = true;
            trailing = len - i - 2;
            return;
        }
        if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) { i += 2; continue; }
        if (i + 4 > len) break;
        size_t segLen = (size_t(d[i + 2]) << 8) | d[i + 3];
        if (segLen < 2 || i + 2 + segLen > len) break;
        const uint8_t* payload = d + i + 4;
        size_t plen = segLen - 2;
        const auto size = static_cast<long long>(segLen);
        if (marker == 0xDA) {  // SOS header followed by entropy-coded data
            size_t end = skipEntropyData(d, len, i + 2 + segLen);
            addMerged(segs, "Scan (SOS)", static_cast<long long>(end - i));
            i = end;
            continue;
        }
        if (marker == 0xE1 && plen >= 6 && std::memcmp(payload, "Exif\0\0", 6) == 0) {
            p.exif = true;
            segs.push_back({"APP1 / Exif", size});
        } else if (marker == 0xE1 && containsStr(payload, plen, "http://ns.adobe.com/xap/1.0/")) {
            p.xmp = true;
            if (containsStr(payload, plen, "c2pa")) p.c2pa = true;
            segs.push_back({"APP1 / XMP", size});
        } else if (marker == 0xED && containsStr(payload, plen, "Photoshop 3.0")) {
            const bool iptc = hasIptcResource(payload, plen);
            p.iptc = p.iptc || iptc;
            segs.push_back({iptc ? "APP13 / IPTC" : "APP13 / Photoshop", size});
        } else if (marker == 0xE2 && containsStr(payload, plen, "ICC_PROFILE")) {
            p.icc = true;
            addMerged(segs, "APP2 / ICC profile", size);
        } else if (marker == 0xEE && plen >= 5 && std::memcmp(payload, "Adobe", 5) == 0) {
            p.adobe = true;
            segs.push_back({"APP14 / Adobe", size});
        } else if (marker == 0xEB && containsStr(payload, plen, "c2pa")) {
            // C2PA in JPEG travels in APP11 JUMBF boxes ("jumdc2pa" description).
            p.c2pa = true;
            addMerged(segs, "APP11 / JUMBF (C2PA)", size);
        } else if (marker >= 0xE0 && marker <= 0xEF) {
            addMerged(segs, "APP" + std::to_string(marker - 0xE0), size);
        } else if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
            segs.push_back({"Frame header", size});
        } else {
            addMerged(segs, jpegMarkerName(marker), size);
        }
        i += 2 + segLen;
    }
    // Lenient fallback for damaged segments: accept an EOI near the end.
    const size_t tail = len > 1024 ? 1024 : len;
    if (containsStr(d + (len - tail), tail, "\xFF\xD9")) validEnd = true;
}

void inspectPng(const uint8_t* d, size_t len, Presence& p, std::vector<Segment>& segs, bool& validEnd) {
    size_t i = 8;
    while (i + 12 <= len) {
        uint32_t clen = be32(d + i);
        std::string type(reinterpret_cast<const char*>(d + i + 4), 4);
        if (clen > len - i - 12) {
            if (type == "caBX") {
                p.c2pa = true;
                segs.push_back({"C2PA / JUMBF (caBX, truncated)",
                                static_cast<long long>(len - i)});
            } else {
                segs.push_back({printable(type) + " (truncated)", static_cast<long long>(len - i)});
            }
            break;
        }
        if (type == "IDAT") {
            // Large PNGs split pixel data into many 64 KiB IDAT chunks; merge
            // consecutive ones so the fixed segment budget stays informative.
            if (!segs.empty() && segs.back().name == "IDAT") {
                segs.back().size += static_cast<long long>(clen);
                segs.back().chunks += 1;
            } else {
                segs.push_back({"IDAT", static_cast<long long>(clen)});
            }
        } else if (type == "caBX") {
            // The PNG C2PA chunk carries a JUMBF box ("caBX").
            p.c2pa = true;
            segs.push_back({"C2PA / JUMBF (caBX)", static_cast<long long>(clen)});
        } else {
            segs.push_back({printable(type), static_cast<long long>(clen)});
        }
        const uint8_t* dataP = d + i + 8;
        if (type == "eXIf") p.exif = true;
        if (type == "iCCP") p.icc = true;
        if (type == "iTXt" || type == "tEXt" || type == "zTXt") {
            // XMP and C2PA are distinct manifests: detect them independently so a
            // C2PA label is never reported as an XMP packet.
            if (containsStr(dataP, clen, "XML:com.adobe.xmp")) p.xmp = true;
        }
        // Never scan pixel data: four arbitrary bytes do match by chance.
        if (type != "IDAT" && type != "fdAT" && containsStr(dataP, clen, "c2pa")) p.c2pa = true;
        if (type == "IEND") { validEnd = true; break; }
        i += 12 + clen;
    }
}

void inspectWebp(const uint8_t* d, size_t len, Presence& p, std::vector<Segment>& segs, bool& validEnd) {
    validEnd = len >= 12 && size_t(le32(d + 4)) + 8 <= len;  // RIFF payload is complete
    size_t i = 12;
    while (i + 8 <= len) {
        std::string id(reinterpret_cast<const char*>(d + i), 4);
        uint32_t size = le32(d + i + 4);
        if (id == "C2PA") {
            p.c2pa = true;
            segs.push_back({"C2PA / JUMBF", static_cast<long long>(size)});
        } else {
            segs.push_back({printable(id), static_cast<long long>(size)});
        }
        if (id == "EXIF") p.exif = true;
        if (id == "ICCP") p.icc = true;
        if (id == "XMP ") p.xmp = true;
        if (i + 8 + size > len) break;
        if (id == "XMP " && containsStr(d + i + 8, size, "c2pa")) p.c2pa = true;
        i += 8 + size_t(size) + (size & 1u);
    }
}

// HEIF/AVIF: list top-level boxes and look for item types inside `meta`.
void inspectBmff(const uint8_t* d, size_t len, Presence& p, std::vector<Segment>& segs, bool& validEnd) {
    for (const BmffBox& box : bmffBoxes(d, len)) {
        addMerged(segs, printable(box.type), static_cast<long long>(box.size));
        validEnd = box.size <= len - box.offset;
        const uint8_t* b = d + box.offset;
        const size_t n = validEnd ? box.size : len - box.offset;
        if (box.type == "meta") {
            if (containsStr(b, n, "Exif")) p.exif = true;
            if (containsStr(b, n, "application/rdf+xml")) p.xmp = true;
            if (containsStr(b, n, "colrprof") || containsStr(b, n, "colrrICC")) p.icc = true;
        }
        if ((box.type == "meta" || box.type == "uuid" || box.type == "jumb") && containsStr(b, n, "c2pa")) {
            p.c2pa = true;
        }
    }
}

}  // namespace

std::string inspectBinary(const uint8_t* data, size_t len, const std::string& fileName,
                          bool truncatedPrefix) {
    HeaderInfo hdr = parseHeader(data, len);
    Format fmt = hdr.format;
    Presence presence;
    std::vector<Segment> segments;
    bool validEnd = false;
    size_t trailing = 0;
    if (fmt == Format::Jpeg) inspectJpeg(data, len, presence, segments, validEnd, trailing);
    else if (fmt == Format::Png) inspectPng(data, len, presence, segments, validEnd);
    else if (fmt == Format::WebP) inspectWebp(data, len, presence, segments, validEnd);
    else if (fmt == Format::Heif || fmt == Format::Avif) inspectBmff(data, len, presence, segments, validEnd);
    else if (containsStr(data, len, "c2pa.claim") || containsStr(data, len, "urn:c2pa") ||
             containsStr(data, len, "jumdc2pa")) {
        presence.c2pa = true;  // no container walk available: distinctive strings only
    }
    const bool walked = !segments.empty();

    bool dimsValid = hdr.width > 0 && hdr.height > 0 && safePixelCount(hdr.width, hdr.height);
    bool headerValid = fmt != Format::Unknown && dimsValid;
    if (walked) {
        if (!truncatedPrefix && !validEnd) headerValid = false;
    }

    Json j;
    j.beginObject();
    j.field("fileName", fileName);
    j.field("format", formatName(fmt));
    j.field("mime", mimeType(fmt));
    j.field("fileSize", static_cast<long long>(len));
    j.field("width", hdr.width);
    j.field("height", hdr.height);
    j.field("hasAlpha", hdr.hasAlpha);
    j.field("progressive", hdr.progressive);
    j.field("truncatedPrefix", truncatedPrefix);
    j.field("detail", hdr.detail);
    j.field("structurallyValid", headerValid);

    j.key("segments");
    j.beginArray();
    size_t emitted = 0;
    for (const auto& s : segments) {
        if (emitted++ >= 48) break;
        std::string name = s.name;
        if (s.chunks > 1) name += " (" + std::to_string(s.chunks) + " chunks)";
        j.beginObject();
        j.field("name", name);
        j.field("bytes", s.size);
        j.endObject();
    }
    j.endArray();

    j.key("metadataPresence");
    j.beginObject();
    j.field("exif", presence.exif);
    j.field("xmp", presence.xmp);
    j.field("iptc", presence.iptc);
    j.field("iccProfile", presence.icc);
    j.field("c2pa", presence.c2pa);
    j.field("adobeMarker", presence.adobe);
    j.endObject();

    j.key("notes");
    j.beginArray();
    if (fmt == Format::Unknown) j.value("Unrecognized container; no structural inspection available.");
    if (fmt != Format::Unknown && !dimsValid) j.value("Declared dimensions failed safety validation.");
    if (truncatedPrefix) j.value("Only a bounded prefix of the file was inspected (large file).");
    if (trailing > 0) {
        j.value(std::to_string(trailing) +
                " bytes follow the end of the image (common for motion photos and embedded previews).");
    }
    if (presence.c2pa) j.value("C2PA-related bytes found. No signature verification is bundled; status is Unsupported.");
    if (!presence.exif && !presence.xmp) j.value("No EXIF/XMP container found. Absence of metadata does not imply absence of AI origin.");
    j.endArray();
    j.endObject();
    return j.str();
}

}  // namespace pe
