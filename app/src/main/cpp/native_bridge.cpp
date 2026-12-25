#include <jni.h>

#include <algorithm>
#include <cstring>
#include <functional>
#include <memory>
#include <new>
#include <string>
#include <vector>

#include "core/alpha.h"
#include "core/image.h"
#include "core/job.h"
#include "core/json.h"
#include "core/version.h"
#include "decoder/decoder.h"
#include "encoder/encoder.h"
#include "frequency_analysis/frequency_analysis.h"
#include "metadata/inspector.h"
#include "pixel_analysis/pixel_analysis.h"
#include "quality/quality.h"
#include "restoration/restoration.h"
#include "watermark_research/watermark.h"

namespace {

using pe::kEngineVersion;

std::string toStd(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

jstring toJString(JNIEnv* env, const std::string& s) {
    return env->NewStringUTF(s.c_str());
}

std::string errorJson(const std::string& code, const std::string& message) {
    pe::Json j;
    j.beginObject();
    j.field("errorCode", code);
    j.field("errorMessage", message);
    j.endObject();
    return j.str();
}

void throwJavaError(JNIEnv* env, const std::string& message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) {
        env->ThrowNew(cls, message.c_str());
        env->DeleteLocalRef(cls);
    }
}

struct ProgressBridge {
    JNIEnv* env = nullptr;
    jobject obj = nullptr;
    jmethodID method = nullptr;

    bool valid() const { return env && obj && method; }

    void call(const std::string& stage, long long done, long long total) {
        if (!valid()) return;
        jstring js = env->NewStringUTF(stage.c_str());
        env->CallVoidMethod(obj, method, js, static_cast<jlong>(done), static_cast<jlong>(total));
        env->DeleteLocalRef(js);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
};

std::function<void(const std::string&, long long, long long)> makeProgress(JNIEnv* env, jobject cb,
                                                                          ProgressBridge& holder) {
    if (cb) {
        jclass cls = env->GetObjectClass(cb);
        holder.env = env;
        holder.obj = cb;
        holder.method = env->GetMethodID(cls, "onProgress", "(Ljava/lang/String;JJ)V");
        env->DeleteLocalRef(cls);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            holder.method = nullptr;
        }
    }
    if (!holder.valid()) return {};
    return [&holder](const std::string& s, long long d, long long t) { holder.call(s, d, t); };
}

bool bufferToImage(JNIEnv* env, jobject buffer, jint w, jint h, pe::Image& img, std::string& err) {
    if (!pe::safePixelCount(w, h)) {
        err = "Image dimensions rejected by safety limits";
        return false;
    }
    auto* addr = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    jlong cap = env->GetDirectBufferCapacity(buffer);
    if (!addr || cap < 0) {
        err = "Pixel buffer must be a direct ByteBuffer";
        return false;
    }
    size_t need = static_cast<size_t>(w) * h * 4u;
    if (static_cast<size_t>(cap) < need) {
        err = "Pixel buffer smaller than declared dimensions";
        return false;
    }
    // Allocation failure must surface as an error, not unwind through JNI.
    try {
        img.rgba.assign(addr, addr + need);
    } catch (const std::bad_alloc&) {
        err = "Not enough memory for a working copy of this image";
        return false;
    }
    img.width = w;
    img.height = h;
    return true;
}

void imageToBuffer(JNIEnv* env, jobject buffer, const pe::Image& img) {
    auto* addr = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (!addr) return;
    jlong cap = env->GetDirectBufferCapacity(buffer);
    size_t need = img.byteSize();
    if (cap < 0 || static_cast<size_t>(cap) < need) return;
    std::memcpy(addr, img.rgba.data(), need);
}

jbyteArray vectorToJava(JNIEnv* env, const std::vector<uint8_t>& data) {
    auto arr = env->NewByteArray(static_cast<jsize>(data.size()));
    if (!arr) return nullptr;
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(data.size()),
                            reinterpret_cast<const jbyte*>(data.data()));
    return arr;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeVersion(JNIEnv* env, jobject) {
    std::string v = std::string("PixelEngine ") + kEngineVersion;
    return toJString(env, v);
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeSelfTest(JNIEnv* env, jobject) {
    // Allocates a small synthetic image and runs the core pipeline end to end.
    // 128x128 gives enough 8x8 blocks for a conclusive detector score.
    constexpr int n = 128;
    pe::Image img;
    img.width = n;
    img.height = n;
    img.rgba.assign(size_t(n) * n * 4, 0);
    for (int y = 0; y < n; ++y) {
        for (int x = 0; x < n; ++x) {
            uint8_t* p = img.at(x, y);
            p[0] = uint8_t(x * 2);
            p[1] = uint8_t(y * 2);
            p[2] = uint8_t(x + y);
            p[3] = 255;
        }
    }
    auto state = std::make_shared<pe::JobState>();
    pe::JobContext job("selftest", state, {});
    pe::PixelAnalysis pa;
    pe::Error e = pe::analyzePixels(img, job, pa);
    if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
    pe::FrequencyAnalysis fa;
    e = pe::computeFrequency(img, job, fa);
    if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
    pe::WatermarkResult wr, wr2;
    e = pe::embedWatermark(img, "selftest-key", 40, job, wr);
    if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
    e = pe::detectWatermark(img, "selftest-key", 40, job, wr2);
    if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
    pe::QualityMetrics qm;
    e = pe::compareImages(img, img, qm);
    if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
    if (wr2.status != "Detected" || !qm.identical) {
        return toJString(env, errorJson("E_SELFTEST", "Engine self-test produced unexpected results"));
    }

    pe::Json j;
    j.beginObject();
    j.field("engineVersion", kEngineVersion);
    j.field("status", "ok");
    j.field("detectorAfterEmbed", wr2.status);
    j.field("zScore", wr2.zScore);
    j.field("histogramBins", 256);
    j.field("fftSize", fa.fftN);
    j.endObject();
    return toJString(env, j.str());
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeInspect(JNIEnv* env, jobject,
                                                                                jbyteArray bytes,
                                                                                jstring name,
                                                                                jboolean truncated) {
    if (!bytes) return toJString(env, errorJson("E_INPUT", "No file bytes supplied"));
    jsize len = env->GetArrayLength(bytes);
    try {
        std::vector<uint8_t> buf(static_cast<size_t>(len));
        env->GetByteArrayRegion(bytes, 0, len, reinterpret_cast<jbyte*>(buf.data()));
        std::string json = pe::inspectBinary(buf.data(), buf.size(), toStd(env, name), truncated == JNI_TRUE);
        return toJString(env, json);
    } catch (const std::exception& e) {
        return toJString(env, errorJson("E_INTERNAL", e.what()));
    }
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeAnalyze(
    JNIEnv* env, jobject, jobject buffer, jint w, jint h, jstring jobId, jobject progressObj) {
    pe::Image img;
    std::string err;
    if (!bufferToImage(env, buffer, w, h, img, err)) return toJString(env, errorJson("E_BUFFER", err));
    ProgressBridge pb;
    auto state = pe::JobRegistry::create(toStd(env, jobId));
    pe::JobContext job(toStd(env, jobId), state, makeProgress(env, progressObj, pb));
    try {
        pe::PixelAnalysis pa;
        pe::Error e = pe::analyzePixels(img, job, pa);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
        pe::FrequencyAnalysis fa;
        e = pe::computeFrequency(img, job, fa);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));

        pe::Json j;
        j.beginObject();
        j.field("engineVersion", kEngineVersion);
        j.field("reportSchema", 1);
        j.field("jobId", toStd(env, jobId));
        j.key("dimensions");
        j.beginObject();
        j.field("width", w);
        j.field("height", h);
        j.endObject();
        j.field("colorSpace", "sRGB 8-bit RGBA (decoded by platform; ICC applied where supported)");
        std::string metrics = "{\"pixel\":" + pe::pixelAnalysisJson(pa) +
                              ",\"frequency\":" + pe::frequencyAnalysisJson(fa) + "}";
        j.fieldRaw("analysisMetrics", metrics);
        j.endObject();
        return toJString(env, j.str());
    } catch (const std::exception& e) {
        return toJString(env, errorJson("E_INTERNAL", e.what()));
    }
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeDetect(
    JNIEnv* env, jobject, jobject buffer, jint w, jint h, jstring key, jint strength, jstring jobId,
    jobject progressObj) {
    pe::Image img;
    std::string err;
    if (!bufferToImage(env, buffer, w, h, img, err)) return toJString(env, errorJson("E_BUFFER", err));
    ProgressBridge pb;
    auto state = pe::JobRegistry::create(toStd(env, jobId));
    pe::JobContext job(toStd(env, jobId), state, makeProgress(env, progressObj, pb));
    try {
        pe::WatermarkResult r;
        pe::Error e = pe::detectWatermark(img, toStd(env, key), strength, job, r);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
        return toJString(env, pe::watermarkDetectJson(r));
    } catch (const std::exception& e) {
        return toJString(env, errorJson("E_INTERNAL", e.what()));
    }
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeEmbed(
    JNIEnv* env, jobject, jobject buffer, jint w, jint h, jstring key, jint strength, jstring jobId,
    jobject progressObj) {
    pe::Image img;
    std::string err;
    if (!bufferToImage(env, buffer, w, h, img, err)) return toJString(env, errorJson("E_BUFFER", err));
    ProgressBridge pb;
    auto state = pe::JobRegistry::create(toStd(env, jobId));
    pe::JobContext job(toStd(env, jobId), state, makeProgress(env, progressObj, pb));
    try {
        pe::WatermarkResult r, after;
        pe::Error e = pe::embedWatermark(img, toStd(env, key), strength, job, r);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
        e = pe::detectWatermark(img, toStd(env, key), strength, job, after);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
        imageToBuffer(env, buffer, img);
        return toJString(env, pe::watermarkEmbedJson(r, after));
    } catch (const std::exception& e) {
        return toJString(env, errorJson("E_INTERNAL", e.what()));
    }
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeRestore(
    JNIEnv* env, jobject, jobject buffer, jint w, jint h, jstring paramsJson, jstring jobId,
    jobject progressObj) {
    pe::Image img;
    std::string err;
    if (!bufferToImage(env, buffer, w, h, img, err)) return toJString(env, errorJson("E_BUFFER", err));
    ProgressBridge pb;
    auto state = pe::JobRegistry::create(toStd(env, jobId));
    pe::JobContext job(toStd(env, jobId), state, makeProgress(env, progressObj, pb));
    try {
        pe::RestoreParams p = pe::restoreParamsFromJson(toStd(env, paramsJson));
        std::string ops;
        pe::Error e = pe::restoreImage(img, p, job, ops);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
        imageToBuffer(env, buffer, img);
        pe::Json j;
        j.beginObject();
        j.field("engineVersion", kEngineVersion);
        j.fieldRaw("operationsApplied", ops);
        j.field("dimensionsPreserved", true);
        j.field("note", "Ordinary restoration only; no claim of removing any watermark signal.");
        j.endObject();
        return toJString(env, j.str());
    } catch (const std::exception& e) {
        return toJString(env, errorJson("E_INTERNAL", e.what()));
    }
}

JNIEXPORT jstring JNICALL Java_com_pixelengine_engine_NativeEngine_nativeCompare(
    JNIEnv* env, jobject, jobject bufA, jobject bufB, jint w, jint h) {
    pe::Image a, b;
    std::string err;
    if (!bufferToImage(env, bufA, w, h, a, err)) return toJString(env, errorJson("E_BUFFER", err));
    if (!bufferToImage(env, bufB, w, h, b, err)) return toJString(env, errorJson("E_BUFFER", err));
    try {
        pe::QualityMetrics q;
        pe::Error e = pe::compareImages(a, b, q);
        if (!e.ok()) return toJString(env, errorJson(e.code, e.message));
        return toJString(env, pe::qualityJson(q));
    } catch (const std::exception& e) {
        return toJString(env, errorJson("E_INTERNAL", e.what()));
    }
}

JNIEXPORT jbyteArray JNICALL Java_com_pixelengine_engine_NativeEngine_nativeEncode(
    JNIEnv* env, jobject, jobject buffer, jint w, jint h, jstring format, jint quality,
    jint bgArgb) {
    pe::Image img;
    std::string err;
    if (!bufferToImage(env, buffer, w, h, img, err)) {
        throwJavaError(env, "E_BUFFER: " + err);
        return nullptr;
    }
    try {
        uint8_t r = uint8_t((bgArgb >> 16) & 0xFF);
        uint8_t g = uint8_t((bgArgb >> 8) & 0xFF);
        uint8_t b = uint8_t(bgArgb & 0xFF);
        std::vector<uint8_t> out;
        pe::Error e = pe::encodeImage(img, toStd(env, format), quality, r, g, b, out);
        if (!e.ok()) {
            throwJavaError(env, e.code + ": " + e.message);
            return nullptr;
        }
        return vectorToJava(env, out);
    } catch (const std::exception& e) {
        throwJavaError(env, std::string("E_INTERNAL: ") + e.what());
        return nullptr;
    }
}

JNIEXPORT jboolean JNICALL Java_com_pixelengine_engine_NativeEngine_nativeConvertAlpha(
    JNIEnv* env, jobject, jobject buffer, jint w, jint h, jboolean premultiply) {
    if (!buffer || !pe::safePixelCount(w, h)) return JNI_FALSE;
    auto* addr = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    const jlong cap = env->GetDirectBufferCapacity(buffer);
    const size_t pixels = static_cast<size_t>(w) * h;
    if (!addr || cap < 0 || static_cast<size_t>(cap) < pixels * 4u) return JNI_FALSE;
    if (premultiply == JNI_TRUE) pe::premultiplyRgba(addr, pixels);
    else pe::unpremultiplyRgba(addr, pixels);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_com_pixelengine_engine_NativeEngine_nativeAbort(JNIEnv* env, jobject,
                                                                                jstring jobId) {
    return pe::JobRegistry::cancel(toStd(env, jobId)) ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
