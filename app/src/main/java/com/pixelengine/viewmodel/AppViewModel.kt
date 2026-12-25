package com.pixelengine.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixelengine.PixelEngineApp
import com.pixelengine.domain.AnalysisReport
import com.pixelengine.domain.AnalysisRow
import com.pixelengine.domain.AnalysisStatus
import com.pixelengine.domain.BatchState
import com.pixelengine.domain.BinaryInspection
import com.pixelengine.domain.CleanState
import com.pixelengine.domain.DetectionResult
import com.pixelengine.domain.EmbedResult
import com.pixelengine.domain.ExifSummary
import com.pixelengine.domain.ExportFormat
import com.pixelengine.domain.ExportSettings
import com.pixelengine.domain.HistoryEntry
import com.pixelengine.domain.JobStage
import com.pixelengine.domain.LoadedImage
import com.pixelengine.domain.QualityMetrics
import com.pixelengine.domain.RestoreSettings
import com.pixelengine.domain.SessionInfo
import com.pixelengine.domain.describeHiddenInfo
import com.pixelengine.domain.resolveExportFormat
import com.pixelengine.engine.EngineException
import com.pixelengine.engine.NativeEngine
import com.pixelengine.repository.AppSettings
import com.pixelengine.storage.ImageExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID

data class ProcessingUi(
    val active: Boolean = false,
    val stage: JobStage = JobStage.IDLE,
    val stageFraction: Float = 0f,
    val overall: Float = 0f,
    val startedAt: Long = 0L,
    val jobId: String? = null
)

data class AnalysisUi(
    val busy: Boolean = false,
    val error: String? = null,
    val image: LoadedImage? = null,
    val info: SessionInfo? = null,
    val inspection: BinaryInspection? = null,
    val exif: ExifSummary? = null,
    val report: AnalysisReport? = null,
    val rows: List<AnalysisRow> = emptyList(),
    val provenance: String = "Not Found",
    val provenanceNote: String = ""
)

data class ResultUi(
    val available: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val before: Bitmap? = null,
    val after: Bitmap? = null,
    val outputBuffer: ByteBuffer? = null,
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val hasAlpha: Boolean = false,
    val sourceFormat: String = "PNG",
    val restore: RestoreSettings = RestoreSettings(),
    val restored: Boolean = false,
    val ops: List<String> = emptyList(),
    val quality: QualityMetrics? = null,
    val savedUri: Uri? = null,
    val shareUri: Uri? = null,
    val shareMime: String = "",
    val message: String? = null,
    val exportSettings: ExportSettings = ExportSettings()
) {
    /** Concrete output format once "keep source" is resolved. */
    val targetFormat: ExportFormat get() = resolveExportFormat(exportSettings.format, sourceFormat)
}

data class LabUi(
    val busy: Boolean = false,
    val error: String? = null,
    val original: LoadedImage? = null,
    val markedBitmap: Bitmap? = null,
    val markedBuffer: ByteBuffer? = null,
    val embed: EmbedResult? = null,
    val quality: QualityMetrics? = null,
    val detectOriginal: DetectionResult? = null,
    val detectMarked: DetectionResult? = null,
    val detecting: Boolean = false,
    val message: String? = null
)

data class BatchUi(
    val items: List<BatchItem> = emptyList(),
    val running: Boolean = false,
    val currentIndex: Int = -1,
    val error: String? = null
)

data class BatchItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val state: BatchState = BatchState.QUEUED,
    val detail: String = ""
)

data class CleanItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val state: CleanState = CleanState.SCANNING,
    val found: List<String> = emptyList(),
    val detail: String = ""
)

data class CleanUi(val items: List<CleanItem> = emptyList(), val busy: Boolean = false)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as PixelEngineApp).container
    private val repo = container.engineRepository
    private val historyStore = container.historyStore
    private val settingsRepo = container.settingsRepository

    val engineReady: Boolean = NativeEngine.isAvailable
    val engineVersion: String = if (NativeEngine.isAvailable) {
        runCatching { NativeEngine.nativeVersion() }.getOrDefault("PixelEngine")
    } else "Unavailable"
    val engineLoadError: String? = NativeEngine.loadError

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _processing = MutableStateFlow(ProcessingUi())
    val processing: StateFlow<ProcessingUi> = _processing.asStateFlow()

    private val _analysis = MutableStateFlow(AnalysisUi())
    val analysis: StateFlow<AnalysisUi> = _analysis.asStateFlow()

    private val _result = MutableStateFlow(ResultUi())
    val result: StateFlow<ResultUi> = _result.asStateFlow()

    private val _lab = MutableStateFlow(LabUi())
    val lab: StateFlow<LabUi> = _lab.asStateFlow()

    private val _batch = MutableStateFlow(BatchUi())
    val batch: StateFlow<BatchUi> = _batch.asStateFlow()

    private val _clean = MutableStateFlow(CleanUi())
    val clean: StateFlow<CleanUi> = _clean.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private var currentImage: LoadedImage? = null
    private var currentHistoryId: String? = null
    private var activeJob: Job? = null
    private var activeJobId: String? = null
    private var batchJob: Job? = null
    private var batchJobId: String? = null

    private val _selfTestError = MutableStateFlow<String?>(null)
    /** Null while the engine is healthy; otherwise why its start-up self-test failed. */
    val selfTestError: StateFlow<String?> = _selfTestError.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepo.settings.collect { _settings.value = it }
        }
        viewModelScope.launch { _history.value = historyStore.load() }
        if (engineReady) {
            viewModelScope.launch(Dispatchers.Default) {
                runCatching { repo.selfTest() }.onFailure { _selfTestError.value = it.message ?: "Self-test failed" }
            }
        }
    }

    // ------------------------------------------------------------- settings

    fun updateTheme(value: String) = viewModelScope.launch { settingsRepo.setTheme(value) }
    fun updateDefaultFormat(value: String) = viewModelScope.launch { settingsRepo.setDefaultFormat(value) }
    fun updateJpegQuality(value: Int) = viewModelScope.launch { settingsRepo.setJpegQuality(value) }
    fun updateMemoryBudget(value: Int) = viewModelScope.launch { settingsRepo.setMemoryBudget(value) }
    fun clearHistory() = viewModelScope.launch { _history.value = historyStore.clear() }

    // -------------------------------------------------------------- analysis

    fun analyze(uri: Uri) {
        if (_processing.value.active) return
        val jobId = UUID.randomUUID().toString()
        activeJobId = jobId
        currentImage = null
        currentHistoryId = null
        _analysis.value = AnalysisUi(busy = true)
        _result.value = ResultUi()
        val started = SystemClock.elapsedRealtime()
        beginProcessing(JobStage.DECODING, 0.02f, started, jobId)
        activeJob = viewModelScope.launch {
            try {
                val image = repo.loadImage(uri, _settings.value.maxPixels)
                setProcessing(JobStage.INSPECTING, 0f, 0.08f, started, jobId)
                val inspection = repo.inspect(uri, image.displayName)
                val exif = repo.readExif(uri)
                setProcessing(JobStage.PIXEL_ANALYSIS, 0f, 0.18f, started, jobId)

                val report = repo.analyze(image, jobId) { stage, done, total ->
                    val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                    if (stage == "pixel_analysis") {
                        setProcessing(JobStage.PIXEL_ANALYSIS, fraction, 0.18f + 0.42f * fraction, started, jobId)
                    } else {
                        val within = when (stage) {
                            "frequency_prepare" -> 0.1f
                            "frequency_fft" -> 0.1f + 0.7f * fraction
                            else -> 0.8f + 0.2f * fraction
                        }
                        setProcessing(JobStage.FREQUENCY_ANALYSIS, within, 0.60f + 0.37f * within, started, jobId)
                    }
                }

                val info = SessionInfo(
                    displayName = image.displayName,
                    uriString = image.uri.toString(),
                    sizeBytes = if (image.sizeBytes > 0) image.sizeBytes else inspection.fileSize,
                    format = inspection.format.takeIf { it != "Unknown" } ?: image.format,
                    mime = if (inspection.format != "Unknown") inspection.mime else image.mime,
                    width = image.width,
                    height = image.height,
                    hasAlpha = image.hasAlpha || inspection.hasAlpha,
                    orientation = image.orientationLabel,
                    colorSpace = image.colorSpace,
                    exifOrientationApplied = image.exifOrientationApplied
                )
                val provenance = if (inspection.presence.c2pa) "Unsupported" else "Not Found"
                val provenanceNote = if (inspection.presence.c2pa) {
                    "Content-credential-like data was found, but no verifier is bundled. Signatures cannot be validated offline with certainty."
                } else {
                    "No content credentials were found. Absence of metadata does not imply the image is not AI-generated."
                }
                val rows = buildRows(image, info, inspection, exif, report)
                if (activeJobId != jobId) return@launch
                currentImage = image
                _analysis.value = AnalysisUi(
                    busy = false,
                    image = image,
                    info = info,
                    inspection = inspection,
                    exif = exif,
                    report = report,
                    rows = rows,
                    provenance = provenance,
                    provenanceNote = provenanceNote
                )
                setProcessing(JobStage.DONE, 1f, 1f, started, jobId, active = false)
                val entry = historyEntry(image, info.format, provenance, "Local analysis")
                currentHistoryId = entry.id
                _history.value = historyStore.add(entry.copy(thumbFile = saveThumbnail(image)))
            } catch (c: CancellationException) {
                // A newer job may already own the screen; never overwrite its state.
                if (activeJobId == jobId) {
                    _analysis.update { it.copy(busy = false, error = "Analysis cancelled. The original file was not modified.") }
                    setProcessing(JobStage.CANCELLED, 0f, 0f, started, jobId, active = false)
                }
            } catch (e: Throwable) {
                if (activeJobId == jobId) {
                    _analysis.update { it.copy(busy = false, error = friendly(e)) }
                    setProcessing(JobStage.FAILED, 0f, 0f, started, jobId, active = false)
                }
            } finally {
                if (activeJobId == jobId) activeJobId = null
            }
        }
    }

    fun cancelProcessing() {
        activeJobId?.let { repo.abort(it) }
        activeJob?.cancel()
        _processing.update { it.copy(active = false, stage = JobStage.CANCELLED) }
    }

    private fun historyEntry(image: LoadedImage, format: String, provenance: String, note: String) = HistoryEntry(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        displayName = image.displayName,
        format = format,
        width = image.width,
        height = image.height,
        provenanceStatus = provenance,
        ssim = null,
        psnr = null,
        thumbFile = null,
        outputUri = null,
        note = note
    )

    /** A missing thumbnail must not turn a finished analysis into a failure. */
    private suspend fun saveThumbnail(image: LoadedImage): String? = try {
        historyStore.saveThumbnail(image.bitmap)
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        null
    }

    fun deleteHistory(id: String) = viewModelScope.launch {
        _history.value = historyStore.delete(id)
    }

    // ----------------------------------------------------------------- result

    fun openResult() {
        val image = currentImage ?: return
        // Going back and reopening the same image keeps the adjusted copy.
        if (_result.value.available && _result.value.before === image.bitmap) return
        val inspected = _analysis.value.inspection?.format
        val prefs = _settings.value
        _result.value = ResultUi(
            available = true,
            before = image.bitmap,
            after = image.bitmap,
            outputBuffer = image.buffer,
            outputWidth = image.width,
            outputHeight = image.height,
            hasAlpha = image.hasAlpha,
            sourceFormat = inspected?.takeIf { it != "Unknown" } ?: image.format,
            exportSettings = ExportSettings(
                format = runCatching { ExportFormat.valueOf(prefs.defaultFormat) }.getOrDefault(ExportFormat.KEEP),
                jpegQuality = prefs.jpegQuality
            )
        )
    }

    fun updateRestore(settings: RestoreSettings) = _result.update { it.copy(restore = settings) }

    fun resetRestore() {
        val image = currentImage ?: return
        _result.update {
            it.copy(
                after = image.bitmap,
                outputBuffer = image.buffer,
                outputWidth = image.width,
                outputHeight = image.height,
                restore = RestoreSettings(),
                quality = null,
                restored = false,
                ops = emptyList(),
                message = null,
                error = null
            )
        }
    }

    fun applyRestore() {
        val image = currentImage ?: return
        val settings = _result.value.restore
        if (_result.value.busy || _processing.value.active) return
        if (settings.isNoOp) {
            resetRestore()
            return
        }
        val jobId = UUID.randomUUID().toString()
        activeJobId = jobId
        val started = SystemClock.elapsedRealtime()
        beginProcessing(JobStage.RESTORING, 0.05f, started, jobId)
        _result.update { it.copy(busy = true, error = null, message = null) }
        activeJob = viewModelScope.launch {
            try {
                val output = withContext(Dispatchers.Default) { repo.copyBuffer(image.buffer) }
                val json = repo.restore(output, image.width, image.height, settings, jobId) { _, done, total ->
                    val fraction = if (total > 0) done.toFloat() / total else 0f
                    setProcessing(JobStage.RESTORING, fraction, 0.05f + 0.55f * fraction, started, jobId)
                }
                setProcessing(JobStage.QUALITY, 0.2f, 0.65f, started, jobId)
                val quality = repo.compare(image.buffer, output, image.width, image.height)
                val ops = runCatching {
                    val arr = JSONObject(json).optJSONArray("operationsApplied")
                    buildList { if (arr != null) for (i in 0 until arr.length()) add(arr.getString(i)) }
                }.getOrDefault(emptyList())
                val bitmap = withContext(Dispatchers.Default) {
                    repo.previewFromBuffer(output, image.width, image.height, image.hasAlpha)
                }
                _result.update {
                    it.copy(
                        busy = false,
                        after = bitmap,
                        outputBuffer = output,
                        outputWidth = image.width,
                        outputHeight = image.height,
                        quality = quality,
                        restored = true,
                        ops = ops,
                        message = "Restoration applied. Similarity metrics describe image quality — not watermark removal."
                    )
                }
                setProcessing(JobStage.DONE, 1f, 1f, started, jobId, active = false)
            } catch (c: CancellationException) {
                _result.update { it.copy(busy = false, error = "Restoration cancelled.") }
                setProcessing(JobStage.CANCELLED, 0f, 0f, started, jobId, active = false)
            } catch (e: Throwable) {
                _result.update { it.copy(busy = false, error = friendly(e)) }
                setProcessing(JobStage.FAILED, 0f, 0f, started, jobId, active = false)
            } finally {
                if (activeJobId == jobId) activeJobId = null
            }
        }
    }

    fun updateExportSettings(settings: ExportSettings) {
        _result.update { it.copy(exportSettings = settings) }
    }

    /** Writes the working pixels to a user-chosen document (API 26–28 path). */
    fun exportToDocument(uri: Uri) = export("Saved to chosen location") { bytes, _, _ ->
        writeDocument(uri, bytes)
        uri
    }

    fun exportToGallery() = export("Saved to Gallery/PixelEngine") { bytes, target, name ->
        ImageExporter.export(getApplication(), bytes, target.mime, target.extension, name)
    }

    private fun export(savedLabel: String, write: suspend (ByteArray, ExportFormat, String) -> Uri) {
        val state = _result.value
        val buffer = state.outputBuffer ?: return
        if (state.busy) return
        val name = currentImage?.displayName ?: "image"
        val historyId = currentHistoryId
        val target = state.targetFormat
        _result.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                val bytes = encodeToBytes(
                    target, buffer, state.outputWidth, state.outputHeight, state.hasAlpha, state.exportSettings
                )
                val uri = write(bytes, target, name)
                _result.update {
                    it.copy(
                        busy = false,
                        savedUri = uri,
                        message = "$savedLabel • ${maxOf(1, bytes.size / 1024)} KB • ${target.label}"
                    )
                }
                _history.value.firstOrNull { it.id == historyId }?.let { entry ->
                    _history.value = historyStore.update(
                        entry.copy(
                            ssim = state.quality?.ssim,
                            psnr = state.quality?.takeUnless { it.psnrInfinite }?.psnr,
                            outputUri = uri.toString(),
                            note = "Exported ${target.label}"
                        )
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                _result.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    private suspend fun writeDocument(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
            ?: throw IllegalStateException("Unable to open the chosen destination")
    }

    fun shareResult() {
        val state = _result.value
        val buffer = state.outputBuffer ?: return
        if (state.busy) return
        val target = state.targetFormat
        _result.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val bytes = encodeToBytes(
                    target, buffer, state.outputWidth, state.outputHeight, state.hasAlpha, state.exportSettings
                )
                val uri = ImageExporter.prepareShare(getApplication(), bytes, target.mime, target.extension)
                _result.update { it.copy(busy = false, shareUri = uri, shareMime = target.mime) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                _result.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    fun clearShareRequest() = _result.update { it.copy(shareUri = null) }
    fun clearResultMessage() = _result.update { it.copy(message = null, error = null) }

    private suspend fun encodeToBytes(
        target: ExportFormat,
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        hasAlpha: Boolean,
        settings: ExportSettings
    ): ByteArray {
        return if (target == ExportFormat.WEBP) {
            withContext(Dispatchers.Default) {
                val bitmap = repo.bitmapFromBuffer(buffer, width, height, hasAlpha)
                val out = ByteArrayOutputStream()
                val format = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                val ok = bitmap.compress(format, settings.jpegQuality, out)
                bitmap.recycle()
                if (!ok || out.size() == 0) throw EngineException("E_ENCODE", "The platform WebP encoder failed")
                out.toByteArray()
            }
        } else {
            repo.encode(buffer, width, height, target.name, settings.jpegQuality, settings.backgroundColor)
        }
    }

    // -------------------------------------------------------------- engine lab

    fun labLoad(uri: Uri, key: String, strength: Int) {
        if (_lab.value.busy || _lab.value.detecting) return
        _lab.value = LabUi(busy = true)
        viewModelScope.launch {
            try {
                val image = repo.loadImage(uri, _settings.value.maxPixels)
                val originalDetect = repo.detect(image.buffer, image.width, image.height, key, strength)
                _lab.value = LabUi(
                    busy = false,
                    original = image,
                    detectOriginal = originalDetect,
                    message = "Loaded ${image.displayName} (${image.width}×${image.height}). Research mode uses our own test encoder only."
                )
            } catch (e: Exception) {
                _lab.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    fun labEmbed(key: String, strength: Int) {
        val original = _lab.value.original ?: return
        if (_lab.value.busy) return
        _lab.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                val marked = withContext(Dispatchers.Default) { repo.copyBuffer(original.buffer) }
                val embed = repo.embed(marked, original.width, original.height, key, strength) { _, _, _ -> }
                val quality = repo.compare(original.buffer, marked, original.width, original.height)
                val bitmap = withContext(Dispatchers.Default) {
                    repo.previewFromBuffer(marked, original.width, original.height, original.hasAlpha)
                }
                val detect = repo.detect(marked, original.width, original.height, key, strength)
                _lab.update {
                    it.copy(
                        busy = false,
                        markedBuffer = marked,
                        markedBitmap = bitmap,
                        embed = embed,
                        quality = quality,
                        detectMarked = detect,
                        message = "Marked copy generated in memory. PSNR ${"%.2f".format(quality.psnr)} dB, SSIM ${"%.5f".format(quality.ssim)}."
                    )
                }
            } catch (e: Exception) {
                _lab.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    fun labDetect(key: String, strength: Int, marked: Boolean) {
        val lab = _lab.value
        val image = lab.original ?: return
        val buffer = if (marked) lab.markedBuffer ?: return else image.buffer
        if (lab.detecting) return
        _lab.update { it.copy(detecting = true, error = null) }
        viewModelScope.launch {
            try {
                val detection = repo.detect(buffer, image.width, image.height, key, strength)
                _lab.update {
                    if (marked) it.copy(detecting = false, detectMarked = detection)
                    else it.copy(detecting = false, detectOriginal = detection)
                }
            } catch (e: Exception) {
                _lab.update { it.copy(detecting = false, error = friendly(e)) }
            }
        }
    }

    fun labClearMark() {
        _lab.update {
            it.copy(
                markedBuffer = null, markedBitmap = null, embed = null, quality = null, detectMarked = null,
                message = null, error = null
            )
        }
    }

    /**
     * Saves the marked copy as lossless PNG so it can be re-imported, edited and measured again.
     * [document] is the user-chosen destination on API 26–28; null writes to the gallery.
     */
    fun labSaveMarked(document: Uri? = null) {
        val lab = _lab.value
        val image = lab.original ?: return
        val marked = lab.markedBuffer ?: return
        if (lab.busy) return
        _lab.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                val png = ExportFormat.PNG
                val bytes = encodeToBytes(png, marked, image.width, image.height, image.hasAlpha, ExportSettings(png))
                if (document != null) writeDocument(document, bytes)
                else ImageExporter.export(
                    getApplication(), bytes, png.mime, png.extension,
                    image.displayName.substringBeforeLast('.') + "_marked.png"
                )
                _lab.update { it.copy(busy = false, message = "Marked copy saved as PNG (${maxOf(1, bytes.size / 1024)} KB).") }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                _lab.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    // ------------------------------------------------------------------ batch

    fun addBatchUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            // Provider queries can block, so they stay off the main thread.
            val candidates = withContext(Dispatchers.IO) {
                uris.distinct().map { BatchItem(UUID.randomUUID().toString(), it, repo.fileMeta(it).first) }
            }
            _batch.update { state ->
                val existing = state.items.map { it.uri }.toSet()
                state.copy(items = state.items + candidates.filter { it.uri !in existing }, error = null)
            }
        }
    }

    fun removeBatchItem(id: String) {
        if (_batch.value.running) return
        _batch.update { state -> state.copy(items = state.items.filterNot { it.id == id }) }
    }

    fun clearBatch() {
        if (_batch.value.running) return
        _batch.value = BatchUi()
    }

    fun startBatch() {
        if (_batch.value.running) return
        if (_batch.value.items.none { it.state == BatchState.QUEUED || it.state == BatchState.FAILED }) return
        _batch.update { state ->
            state.copy(
                running = true,
                error = null,
                items = state.items.map {
                    if (it.state == BatchState.FAILED) it.copy(state = BatchState.QUEUED, detail = "") else it
                }
            )
        }
        val previous = batchJob
        batchJob = viewModelScope.launch {
            previous?.join()  // a cancelled run may still be unwinding
            var index = 0
            while (index < _batch.value.items.size) {
                val item = _batch.value.items[index]
                if (item.state != BatchState.QUEUED) { index++; continue }
                _batch.update { it.copy(currentIndex = index) }
                updateBatchItem(item.id) { it.copy(state = BatchState.RUNNING, detail = "Decoding…") }
                val jobId = UUID.randomUUID().toString()
                batchJobId = jobId
                try {
                    val image = repo.loadImage(item.uri, _settings.value.maxPixels)
                    updateBatchItem(item.id) { it.copy(detail = "Analyzing…") }
                    val report = repo.analyze(image, jobId) { _, _, _ -> }
                    val inspection = repo.inspect(item.uri, image.displayName)
                    updateBatchItem(item.id) {
                        it.copy(
                            state = BatchState.DONE,
                            detail = "Tap to open • Noise σ ${"%.2f".format(report.pixel.noiseSigma)} • FFT ${report.frequency.fftSize} • C2PA ${if (inspection.presence.c2pa) "present" else "not found"}"
                        )
                    }
                    val provenance = if (inspection.presence.c2pa) "Unsupported" else "Not Found"
                    val format = inspection.format.takeIf { it != "Unknown" } ?: image.format
                    val entry = historyEntry(image, format, provenance, "Batch analysis")
                    _history.value = historyStore.add(entry.copy(thumbFile = saveThumbnail(image)))
                } catch (c: CancellationException) {
                    // The item may already be finished, or re-queued by a retry while this run unwinds.
                    updateBatchItem(item.id) {
                        if (it.state == BatchState.RUNNING) it.copy(state = BatchState.CANCELLED, detail = "Cancelled") else it
                    }
                    throw c
                } catch (e: Throwable) {
                    updateBatchItem(item.id) { it.copy(state = BatchState.FAILED, detail = friendly(e)) }
                } finally {
                    batchJobId = null
                }
                index++
            }
            _batch.update { it.copy(running = false, currentIndex = -1) }
        }
    }

    fun cancelBatch() {
        batchJobId?.let { repo.abort(it) }
        batchJob?.cancel()
        _batch.update { state ->
            state.copy(
                running = false,
                currentIndex = -1,
                items = state.items.map {
                    when (it.state) {
                        BatchState.RUNNING, BatchState.QUEUED -> it.copy(state = BatchState.CANCELLED, detail = "Cancelled")
                        else -> it
                    }
                }
            )
        }
    }

    fun retryFailedBatch() {
        if (_batch.value.running) return
        _batch.update { state ->
            state.copy(items = state.items.map {
                if (it.state == BatchState.FAILED || it.state == BatchState.CANCELLED) it.copy(state = BatchState.QUEUED, detail = "") else it
            })
        }
        startBatch()
    }

    private fun updateBatchItem(id: String, transform: (BatchItem) -> BatchItem) {
        _batch.update { state ->
            state.copy(items = state.items.map { if (it.id == id) transform(it) else it })
        }
    }

    // --------------------------------------------------------- clean metadata

    fun addCleanUris(uris: List<Uri>) {
        if (uris.isEmpty() || _clean.value.busy) return
        _clean.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val known = _clean.value.items.map { it.uri }.toSet()
                val added = withContext(Dispatchers.IO) {
                    uris.distinct().filter { it !in known }
                        .map { CleanItem(UUID.randomUUID().toString(), it, repo.fileMeta(it).first) }
                }
                _clean.update { it.copy(items = it.items + added) }
                for (item in added) {
                    try {
                        val inspection = repo.inspect(item.uri, item.name)
                        val found = describeHiddenInfo(inspection, repo.readExif(item.uri))
                        val limited = inspection.segments.isEmpty() || inspection.truncatedPrefix
                        updateCleanItem(item.id) {
                            it.copy(
                                state = CleanState.READY,
                                found = found,
                                detail = if (limited) "This file could only be partly inspected; it may hold more." else ""
                            )
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Throwable) {
                        updateCleanItem(item.id) { it.copy(state = CleanState.FAILED, detail = friendly(e)) }
                    }
                }
            } finally {
                _clean.update { it.copy(busy = false) }
            }
        }
    }

    fun clearClean() {
        if (!_clean.value.busy) _clean.value = CleanUi()
    }

    fun removeCleanItem(id: String) {
        if (!_clean.value.busy) _clean.update { s -> s.copy(items = s.items.filterNot { it.id == id }) }
    }

    /** Saves clean copies of every picture not yet cleaned to the gallery (API 29+). */
    fun cleanAll() = runClean(_clean.value.items.filter { it.state != CleanState.DONE }) { bytes, target, name ->
        ImageExporter.export(getApplication(), bytes, target.mime, target.extension, name)
        "Saved to Gallery/PixelEngine"
    }

    /** Saves one clean copy to a user-chosen document (API 26–28 path). */
    fun cleanToDocument(id: String, document: Uri) =
        runClean(_clean.value.items.filter { it.id == id }) { bytes, _, _ ->
            writeDocument(document, bytes)
            "Saved to chosen location"
        }

    private fun runClean(items: List<CleanItem>, write: suspend (ByteArray, ExportFormat, String) -> String) {
        if (items.isEmpty() || _clean.value.busy) return
        _clean.update { it.copy(busy = true) }
        val quality = _settings.value.jpegQuality
        viewModelScope.launch {
            try {
                for (item in items) {
                    updateCleanItem(item.id) { it.copy(state = CleanState.CLEANING, detail = "") }
                    try {
                        val detail = cleanOne(item, quality, write)
                        updateCleanItem(item.id) { it.copy(state = CleanState.DONE, detail = detail) }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Throwable) {
                        updateCleanItem(item.id) { it.copy(state = CleanState.FAILED, detail = friendly(e)) }
                    }
                }
            } finally {
                _clean.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun cleanOne(
        item: CleanItem,
        quality: Int,
        write: suspend (ByteArray, ExportFormat, String) -> String
    ): String {
        // Only decoded pixels reach the new file, so no source block can be carried over.
        val image = repo.loadImage(item.uri, _settings.value.maxPixels)
        val target = cleanTarget(item)
        val bytes = encodeToBytes(
            target, image.buffer, image.width, image.height, image.hasAlpha, ExportSettings(target, quality)
        )
        // Check the actual output instead of assuming it is clean.
        val leftover = describeHiddenInfo(
            repo.inspectBytes(bytes, item.name), ExifSummary(false, emptyMap(), false, false)
        )
        if (leftover.isNotEmpty()) {
            throw EngineException("E_CLEAN", "Not saved: the copy still contained ${leftover.joinToString()}")
        }
        return "${write(bytes, target, item.name)} • ${target.label} • checked, no metadata found"
    }

    private suspend fun cleanTarget(item: CleanItem): ExportFormat =
        resolveExportFormat(ExportFormat.KEEP, repo.inspect(item.uri, item.name).format)

    private fun updateCleanItem(id: String, transform: (CleanItem) -> CleanItem) =
        _clean.update { s -> s.copy(items = s.items.map { if (it.id == id) transform(it) else it }) }

    // ----------------------------------------------------------------- helpers

    private fun beginProcessing(stage: JobStage, overall: Float, startedAt: Long, jobId: String) {
        _processing.value = ProcessingUi(
            active = true, stage = stage, overall = overall, startedAt = startedAt, jobId = jobId
        )
    }

    /** Updates the running job. Late callbacks from a cancelled or replaced job are dropped. */
    private fun setProcessing(
        stage: JobStage,
        stageFraction: Float,
        overall: Float,
        startedAt: Long,
        jobId: String?,
        active: Boolean = true
    ) {
        _processing.update { current ->
            if (current.jobId != jobId || (active && !current.active)) current
            else current.copy(
                active = active,
                stage = stage,
                stageFraction = stageFraction.coerceIn(0f, 1f),
                // Progress only moves forward while a job runs.
                overall = if (active) maxOf(current.overall, overall.coerceIn(0f, 1f)) else overall,
                startedAt = startedAt
            )
        }
    }

    private fun buildRows(
        image: LoadedImage,
        info: SessionInfo,
        inspection: BinaryInspection,
        exif: ExifSummary,
        report: AnalysisReport
    ): List<AnalysisRow> {
        val rows = mutableListOf<AnalysisRow>()
        val hasExif = exif.present || inspection.presence.exif
        rows += AnalysisRow(
            "File structure",
            when {
                inspection.structurallyValid -> AnalysisStatus.VALID
                // The platform decoded it, but no container walk exists for this format.
                inspection.segments.isEmpty() -> AnalysisStatus.UNSUPPORTED
                else -> AnalysisStatus.ERROR
            },
            "${inspection.format} • ${inspection.segments.size} container segments" +
                if (inspection.truncatedPrefix) " • prefix inspected" else "",
            details = listOf(
                "Container" to "${inspection.format} (${inspection.mime})",
                "Declared size" to
                    if (inspection.width > 0) "${inspection.width}×${inspection.height}" else "Not reported",
                "Decoded size" to "${image.width}×${image.height}",
                "Pixel layout" to inspection.detail
            ) + inspection.segments.take(8).map { it.name to "${it.bytes} bytes" } +
                inspection.notes.map { "Note" to it }
        )
        rows += AnalysisRow(
            "EXIF",
            if (hasExif) AnalysisStatus.PRESENT else AnalysisStatus.NOT_FOUND,
            when {
                !hasExif -> "No EXIF block found"
                exif.values.isEmpty() -> "EXIF block found; none of the summarized fields are set"
                else -> "${exif.values.size} fields" + if (exif.gpsPresent) " • GPS present" else ""
            },
            details = if (!hasExif) emptyList() else exif.values.entries.map { it.key to it.value } +
                if (exif.gpsPresent) listOf("GPS" to "Location metadata present (values intentionally not shown by default)") else emptyList()
        )
        rows += AnalysisRow(
            "XMP",
            if (inspection.presence.xmp) AnalysisStatus.PRESENT else AnalysisStatus.NOT_FOUND,
            if (inspection.presence.xmp) "XMP packet detected" else "No XMP packet found"
        )
        rows += AnalysisRow(
            "IPTC",
            if (inspection.presence.iptc) AnalysisStatus.PRESENT else AnalysisStatus.NOT_FOUND,
            if (inspection.presence.iptc) "IPTC block detected" else "No IPTC block found"
        )
        rows += AnalysisRow(
            "Content credentials (C2PA)",
            if (inspection.presence.c2pa) AnalysisStatus.UNSUPPORTED else AnalysisStatus.NOT_FOUND,
            if (inspection.presence.c2pa) "C2PA-related data found — verification not bundled"
            else "No C2PA manifest found. Absence of credentials is not proof of human origin."
        )
        rows += AnalysisRow(
            "ICC color profile",
            if (inspection.presence.iccProfile) AnalysisStatus.PRESENT else AnalysisStatus.NOT_FOUND,
            if (inspection.presence.iccProfile) "Color profile present; decoded to sRGB where supported"
            else "No embedded ICC profile"
        )
        rows += AnalysisRow(
            "Pixel statistics",
            AnalysisStatus.VALID,
            "noise σ ${"%.2f".format(report.pixel.noiseSigma)} • edges ${"%.1f".format(report.pixel.edgeDensity * 100)}% • entropy ${"%.2f".format(report.pixel.luma.entropy)} bits",
            details = listOf(
                "Mean luminance" to "%.2f".format(report.pixel.luma.mean),
                "Luminance σ" to "%.2f".format(report.pixel.luma.stdDev),
                "Noise estimate" to "%.3f".format(report.pixel.noiseSigma),
                "Edge density" to "%.3f".format(report.pixel.edgeDensity),
                "Sharpness (∇² variance)" to "%.1f".format(report.pixel.sharpness),
                "8×8 boundary excess" to "%.3f".format(report.pixel.blockiness),
                "Alpha coverage" to "%.1f%%".format(report.pixel.alphaCoverage * 100)
            )
        )
        rows += AnalysisRow(
            "Frequency analysis",
            AnalysisStatus.VALID,
            "FFT ${report.frequency.fftSize}² (sampled) • DCT high-band ${"%.1f".format(report.frequency.dct.highFrequencyRatio * 100)}%",
            details = listOf(
                "FFT sampling" to report.frequency.samplingNote,
                "DCT mid-band energy" to "%.4f".format(report.frequency.dct.midFrequencyRatio),
                "DCT high-band energy" to "%.4f".format(report.frequency.dct.highFrequencyRatio),
                "Wavelet detail L1/L2/L3" to "%.4f / %.4f / %.4f".format(
                    report.frequency.wavelet.level1DetailRatio,
                    report.frequency.wavelet.level2DetailRatio,
                    report.frequency.wavelet.level3DetailRatio
                )
            )
        )
        rows += AnalysisRow(
            "Experimental watermark detection",
            AnalysisStatus.UNSUPPORTED,
            "No proprietary detector bundled. Frequency structure alone cannot establish an unknown watermark.",
            details = listOf(
                "Detector" to "None for proprietary systems",
                "Test encoder" to "Available in Engine Lab for our own known signals",
                "Limitation" to "Results do not extend to SynthID or third-party watermarks"
            ),
            isExperimental = true
        )
        return rows
    }

    private fun friendly(e: Throwable): String {
        if (e is OutOfMemoryError) {
            return "Not enough memory for this image. Close other apps, or lower the memory budget in Settings to reject images this large."
        }
        if (e is EngineException) {
            return when (e.code) {
                "E_CANCELLED" -> "Job cancelled. The original file was left untouched."
                "E_MEMORY" -> e.message ?: "Not enough memory for this image."
                "E_NATIVE" -> "Native engine unavailable: ${e.message}"
                "E_CODEC_UNSUPPORTED" -> e.message ?: "Codec not supported by the native decoder."
                else -> e.message ?: "Engine error (${e.code})"
            }
        }
        return e.message ?: "Unexpected error"
    }

    override fun onCleared() {
        activeJobId?.let { repo.abort(it) }
        batchJobId?.let { repo.abort(it) }
        super.onCleared()
    }
}
