package com.pixelengine.engine

import com.pixelengine.domain.AnalysisReport
import com.pixelengine.domain.BinaryInspection
import com.pixelengine.domain.ChannelStats
import com.pixelengine.domain.DctMetrics
import com.pixelengine.domain.DetectionResult
import com.pixelengine.domain.EmbedResult
import com.pixelengine.domain.FrequencyMetrics
import com.pixelengine.domain.MetadataPresence
import com.pixelengine.domain.PixelMetrics
import com.pixelengine.domain.QualityMetrics
import com.pixelengine.domain.SegmentInfo
import com.pixelengine.domain.WaveletMetrics
import org.json.JSONArray
import org.json.JSONObject

/** Parsing helpers for the versioned JSON report schema (schema v1). */
object EngineJson {

    fun errorCode(json: String): String? = runCatching {
        val o = JSONObject(json)
        if (o.has("errorCode")) o.getString("errorCode") else null
    }.getOrNull()

    fun errorMessage(json: String): String = runCatching {
        JSONObject(json).optString("errorMessage", "Native engine error")
    }.getOrDefault("Native engine error")

    fun parseInspection(json: String): BinaryInspection {
        val o = JSONObject(json)
        val presence = o.getJSONObject("metadataPresence")
        val segments = mutableListOf<SegmentInfo>()
        val segs = o.optJSONArray("segments") ?: JSONArray()
        for (i in 0 until segs.length()) {
            val s = segs.getJSONObject(i)
            segments += SegmentInfo(s.optString("name"), s.optLong("bytes"))
        }
        val notes = mutableListOf<String>()
        val notesArr = o.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until notesArr.length()) notes += notesArr.getString(i)
        return BinaryInspection(
            fileName = o.optString("fileName"),
            format = o.optString("format", "Unknown"),
            mime = o.optString("mime", "application/octet-stream"),
            fileSize = o.optLong("fileSize"),
            width = o.optInt("width"),
            height = o.optInt("height"),
            hasAlpha = o.optBoolean("hasAlpha"),
            progressive = o.optBoolean("progressive"),
            truncatedPrefix = o.optBoolean("truncatedPrefix"),
            structurallyValid = o.optBoolean("structurallyValid"),
            detail = o.optString("detail"),
            segments = segments,
            presence = MetadataPresence(
                exif = presence.optBoolean("exif"),
                xmp = presence.optBoolean("xmp"),
                iptc = presence.optBoolean("iptc"),
                iccProfile = presence.optBoolean("iccProfile"),
                c2pa = presence.optBoolean("c2pa"),
                adobeMarker = presence.optBoolean("adobeMarker")
            ),
            notes = notes
        )
    }

    fun parseAnalysis(json: String): AnalysisReport {
        val o = JSONObject(json)
        val dims = o.getJSONObject("dimensions")
        val metrics = o.getJSONObject("analysisMetrics")
        val pixel = metrics.getJSONObject("pixel")
        val freq = metrics.getJSONObject("frequency")

        fun hist(obj: JSONObject, key: String): LongArray {
            val arr = obj.getJSONObject("histograms").getJSONArray(key)
            return LongArray(arr.length()) { arr.getLong(it) }
        }
        fun stats(obj: JSONObject, key: String): ChannelStats {
            val s = obj.getJSONObject("channelStats").getJSONObject(key)
            return ChannelStats(
                mean = s.optDouble("mean"),
                stdDev = s.optDouble("stdDev"),
                min = s.optInt("min"),
                max = s.optInt("max"),
                entropy = s.optDouble("entropy")
            )
        }
        val pixelMetrics = PixelMetrics(
            histR = hist(pixel, "r"),
            histG = hist(pixel, "g"),
            histB = hist(pixel, "b"),
            histLuma = hist(pixel, "luma"),
            r = stats(pixel, "r"),
            g = stats(pixel, "g"),
            b = stats(pixel, "b"),
            luma = stats(pixel, "luma"),
            alphaCoverage = pixel.optDouble("alphaCoverage", 1.0),
            noiseSigma = pixel.optDouble("noiseSigma"),
            edgeDensity = pixel.optDouble("edgeDensity"),
            sharpness = pixel.optDouble("sharpness"),
            blockiness = pixel.optDouble("blockiness"),
            pixels = pixel.optLong("pixels")
        )

        val radial = mutableListOf<Double>()
        val radialArr = freq.optJSONArray("radial") ?: JSONArray()
        for (i in 0 until radialArr.length()) radial += radialArr.getDouble(i)
        val dct = freq.optJSONObject("dct") ?: JSONObject()
        val dwt = freq.optJSONObject("wavelet") ?: JSONObject()
        val frequency = FrequencyMetrics(
            fftSize = freq.optInt("fftSize"),
            samplingNote = freq.optString("samplingNote"),
            previewWidth = freq.optInt("previewWidth"),
            previewHeight = freq.optInt("previewHeight"),
            previewBase64 = freq.optString("previewBase64"),
            radial = radial,
            dct = DctMetrics(
                blocks = dct.optInt("blocks"),
                midFrequencyRatio = dct.optDouble("midFrequencyRatio"),
                highFrequencyRatio = dct.optDouble("highFrequencyRatio"),
                dcVariance = dct.optDouble("dcVariance")
            ),
            wavelet = WaveletMetrics(
                level1DetailRatio = dwt.optDouble("level1DetailRatio"),
                level2DetailRatio = dwt.optDouble("level2DetailRatio"),
                level3DetailRatio = dwt.optDouble("level3DetailRatio")
            )
        )

        val warnings = mutableListOf<String>()
        val warnArr = o.optJSONArray("warnings") ?: JSONArray()
        for (i in 0 until warnArr.length()) warnings += warnArr.getString(i)

        return AnalysisReport(
            engineVersion = o.optString("engineVersion"),
            reportSchema = o.optInt("reportSchema", 1),
            jobId = o.optString("jobId"),
            width = dims.optInt("width"),
            height = dims.optInt("height"),
            colorSpace = o.optString("colorSpace"),
            pixel = pixelMetrics,
            frequency = frequency,
            warnings = warnings
        )
    }

    fun parseDetection(json: String): DetectionResult = runCatching {
        val o = JSONObject(json)
        DetectionResult(
            detector = o.optString("detector"),
            detectorScope = o.optString("detectorScope"),
            status = o.optString("status", "Inconclusive"),
            blocksEvaluated = o.optLong("blocksEvaluated"),
            blocksSkipped = o.optLong("blocksSkipped"),
            matchRate = o.optDouble("matchRate"),
            ber = o.optDouble("ber"),
            zScore = o.optDouble("zScore"),
            confidence = o.optDouble("confidence"),
            keyHash = o.optString("keyHash"),
            calibration = o.optString("calibration"),
            limitations = o.optString("limitations")
        )
    }.getOrElse {
        DetectionResult("", "", "Error", 0, 0, 0.0, 0.0, 0.0, 0.0, "", "", it.message ?: "")
    }

    fun parseEmbed(json: String): EmbedResult? = runCatching {
        val o = JSONObject(json)
        val after = o.optJSONObject("detectAfterEmbed")
        EmbedResult(
            detector = o.optString("detector"),
            embedded = o.optBoolean("embedded"),
            strength = o.optInt("strength"),
            blocksEvaluated = o.optLong("blocksEvaluated"),
            blocksMarked = o.optLong("blocksMarked"),
            keyHash = o.optString("keyHash"),
            detectAfterEmbed = after?.let { parseDetection(it.toString()) },
            note = o.optString("note")
        )
    }.getOrNull()

    fun parseQuality(json: String): QualityMetrics {
        val o = JSONObject(json)
        return QualityMetrics(
            mse = o.optDouble("mse"),
            psnr = o.optDouble("psnr"),
            psnrInfinite = o.optBoolean("psnrInfinite"),
            ssim = o.optDouble("ssim"),
            maxAbsDiff = o.optInt("maxAbsDiff"),
            identical = o.optBoolean("identical"),
            width = o.optInt("width"),
            height = o.optInt("height"),
            note = o.optString("note")
        )
    }
}
