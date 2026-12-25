package com.pixelengine.domain

import android.graphics.Bitmap
import android.net.Uri
import java.nio.ByteBuffer

enum class JobStage(val label: String) {
    IDLE("Idle"),
    DECODING("Decoding image"),
    INSPECTING("Inspecting metadata"),
    PIXEL_ANALYSIS("Pixel analysis"),
    FREQUENCY_ANALYSIS("Frequency analysis"),
    RESTORING("Applying restoration"),
    QUALITY("Verifying quality"),
    ENCODING("Encoding export"),
    DONE("Complete"),
    CANCELLED("Cancelled"),
    FAILED("Failed")
}

enum class AnalysisStatus(val label: String) {
    VALID("Valid"),
    PRESENT("Present"),
    NOT_FOUND("Not Found"),
    UNSUPPORTED("Unsupported"),
    INCONCLUSIVE("Inconclusive"),
    ERROR("Error")
}

data class StageProgress(
    val stage: JobStage = JobStage.IDLE,
    val stageFraction: Float = 0f,
    val overallFraction: Float = 0f,
    val elapsedMs: Long = 0L,
    val active: Boolean = false,
    val jobId: String? = null
)

data class SessionInfo(
    val displayName: String,
    val uriString: String,
    val sizeBytes: Long,
    val format: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val orientation: String,
    val colorSpace: String,
    val exifOrientationApplied: Boolean
)

data class SegmentInfo(val name: String, val bytes: Long)

data class MetadataPresence(
    val exif: Boolean = false,
    val xmp: Boolean = false,
    val iptc: Boolean = false,
    val iccProfile: Boolean = false,
    val c2pa: Boolean = false,
    val adobeMarker: Boolean = false
)

data class BinaryInspection(
    val fileName: String,
    val format: String,
    val mime: String,
    val fileSize: Long,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val progressive: Boolean,
    val truncatedPrefix: Boolean,
    val structurallyValid: Boolean,
    val detail: String,
    val segments: List<SegmentInfo>,
    val presence: MetadataPresence,
    val notes: List<String>
)

data class ExifSummary(
    val present: Boolean,
    val values: Map<String, String>,
    val gpsPresent: Boolean,
    val deviceIdentifiersPresent: Boolean
)

data class ChannelStats(
    val mean: Double,
    val stdDev: Double,
    val min: Int,
    val max: Int,
    val entropy: Double
)

data class PixelMetrics(
    val histR: LongArray,
    val histG: LongArray,
    val histB: LongArray,
    val histLuma: LongArray,
    val r: ChannelStats,
    val g: ChannelStats,
    val b: ChannelStats,
    val luma: ChannelStats,
    val alphaCoverage: Double,
    val noiseSigma: Double,
    val edgeDensity: Double,
    val sharpness: Double,
    val blockiness: Double,
    val pixels: Long
)

data class DctMetrics(val blocks: Int, val midFrequencyRatio: Double, val highFrequencyRatio: Double, val dcVariance: Double)
data class WaveletMetrics(val level1DetailRatio: Double, val level2DetailRatio: Double, val level3DetailRatio: Double)

data class FrequencyMetrics(
    val fftSize: Int,
    val samplingNote: String,
    val previewWidth: Int,
    val previewHeight: Int,
    val previewBase64: String,
    val radial: List<Double>,
    val dct: DctMetrics,
    val wavelet: WaveletMetrics
)

data class AnalysisReport(
    val engineVersion: String,
    val reportSchema: Int,
    val jobId: String,
    val width: Int,
    val height: Int,
    val colorSpace: String,
    val pixel: PixelMetrics,
    val frequency: FrequencyMetrics,
    val warnings: List<String>
)

data class DetectionResult(
    val detector: String,
    val detectorScope: String,
    val status: String,
    val blocksEvaluated: Long,
    val blocksSkipped: Long,
    val matchRate: Double,
    val ber: Double,
    val zScore: Double,
    val confidence: Double,
    val keyHash: String,
    val calibration: String,
    val limitations: String
)

data class EmbedResult(
    val detector: String,
    val embedded: Boolean,
    val strength: Int,
    val blocksEvaluated: Long,
    val blocksMarked: Long,
    val keyHash: String,
    val detectAfterEmbed: DetectionResult?,
    val note: String
)

data class QualityMetrics(
    val mse: Double,
    val psnr: Double,
    val psnrInfinite: Boolean,
    val ssim: Double,
    val maxAbsDiff: Int,
    val identical: Boolean,
    val width: Int,
    val height: Int,
    val note: String
)

data class RestoreSettings(
    val denoise: Int = 0,
    val sharpen: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val artifactReduction: Int = 0
) {
    val isNoOp: Boolean
        get() = denoise == 0 && sharpen == 0 && contrast == 0 && saturation == 0 && artifactReduction == 0
    fun toJson(): String = """{"denoise":$denoise,"sharpen":$sharpen,"contrast":$contrast,"saturation":$saturation,"artifactReduction":$artifactReduction}"""
}

enum class ExportFormat(val label: String, val mime: String, val extension: String, val nativeEncodable: Boolean) {
    KEEP("Keep source format", "", "", true),
    PNG("PNG", "image/png", "png", true),
    JPEG("JPEG", "image/jpeg", "jpg", true),
    WEBP("WebP", "image/webp", "webp", false)
}

data class ExportSettings(
    val format: ExportFormat = ExportFormat.KEEP,
    val jpegQuality: Int = 95,
    /** Color behind transparent pixels when exporting to JPEG. */
    val backgroundColor: Int = 0xFFFFFFFF.toInt()
)

/** Resolves "keep source format" against the detected container; PNG is the lossless fallback. */
fun resolveExportFormat(requested: ExportFormat, sourceFormat: String?): ExportFormat = when {
    requested != ExportFormat.KEEP -> requested
    sourceFormat.equals("JPEG", ignoreCase = true) || sourceFormat.equals("JPG", ignoreCase = true) -> ExportFormat.JPEG
    sourceFormat.equals("WebP", ignoreCase = true) -> ExportFormat.WEBP
    else -> ExportFormat.PNG
}

data class AnalysisRow(
    val label: String,
    val status: AnalysisStatus,
    val detail: String,
    val details: List<Pair<String, String>> = emptyList(),
    val isExperimental: Boolean = false
)

data class HistoryEntry(
    val id: String,
    val timestamp: Long,
    val displayName: String,
    val format: String,
    val width: Int,
    val height: Int,
    val provenanceStatus: String,
    val ssim: Double?,
    val psnr: Double?,
    val thumbFile: String?,
    val outputUri: String?,
    val note: String
)

data class LoadedImage(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val format: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val orientationLabel: String,
    val colorSpace: String,
    /** Display copy, downscaled for large images. Never used as a pixel source. */
    val bitmap: Bitmap,
    /** Full-resolution straight-alpha RGBA8 pixels. */
    val buffer: ByteBuffer,
    val exifOrientationApplied: Boolean
)

data class ImagePreview(
    val bitmap: Bitmap,
    val width: Int,
    val height: Int
)

enum class BatchState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

enum class CleanState { SCANNING, READY, CLEANING, DONE, FAILED }

/** Plain-language list of the non-pixel information found in a file. */
fun describeHiddenInfo(inspection: BinaryInspection, exif: ExifSummary): List<String> = buildList {
    val presence = inspection.presence
    if (presence.c2pa) add("Content Credentials (C2PA), used for AI labels")
    if (exif.gpsPresent) add("GPS location")
    val camera = listOfNotNull(exif.values["Camera make"], exif.values["Camera model"])
    if (camera.isNotEmpty()) add("Camera: ${camera.joinToString(" ")}")
    exif.values["Software"]?.let { add("Software: $it") }
    exif.values["Captured"]?.let { add("Date taken: $it") }
    if (exif.present || presence.exif) add("EXIF data")
    if (presence.xmp) add("XMP data")
    if (presence.iptc) add("IPTC data")
    // PNG text chunks often hold generator prompts; JPEG has comments.
    val textCarriers = listOf("tEXt", "iTXt", "zTXt", "Comment (COM)")
    if (inspection.segments.any { s -> textCarriers.any { s.name.startsWith(it) } }) add("Embedded text or comments")
}
