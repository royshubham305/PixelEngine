#include "watermark_research/watermark.h"

#include <cmath>
#include <cstdint>
#include <vector>

#include "core/json.h"

namespace pe {
namespace {

struct Rng {
    uint64_t state;
    explicit Rng(uint64_t seed) : state(seed ? seed : 0x9E3779B97F4A7C15ULL) {}
    uint64_t next() {
        uint64_t z = (state += 0x9E3779B97F4A7C15ULL);
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ULL;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBULL;
        return z ^ (z >> 31);
    }
    double uniform() { return double(next() >> 11) * (1.0 / 9007199254740992.0); }
};

uint64_t fnv1a(const std::string& s) {
    uint64_t h = 1469598103934665603ULL;
    for (unsigned char c : s) {
        h ^= c;
        h *= 1099511628211ULL;
    }
    return h;
}

uint64_t seedFor(const std::string& key) {
    return fnv1a(key + "|pixelengine|wm-v1");
}

struct BlockPlan {
    bool use = false;
    int u = 1, v = 1;
    int bit = 0;
};

// Deterministic per-block plan. Selection depends only on the key and block
// coordinates, never on embedding decisions, so encoder and detector stay in
// sync even if some blocks are rejected by the activity gate.
constexpr int kPositions[][2] = {
    {1, 1}, {1, 2}, {2, 1}, {2, 2}, {1, 3}, {3, 1}, {2, 3},
    {3, 2}, {1, 4}, {4, 1}, {3, 3}, {2, 4}, {4, 2}, {2, 5}, {5, 2},
};
constexpr int kPositionCount = int(sizeof(kPositions) / sizeof(kPositions[0]));

std::vector<BlockPlan> makePlan(int w, int h, const std::string& key) {
    int bw = w / 8, bh = h / 8;
    std::vector<BlockPlan> plan(static_cast<size_t>(bw) * bh);
    Rng rng(seedFor(key));
    for (size_t i = 0; i < plan.size(); ++i) {
        bool use = rng.uniform() < 0.90;
        int pos = int(rng.next() % kPositionCount);
        int bit = int(rng.next() & 1u);
        plan[i].use = use;
        plan[i].u = kPositions[pos][0];
        plan[i].v = kPositions[pos][1];
        plan[i].bit = bit;
    }
    return plan;
}

struct Basis {
    double c[8][8];
    Basis() {
        for (int u = 0; u < 8; ++u)
            for (int x = 0; x < 8; ++x)
                c[u][x] = std::cos((2 * x + 1) * u * M_PI / 16.0) *
                          (u == 0 ? std::sqrt(1.0 / 8.0) : std::sqrt(2.0 / 8.0));
    }
};

const Basis& basis() {
    static Basis b;
    return b;
}

void blockStats(const Image& img, int bx, int by, double& mean, double& stddev) {
    double sum = 0, sqSum = 0;
    for (int y = 0; y < 8; ++y) {
        for (int x = 0; x < 8; ++x) {
            int l = lumaOf(img.at(bx * 8 + x, by * 8 + y));
            sum += l;
            sqSum += double(l) * l;
        }
    }
    mean = sum / 64.0;
    double var = sqSum / 64.0 - mean * mean;
    stddev = var > 0 ? std::sqrt(var) : 0.0;
}

// Shared encoder/detector gate. Excludes flat blocks (no coefficient to
// modulate) and near-black / near-white blocks where rounding and clamping
// make the lattice unreliable. Both sides evaluate the same predicate, so
// block counts stay in sync without relying on embed decisions.
bool blockQualifies(double mean, double stddev) {
    return stddev >= 2.0 && mean >= 24.0 && mean <= 231.0;
}

double coefficient(const Image& img, int bx, int by, int u, int v) {
    const Basis& b = basis();
    double s = 0;
    for (int y = 0; y < 8; ++y) {
        for (int x = 0; x < 8; ++x) {
            double l = lumaOf(img.at(bx * 8 + x, by * 8 + y));
            s += l * b.c[u][x] * b.c[v][y];
        }
    }
    return s;
}

double quantStep(int strength) {
    int s = strength < 1 ? 1 : (strength > 100 ? 100 : strength);
    return 6.0 + s * 0.30;  // 6.3 .. 36
}

int latticeBit(double c, double q) {
    double t = c / q;
    double frac0 = std::fabs(t - std::round(t));                 // distance to 0-class
    double t1 = t - 0.5;
    double frac1 = std::fabs(t1 - std::round(t1));               // distance to 0.5-class
    return frac1 < frac0 ? 1 : 0;
}

void applyWatermark(Image& img, const std::string& key, int strength, const JobContext& job,
                    WatermarkResult& out) {
    const Basis& b = basis();
    const double q = quantStep(strength);
    auto plan = makePlan(img.width, img.height, key);
    int bw = img.width / 8;
    int bh = img.height / 8;
    long long evaluated = 0, marked = 0, skipped = 0;
    for (int by = 0; by < bh; ++by) {
        if ((by & 15) == 0) {
            job.report("watermark_embed", by, bh);
            if (job.cancelled()) return;
        }
        for (int bx = 0; bx < bw; ++bx) {
            size_t idx = static_cast<size_t>(by) * bw + bx;
            const BlockPlan& p = plan[idx];
            ++evaluated;
            if (!p.use) continue;
            double mean = 0, stddev = 0;
            blockStats(img, bx, by, mean, stddev);
            if (!blockQualifies(mean, stddev)) {  // activity + luma range gate
                ++skipped;
                continue;
            }
            double c = coefficient(img, bx, by, p.u, p.v);
            double t = c / q;
            double target = (std::round(t - p.bit * 0.5) + p.bit * 0.5) * q;
            double delta = target - c;
            if (std::fabs(delta) < 1e-9) { ++marked; continue; }
            // Adding delta * basis changes the luma by a small bounded amount.
            for (int y = 0; y < 8; ++y) {
                for (int x = 0; x < 8; ++x) {
                    double addD = delta * b.c[p.u][x] * b.c[p.v][y];
                    uint8_t* px = img.at(bx * 8 + x, by * 8 + y);
                    int ni = int(std::lround(px[0] + addD));
                    int nj = int(std::lround(px[1] + addD));
                    int nk = int(std::lround(px[2] + addD));
                    px[0] = clamp8(ni);
                    px[1] = clamp8(nj);
                    px[2] = clamp8(nk);
                }
            }
            ++marked;
        }
    }
    out.embedded = true;
    out.blocksEvaluated = evaluated;
    out.blocksMarked = marked;
    out.blocksSkipped = skipped;
    out.strength = strength;
    out.keyHash = std::to_string(seedFor(key) & 0xFFFFFFFFULL);
    job.report("watermark_embed", bh, bh);
}

}  // namespace

Error embedWatermark(Image& img, const std::string& key, int strength, const JobContext& job,
                     WatermarkResult& out) {
    if (!img.valid()) return Error::fail("E_BUFFER", "Invalid RGBA buffer");
    if (img.width < 64 || img.height < 64) {
        return Error::fail("E_TOO_SMALL", "Image must be at least 64x64 for the research encoder");
    }
    if (key.empty()) return Error::fail("E_KEY", "Research key must not be empty");
    applyWatermark(img, key, strength, job, out);
    if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
    return Error::none();
}

Error detectWatermark(const Image& img, const std::string& key, int strength, const JobContext& job,
                      WatermarkResult& out) {
    if (!img.valid()) return Error::fail("E_BUFFER", "Invalid RGBA buffer");
    if (img.width < 64 || img.height < 64) {
        return Error::fail("E_TOO_SMALL", "Image too small for the research detector");
    }
    if (key.empty()) return Error::fail("E_KEY", "Research key must not be empty");
    const double q = quantStep(strength);  // must match the encoder lattice step
    auto plan = makePlan(img.width, img.height, key);
    int bw = img.width / 8;
    int bh = img.height / 8;

    long long n = 0, matches = 0, skipped = 0;
    for (int by = 0; by < bh; ++by) {
        if ((by & 15) == 0) {
            job.report("watermark_detect", by, bh);
            if (job.cancelled()) return Error::fail("E_CANCELLED", "Job cancelled");
        }
        for (int bx = 0; bx < bw; ++bx) {
            const BlockPlan& p = plan[static_cast<size_t>(by) * bw + bx];
            if (!p.use) continue;
            double mean = 0, stddev = 0;
            blockStats(img, bx, by, mean, stddev);
            if (!blockQualifies(mean, stddev)) {
                ++skipped;
                continue;
            }
            double c = coefficient(img, bx, by, p.u, p.v);
            int bit = latticeBit(c, q);
            ++n;
            if (bit == p.bit) ++matches;
        }
    }
    out.blocksEvaluated = n;
    out.blocksSkipped = skipped;
    out.strength = strength;
    if (n < 32) {
        out.status = "Inconclusive";
        out.confidence = 0;
        return Error::none();
    }
    double rate = double(matches) / double(n);
    double z = (double(matches) - n * 0.5) / std::sqrt(n * 0.25);
    out.matchRate = rate;
    out.zScore = z;
    out.ber = 1.0 - rate;
    out.confidence = clampf(float((z - 4.0) / 10.0), 0.f, 1.f);
    out.keyHash = std::to_string(seedFor(key) & 0xFFFFFFFFULL);
    if (z >= 8.0) out.status = "Detected";
    else if (z >= 5.0) out.status = "Inconclusive";
    else out.status = "NotDetected";
    job.report("watermark_detect", bh, bh);
    return Error::none();
}

std::string watermarkDetectJson(const WatermarkResult& r) {
    Json j;
    j.beginObject();
    j.field("detector", kDetectorVersion);
    j.field("detectorScope", "Own test encoder only (QIM, key-selected DCT coefficient).");
    j.field("status", r.status);
    j.field("blocksEvaluated", r.blocksEvaluated);
    j.field("blocksSkipped", r.blocksSkipped);
    j.field("matchRate", r.matchRate);
    j.field("ber", r.ber);
    j.field("zScore", r.zScore);
    j.field("confidence", r.confidence);
    j.field("keyHash", r.keyHash);
    j.field("calibration", "z >= 8 Detected, 5 <= z < 8 Inconclusive, z < 5 NotDetected (one-sided, key-conditioned).");
    j.field("limitations", "No proprietary detector access. Results do not extend to SynthID or third-party systems; absence of our signal says nothing about AI origin.");
    j.endObject();
    return j.str();
}

std::string watermarkEmbedJson(const WatermarkResult& r, const WatermarkResult& after) {
    Json j;
    j.beginObject();
    j.field("detector", kDetectorVersion);
    j.field("embedded", r.embedded);
    j.field("strength", r.strength);
    j.field("blocksEvaluated", r.blocksEvaluated);
    j.field("blocksMarked", r.blocksMarked);
    j.field("blocksSkipped", r.blocksSkipped);
    j.field("keyHash", r.keyHash);
    j.fieldRaw("detectAfterEmbed", watermarkDetectJson(after));
    std::string note =
        "Editing and recompression may alter the signal. This is research tooling, not a removal product.";
    if (r.blocksMarked == 0) {
        note += " No blocks qualified for embedding (image too flat, too small or near the luma extremes).";
    }
    j.field("note", note);
    j.endObject();
    return j.str();
}

}  // namespace pe
