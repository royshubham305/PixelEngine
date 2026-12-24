#include "metadata/inspector.h"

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

void inspectJpeg(const uint8_t* d, size_t len, Presence& p, std::vector<Segment>& segs, bool& validEnd) {
    size_t i = 2;
    while (i + 4 <= len) {
        if (d[i] != 0xFF) break;
        uint8_t marker = d[i + 1];
        if (marker == 0xFF) { ++i; continue; }
        if (marker == 0xD9) { validEnd = true; break; }
        if (marker == 0xDA) {  // SOS: entropy-coded data begins; stop structural walk
            segs.push_back({"Scan (SOS)", static_cast<long long>(len - i)});
            break;
        }
        if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) { i += 2; continue; }
        if (i + 4 > len) break;
        size_t segLen = (size_t(d[i + 2]) << 8) | d[i + 3];
        if (segLen < 2 || i + 2 + segLen > len) break;
        const uint8_t* payload = d + i + 4;
        size_t plen = segLen - 2;
        if (marker == 0xE1 && plen >= 6 && std::memcmp(payload, "Exif\0\0", 6) == 0) {
            p.exif = true;
            segs.push_back({"APP1 / Exif", static_cast<long long>(segLen)});
        } else if (marker == 0xE1 && containsStr(payload, plen, "http://ns.adobe.com/xap/1.0/")) {
            p.xmp = true;
            segs.push_back({"APP1 / XMP", static_cast<long long>(segLen)});
        } else if (marker == 0xED && containsStr(payload, plen, "Photoshop 3.0")) {
            p.iptc = true;
            segs.push_back({"APP13 / IPTC", static_cast<long long>(segLen)});
        } else if (marker == 0xE2 && containsStr(payload, plen, "ICC_PROFILE")) {
            p.icc = true;
            segs.push_back({"APP2 / ICC profile", static_cast<long long>(segLen)});
        } else if (marker == 0xEE) {
            p.adobe = true;
            segs.push_back({"APP14 / Adobe", static_cast<long long>(segLen)});
        } else if (marker == 0xEB && containsStr(payload, plen, "jumdc2pa")) {
            // C2PA in JPEG travels in an APP11 JUMBF box whose description box
            // starts with "jumdc2pa".
            p.c2pa = true;
            segs.push_back({"APP11 / JUMBF (C2PA)", static_cast<long long>(segLen)});
        } else if (marker >= 0xE0 && marker <= 0xEF) {
            segs.push_back({"APP" + std::to_string(marker - 0xE0), static_cast<long long>(segLen)});
        } else if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
            segs.push_back({"Frame header", static_cast<long long>(segLen)});
        } else {
            segs.push_back({"Marker 0xFF" + std::to_string(marker), static_cast<long long>(segLen)});
        }
        i += 2 + segLen;
    }
    if (containsStr(d + (len > 1024 ? len - 1024 : 0), len > 1024 ? 1024 : len, "\xFF\xD9"))
        validEnd = true;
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
                segs.push_back({type + " (truncated)", static_cast<long long>(len - i)});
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
            segs.push_back({type, static_cast<long long>(clen)});
        }
        const uint8_t* dataP = d + i + 8;
        if (type == "eXIf") p.exif = true;
        if (type == "iCCP") p.icc = true;
        if (type == "iTXt" || type == "tEXt" || type == "zTXt") {
            // XMP and C2PA are distinct manifests: detect them independently so a
            // C2PA label is never reported as an XMP packet.
            if (containsStr(dataP, clen, "XML:com.adobe.xmp")) p.xmp = true;
        }
        if (containsStr(dataP, clen, "c2pa")) p.c2pa = true;
        if (type == "IEND") { validEnd = true; break; }
        i += 12 + clen;
    }
}

void inspectWebp(const uint8_t* d, size_t len, Presence& p, std::vector<Segment>& segs) {
    size_t i = 12;
    while (i + 8 <= len) {
        std::string id(reinterpret_cast<const char*>(d + i), 4);
        uint32_t size = le32(d + i + 4);
        if (id == "C2PA") {
            p.c2pa = true;
            segs.push_back({"C2PA / JUMBF", static_cast<long long>(size)});
        } else {
            segs.push_back({id, static_cast<long long>(size)});
        }
        if (id == "EXIF") p.exif = true;
        if (id == "ICCP") p.icc = true;
        if (id == "XMP ") p.xmp = true;
        if (i + 8 + size > len) break;
        i += 8 + size + (size & 1u);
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
    if (fmt == Format::Jpeg) inspectJpeg(data, len, presence, segments, validEnd);
    else if (fmt == Format::Png) inspectPng(data, len, presence, segments, validEnd);
    else if (fmt == Format::WebP) inspectWebp(data, len, presence, segments);

    if (containsStr(data, len, "c2pa.claim") || containsStr(data, len, "urn:c2pa") ||
        containsStr(data, len, "c2pa")) {
        presence.c2pa = true;
    }

    bool dimsValid = hdr.width > 0 && hdr.height > 0 && safePixelCount(hdr.width, hdr.height);
    bool headerValid = fmt != Format::Unknown && dimsValid;
    if (fmt == Format::Jpeg || fmt == Format::Png) {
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
    if (presence.c2pa) j.value("C2PA-related bytes found. No signature verification is bundled; status is Unsupported.");
    if (!presence.exif && !presence.xmp) j.value("No EXIF/XMP container found. Absence of metadata does not imply absence of AI origin.");
    j.endArray();
    j.endObject();
    return j.str();
}

}  // namespace pe
