package com.pixelengine.storage

import android.content.Context
import android.graphics.Bitmap
import com.pixelengine.domain.HistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Local, offline analysis history. Stores only a small thumbnail and summary —
 * never metadata values. Deleting history never touches the user's originals.
 */
class HistoryStore(private val context: Context) {

    private val mutex = Mutex()
    private val file = File(context.filesDir, "history.json")
    private val thumbDir = File(context.filesDir, "history_thumbs").apply { mkdirs() }

    suspend fun load(): List<HistoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked().sortedByDescending { it.timestamp } }
    }

    suspend fun add(entry: HistoryEntry): List<HistoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readLocked().filterNot { it.id == entry.id } + entry
            writeLocked(all)
            all.sortedByDescending { it.timestamp }
        }
    }

    suspend fun update(entry: HistoryEntry): List<HistoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readLocked().map { if (it.id == entry.id) entry else it }
            writeLocked(all)
            all.sortedByDescending { it.timestamp }
        }
    }

    suspend fun delete(id: String): List<HistoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = readLocked()
            all.firstOrNull { it.id == id }?.thumbFile?.let { runCatching { File(it).delete() } }
            val remaining = all.filterNot { it.id == id }
            writeLocked(remaining)
            remaining.sortedByDescending { it.timestamp }
        }
    }

    suspend fun clear(): List<HistoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            readLocked().forEach { e -> e.thumbFile?.let { runCatching { File(it).delete() } } }
            writeLocked(emptyList())
            thumbDir.listFiles()?.forEach { it.delete() }
            emptyList()
        }
    }

    suspend fun saveThumbnail(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val name = "thumb_${UUID.randomUUID()}.png"
        val target = File(thumbDir, name)
        val maxDim = 384
        val scale = minOf(1f, maxDim.toFloat() / maxOf(bitmap.width, bitmap.height))
        val thumb = if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        } else bitmap
        FileOutputStream(target).use { out ->
            thumb.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        target.absolutePath
    }

    private fun readLocked(): List<HistoryEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        HistoryEntry(
                            id = o.getString("id"),
                            timestamp = o.getLong("timestamp"),
                            displayName = o.getString("name"),
                            format = o.optString("format", "?"),
                            width = o.optInt("width"),
                            height = o.optInt("height"),
                            provenanceStatus = o.optString("provenance", "Not Found"),
                            ssim = if (o.has("ssim") && !o.isNull("ssim")) o.getDouble("ssim") else null,
                            psnr = if (o.has("psnr") && !o.isNull("psnr")) o.getDouble("psnr") else null,
                            thumbFile = if (o.has("thumb") && !o.isNull("thumb")) o.getString("thumb") else null,
                            outputUri = if (o.has("outputUri") && !o.isNull("outputUri")) o.getString("outputUri") else null,
                            note = o.optString("note", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(entries: List<HistoryEntry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("timestamp", e.timestamp)
                    put("name", e.displayName)
                    put("format", e.format)
                    put("width", e.width)
                    put("height", e.height)
                    put("provenance", e.provenanceStatus)
                    put("ssim", e.ssim ?: JSONObject.NULL)
                    put("psnr", e.psnr ?: JSONObject.NULL)
                    put("thumb", e.thumbFile ?: JSONObject.NULL)
                    put("outputUri", e.outputUri ?: JSONObject.NULL)
                    put("note", e.note)
                }
            )
        }
        // Write-then-rename: a crash mid-write must not wipe the history.
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString())
            tmp.delete()
        }
    }
}
