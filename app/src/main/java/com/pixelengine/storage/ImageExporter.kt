package com.pixelengine.storage

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object ImageExporter {

    private const val ALBUM = "PixelEngine"

    /** Writes exported bytes to the system gallery. Never overwrites originals. */
    suspend fun export(
        context: Context,
        bytes: ByteArray,
        mime: String,
        extension: String,
        baseName: String
    ): Uri = withContext(Dispatchers.IO) {
        val safeBase = baseName.substringBeforeLast('.').ifBlank { "image" }
            .replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(48)
        val displayName = "${safeBase}_pe_${System.currentTimeMillis()}.$extension"

        if (Build.VERSION.SDK_INT < 29) {
            throw IllegalStateException(
                "On Android 8–9, use the system document picker instead of MediaStore"
            )
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore rejected the export")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Unable to open export destination")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (t: Throwable) {
            // Do not leave an invisible half-written item behind.
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        uri
    }

    /** Writes a private cache copy and returns a shareable content URI. */
    suspend fun prepareShare(context: Context, bytes: ByteArray, mime: String, extension: String): Uri =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            // Old copies are kept for a day so an app still reading one is not cut off.
            val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
            val file = File(dir, "pixelengine_${System.currentTimeMillis()}.$extension")
            file.writeBytes(bytes)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

    fun viewIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "image/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun shareIntent(uri: Uri, mime: String): Intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        // ClipData carries the read grant through the system chooser and its preview.
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
