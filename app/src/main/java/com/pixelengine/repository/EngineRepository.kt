package com.pixelengine.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.pixelengine.domain.AnalysisReport
import com.pixelengine.domain.BinaryInspection
import com.pixelengine.domain.DetectionResult
import com.pixelengine.domain.EmbedResult
import com.pixelengine.domain.ExifSummary
import com.pixelengine.domain.LoadedImage
import com.pixelengine.domain.QualityMetrics
import com.pixelengine.domain.RestoreSettings
import com.pixelengine.engine.EngineException
import com.pixelengine.engine.EngineJson
import com.pixelengine.engine.NativeEngine
import com.pixelengine.engine.NativeProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.roundToInt

private const val MAX_PREVIEW_SIDE = 2048

/** Display size for an image: aspect preserved, long side capped, never upscaled. */
internal fun previewSize(width: Int, height: Int, maxSide: Int = MAX_PREVIEW_SIDE): Pair<Int, Int> {
    val long = maxOf(width, height)
    if (long <= maxSide) return width to height
    val scale = maxSide.toDouble() / long
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

/**
 * Bridges Android lifecycle/URI concerns to the native engine. Coordinates
 * decoding with platform codecs (orientation, ICC, WebP/AVIF) while all
 * mathematical processing happens in C++.
 */
class EngineRepository(private val context: Context) {

    private val inspectPrefixLimit = 16 * 1024 * 1024

    fun copyBuffer(source: ByteBuffer): ByteBuffer {
        val dup = source.duplicate()
        dup.position(0)
        val copy = ByteBuffer.allocateDirect(dup.remaining())
        copy.put(dup)
        copy.position(0)
        return copy
    }

    /** Full-resolution straight-alpha pixels, whatever alpha form the bitmap uses. */
    fun bufferFromBitmap(bitmap: Bitmap): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(bitmap.width * bitmap.height * 4)
        bitmap.copyPixelsToBuffer(buffer)
        buffer.position(0)
        if (bitmap.hasAlpha() && bitmap.isPremultiplied) convertAlpha(buffer, bitmap.width, bitmap.height, false)
        return buffer
    }

    /** Full-resolution bitmap from engine pixels, premultiplied as Android expects. */
    fun bitmapFromBuffer(buffer: ByteBuffer, width: Int, height: Int, hasAlpha: Boolean): Bitmap {
        val source = if (hasAlpha) copyBuffer(buffer).also { convertAlpha(it, width, height, true) }
        else buffer.duplicate().apply { position(0) }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(source)
        bitmap.setHasAlpha(hasAlpha)
        return bitmap
    }

    /**
     * Display copy of engine pixels. Canvas refuses bitmaps above ~100 MB, so drawing a
     * full-resolution 25+ MP image would crash the UI.
     */
    fun previewFromBuffer(buffer: ByteBuffer, width: Int, height: Int, hasAlpha: Boolean): Bitmap =
        scaleForDisplay(bitmapFromBuffer(buffer, width, height, hasAlpha))

    private fun scaleForDisplay(full: Bitmap): Bitmap {
        val (w, h) = previewSize(full.width, full.height)
        if (w == full.width && h == full.height) return full
        val scaled = Bitmap.createScaledBitmap(full, w, h, true)
        if (scaled !== full) full.recycle()
        return scaled
    }

    private fun convertAlpha(buffer: ByteBuffer, width: Int, height: Int, premultiply: Boolean) {
        if (!NativeEngine.isAvailable) {
            throw EngineException("E_NATIVE", NativeEngine.loadError ?: "Native engine unavailable")
        }
        if (!NativeEngine.nativeConvertAlpha(buffer, width, height, premultiply)) {
            throw EngineException("E_BUFFER", "Alpha conversion failed")
        }
    }

    // ---------------------------------------------------------------- metadata

    fun fileMeta(uri: Uri): Triple<String, Long, String> {
        var name = uri.lastPathSegment ?: "image"
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val ni = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !cursor.isNull(ni)) name = cursor.getString(ni)
                    if (si >= 0 && !cursor.isNull(si)) size = cursor.getLong(si)
                }
            }
        }
        val mime = context.contentResolver.getType(uri) ?: guessMime(name)
        return Triple(name, size, mime)
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "avif" -> "image/avif"
        "heic", "heif" -> "image/heif"
        else -> "image/*"
    }

    private fun formatFromMime(mime: String, name: String): String = when {
        mime == "image/jpeg" || mime == "image/jpg" -> "JPEG"
        mime == "image/png" -> "PNG"
        mime == "image/webp" -> "WebP"
        mime == "image/avif" -> "AVIF"
        mime == "image/heif" || mime == "image/heic" -> "HEIF"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "JPEG"
        name.endsWith(".png", true) -> "PNG"
        name.endsWith(".webp", true) -> "WebP"
        else -> mime.substringAfter('/').uppercase()
    }

    suspend fun inspect(uri: Uri, name: String): BinaryInspection = withContext(Dispatchers.IO) {
        val bytes = readPrefix(uri, inspectPrefixLimit)
            ?: throw EngineException("E_IO", "Unable to open the selected image")
        inspectBytes(bytes, name, truncated = bytes.size >= inspectPrefixLimit)
    }

    suspend fun inspectBytes(bytes: ByteArray, name: String, truncated: Boolean = false): BinaryInspection =
        withContext(Dispatchers.Default) {
            EngineJson.parseInspection(guardNative { NativeEngine.nativeInspect(bytes, name, truncated) })
        }

    suspend fun readExif(uri: Uri): ExifSummary = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val values = linkedMapOf<String, String>()
                val map = mapOf(
                    ExifInterface.TAG_MAKE to "Camera make",
                    ExifInterface.TAG_MODEL to "Camera model",
                    ExifInterface.TAG_SOFTWARE to "Software",
                    ExifInterface.TAG_DATETIME_ORIGINAL to "Captured",
                    ExifInterface.TAG_IMAGE_WIDTH to "Width",
                    ExifInterface.TAG_IMAGE_LENGTH to "Height",
                    ExifInterface.TAG_ORIENTATION to "Orientation",
                    ExifInterface.TAG_COLOR_SPACE to "Color space",
                    ExifInterface.TAG_USER_COMMENT to "User comment"
                )
                map.forEach { (tag, label) ->
                    // ExifInterface fills in "0" for size/orientation tags the file does not have.
                    exif.getAttribute(tag)?.trim()?.takeIf { it.isNotEmpty() && it != "0" }?.let { values[label] = it }
                }
                val gps = exif.latLong?.isNotEmpty() == true
                val device = values.containsKey("Camera make") || values.containsKey("Camera model")
                val synthesized = setOf("Width", "Height", "Orientation")
                ExifSummary(
                    // Size tags are synthesized from the JPEG frame header, so they prove nothing.
                    present = values.keys.any { it !in synthesized } || gps,
                    values = values,
                    gpsPresent = gps,
                    deviceIdentifiersPresent = device
                )
            }
        }.getOrNull() ?: ExifSummary(false, emptyMap(), false, false)
    }

    fun orientationLabel(uri: Uri, isJpeg: Boolean): String {
        if (!isJpeg) return "Normal (platform decode)"
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val o = ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                when (o) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> "Rotated 90° CW"
                    ExifInterface.ORIENTATION_ROTATE_180 -> "Rotated 180°"
                    ExifInterface.ORIENTATION_ROTATE_270 -> "Rotated 270° CW"
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> "Mirrored horizontally"
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> "Mirrored vertically"
                    ExifInterface.ORIENTATION_TRANSPOSE -> "Transposed"
                    ExifInterface.ORIENTATION_TRANSVERSE -> "Transversed"
                    else -> "Normal"
                }
            }
        }.getOrNull() ?: "Unknown"
    }

    private fun readPrefix(uri: Uri, limit: Int): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream(minOf(limit, 1 shl 20))
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (total < limit) {
                val read = input.read(buf, 0, minOf(buf.size, limit - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            out.toByteArray()
        }
    }.getOrNull()

    // ------------------------------------------------------------------- image

    suspend fun loadImage(uri: Uri, maxPixels: Long): LoadedImage = withContext(Dispatchers.IO) {
        val (name, size, mime) = fileMeta(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // With inJustDecodeBounds decodeStream always returns null; only a missing stream is an error.
        val headerStream = context.contentResolver.openInputStream(uri)
            ?: throw EngineException("E_IO", "Unable to open the selected image")
        headerStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        val declaredPixels = bounds.outWidth.toLong() * bounds.outHeight
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw EngineException("E_FORMAT", "Unsupported or corrupt image container")
        }
        if (declaredPixels > maxPixels) {
            throw EngineException(
                "E_MEMORY",
                "Image is ${bounds.outWidth}×${bounds.outHeight} (${declaredPixels / 1_000_000} MP), above the configured memory budget. Raise the budget in Settings."
            )
        }

        val isJpeg = mime == "image/jpeg" || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true)
        val orientation = orientationLabel(uri, isJpeg)
        var applied = false
        var decoded: Bitmap? = null

        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            decoded = runCatching {
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    // Straight alpha keeps the stored color of translucent pixels exact.
                    decoder.isUnpremultipliedRequired = true
                    runCatching { decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB)) }
                }
            }.getOrNull()
            if (decoded != null) applied = true
        }
        if (decoded == null) {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: throw EngineException("E_DECODE", "Decoder returned no pixels")
            decoded = if (isJpeg) {
                val orientationValue = runCatching {
                    context.contentResolver.openInputStream(uri)?.use {
                        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                    } ?: ExifInterface.ORIENTATION_NORMAL
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                applyOrientation(raw, orientationValue)
            } else raw
            applied = isJpeg
        }

        var bitmap: Bitmap = decoded
        if (bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw EngineException("E_DECODE", "Unable to convert image to RGBA8")
        }
        if (bitmap.width.toLong() * bitmap.height > maxPixels) {
            throw EngineException("E_MEMORY", "Decoded image exceeds the memory budget")
        }

        val buffer = bufferFromBitmap(bitmap)
        val width = bitmap.width
        val height = bitmap.height
        val hasAlpha = bitmap.hasAlpha()
        val colorSpace = bitmap.colorSpace?.name ?: "sRGB"
        val preview = if (!hasAlpha || bitmap.isPremultiplied) {
            scaleForDisplay(bitmap)
        } else {
            // Canvas cannot draw straight-alpha bitmaps.
            bitmap.recycle()
            previewFromBuffer(buffer, width, height, true)
        }
        LoadedImage(
            uri = uri,
            displayName = name,
            sizeBytes = size,
            format = formatFromMime(mime, name),
            mime = mime,
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            orientationLabel = orientation,
            colorSpace = colorSpace,
            bitmap = preview,
            buffer = buffer,
            exifOrientationApplied = applied
        )
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching { Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true) }
            .getOrDefault(bitmap)
    }

    // --------------------------------------------------------------- operations

    suspend fun analyze(
        image: LoadedImage,
        jobId: String,
        onProgress: (String, Long, Long) -> Unit
    ): AnalysisReport = withContext(Dispatchers.Default) {
        val progress = NativeProgress { stage, done, total -> onProgress(stage, done, total) }
        val json = guardNative {
            NativeEngine.nativeAnalyze(image.buffer, image.width, image.height, jobId, progress)
        }
        EngineJson.parseAnalysis(json)
    }

    suspend fun detect(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        key: String,
        strength: Int
    ): DetectionResult = withContext(Dispatchers.Default) {
        val json = guardNative {
            NativeEngine.nativeDetect(buffer, width, height, key, strength, UUID.randomUUID().toString(), null)
        }
        EngineJson.parseDetection(json)
    }

    suspend fun embed(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        key: String,
        strength: Int,
        onProgress: (String, Long, Long) -> Unit
    ): EmbedResult = withContext(Dispatchers.Default) {
        val progress = NativeProgress { stage, done, total -> onProgress(stage, done, total) }
        val json = guardNative {
            NativeEngine.nativeEmbed(buffer, width, height, key, strength, UUID.randomUUID().toString(), progress)
        }
        EngineJson.parseEmbed(json) ?: throw EngineException("E_REPORT", "Malformed embed report")
    }

    suspend fun restore(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        settings: RestoreSettings,
        jobId: String,
        onProgress: (String, Long, Long) -> Unit
    ): String = withContext(Dispatchers.Default) {
        val progress = NativeProgress { stage, done, total -> onProgress(stage, done, total) }
        guardNative {
            NativeEngine.nativeRestore(buffer, width, height, settings.toJson(), jobId, progress)
        }
    }

    suspend fun compare(a: ByteBuffer, b: ByteBuffer, width: Int, height: Int): QualityMetrics =
        withContext(Dispatchers.Default) {
            val json = guardNative { NativeEngine.nativeCompare(a, b, width, height) }
            EngineJson.parseQuality(json)
        }

    suspend fun encode(buffer: ByteBuffer, width: Int, height: Int, format: String, quality: Int, background: Int): ByteArray =
        withContext(Dispatchers.Default) {
            try {
                NativeEngine.nativeEncode(buffer, width, height, format, quality, background)
            } catch (t: Throwable) {
                throw EngineException("E_ENCODE", t.message ?: "Encoding failed")
            }
        }

    fun abort(jobId: String) {
        runCatching { NativeEngine.nativeAbort(jobId) }
    }

    fun selfTest(): String = guardNative { NativeEngine.nativeSelfTest() }

    fun version(): String = guardNative { NativeEngine.nativeVersion() }

    private inline fun guardNative(block: () -> String): String {
        if (!NativeEngine.isAvailable) {
            throw EngineException("E_NATIVE", NativeEngine.loadError ?: "Native engine unavailable")
        }
        val json = try {
            block()
        } catch (e: EngineException) {
            throw e
        } catch (t: Throwable) {
            throw EngineException("E_NATIVE", t.message ?: "Native call failed")
        }
        EngineJson.errorCode(json)?.let { code ->
            throw EngineException(code, EngineJson.errorMessage(json))
        }
        return json
    }
}
