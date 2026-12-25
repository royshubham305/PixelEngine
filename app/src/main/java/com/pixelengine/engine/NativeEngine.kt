package com.pixelengine.engine

import java.nio.ByteBuffer

/**
 * Thin JNI facade. All buffers are direct [ByteBuffer]s holding tightly packed
 * RGBA8 pixels. The native library copies data defensively and reports errors as
 * structured JSON (`errorCode` / `errorMessage`) or Java exceptions for encode.
 */
object NativeEngine {

    val loadError: String?

    init {
        loadError = try {
            System.loadLibrary("pixelengine")
            null
        } catch (t: Throwable) {
            t.message ?: t.javaClass.simpleName
        }
    }

    val isAvailable: Boolean get() = loadError == null

    external fun nativeVersion(): String
    external fun nativeSelfTest(): String
    external fun nativeInspect(bytes: ByteArray, name: String, truncatedPrefix: Boolean): String
    external fun nativeAnalyze(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        jobId: String,
        progress: NativeProgress?
    ): String

    external fun nativeDetect(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        key: String,
        strength: Int,
        jobId: String,
        progress: NativeProgress?
    ): String

    external fun nativeEmbed(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        key: String,
        strength: Int,
        jobId: String,
        progress: NativeProgress?
    ): String

    external fun nativeRestore(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        paramsJson: String,
        jobId: String,
        progress: NativeProgress?
    ): String

    external fun nativeCompare(
        a: ByteBuffer,
        b: ByteBuffer,
        width: Int,
        height: Int
    ): String

    external fun nativeEncode(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        format: String,
        quality: Int,
        backgroundColor: Int
    ): ByteArray

    /** Converts between premultiplied (Android bitmaps) and straight alpha (engine) in place. */
    external fun nativeConvertAlpha(buffer: ByteBuffer, width: Int, height: Int, premultiply: Boolean): Boolean

    external fun nativeAbort(jobId: String): Boolean
}

fun interface NativeProgress {
    /** Called synchronously from native code on the calling thread. */
    fun onProgress(stage: String, completed: Long, total: Long)
}

class EngineException(val code: String, message: String) : Exception(message)
