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
    val restored: Boolean = false,
    val ops: List<String> = emptyList(),
    val quality: QualityMetrics? = null,
    val savedUri: Uri? = null,
    val shareUri: Uri? = null,
    val shareMime: String = "",
    val message: String? = null,
    val exportSettings: ExportSettings = ExportSettings()
)

data class LabUi(
    val busy: Boolean = false,
    val error: String? = null,
    val original: LoadedImage? = null,
    val report: AnalysisReport? = null,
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

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private var currentImage: LoadedImage? = null
    private var currentHistoryId: String? = null
    private var activeJob: Job? = null
    private var activeJobId: String? = null
    private var batchJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepo.settings.collect { _settings.value = it }
        }
        viewModelScope.launch { _history.value = historyStore.load() }
        if (engineReady) {
            viewModelScope.launch(Dispatchers.Default) {
                runCatching { repo.selfTest() }
            }
        }
    }

    // ------------------------------------------------------------- settings

    fun updateTheme(value: String) = viewModelScope.launch { settingsRepo.setTheme(value) }
    fun updateDefaultFormat(value: String) = viewModelScope.launch { settingsRepo.setDefaultFormat(value) }
    fun updateJpegQuality(value: Int) = viewModelScope.launch { settingsRepo.setJpegQuality(value) }
    fun updateMemoryBudget(value: Int) = viewModelScope.launch { settingsRepo.setMemoryBudget(value) }
    fun clearHistory() = viewModelScope.launch { _history.value = historyStore.clear() }
    fun clearCache() = viewModelScope.launch(Dispatchers.IO) { historyStore.clearCache() }

    // -------------------------------------------------------------- analysis

    fun analyze(uri: Uri) {
        if (_processing.value.active) return
        val jobId = UUID.randomUUID().toString()
        activeJobId = jobId
        _analysis.value = AnalysisUi(busy = true)
        _result.value = ResultUi()
        val started = SystemClock.elapsedRealtime()
        setProcessing(JobStage.DECODING, 0f, 0.02f, started, jobId)
        activeJob = viewModelScope.launch {
            try {
                val image = repo.loadImage(uri, _settings.value.maxPixels)
                setProcessing(JobStage.INSPECTING, 0f, 0.08f, started, jobId)
                val inspection = repo.inspect(uri, image.displayName)
                val exif = repo.readExif(uri)
                setProcessing(JobStage.PIXEL_ANALYSIS, 0f, 0.18f, started, jobId)

                val report = repo.analyze(image, jobId) { stage, done, total ->
                    val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                    val (jobStage, base) = when (stage) {
                        "pixel_analysis" -> JobStage.PIXEL_ANALYSIS to 0.18f
                        "frequency_prepare", "frequency_fft", "frequency_dct", "frequency_dwt" ->
                            JobStage.FREQUENCY_ANALYSIS to 0.50f
                        "watermark_detect" -> JobStage.WATERMARK_RESEARCH to 0.85f
                        else -> JobStage.PIXEL_ANALYSIS to 0.18f
                    }
                    val span = if (jobStage == JobStage.PIXEL_ANALYSIS) 0.32f else 0.35f
                    setProcessing(jobStage, fraction, base + span * fraction, started, jobId)
                }

                setProcessing(JobStage.QUALITY, 0.2f, 0.97f, started, jobId)
                val info = SessionInfo(
                    displayName = image.displayName,
                    uriString = image.uri.toString(),
                    sizeBytes = if (image.sizeBytes > 0) image.sizeBytes else inspection.fileSize,
                    format = inspection.format,
                    mime = inspection.mime,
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
                recordHistory(image, info, provenance)
            } catch (c: CancellationException) {
                _analysis.update { it.copy(busy = false, error = "Analysis cancelled. The original file was not modified.") }
                setProcessing(JobStage.CANCELLED, 0f, 0f, started, jobId, active = false)
            } catch (e: Exception) {
                _analysis.update { it.copy(busy = false, error = friendly(e)) }
                setProcessing(JobStage.FAILED, 0f, 0f, started, jobId, active = false)
            } finally {
                activeJobId = null
            }
        }
    }

    fun cancelProcessing() {
        activeJobId?.let { repo.abort(it) }
        activeJob?.cancel()
        batchJob?.cancel()
        _batch.update { it.copy(running = false) }
        _processing.update { it.copy(active = false, stage = JobStage.CANCELLED) }
    }

    private fun recordHistory(image: LoadedImage, info: SessionInfo, provenance: String) {
        viewModelScope.launch {
            val thumb = historyStore.saveThumbnail(image.bitmap)
            val entry = HistoryEntry(
                id = currentHistoryId ?: UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                displayName = info.displayName,
                format = info.format,
                width = info.width,
                height = info.height,
                provenanceStatus = provenance,
                ssim = null,
                psnr = null,
                thumbFile = thumb,
                outputUri = null,
                note = "Local analysis"
            )
            currentHistoryId = entry.id
            _history.value = historyStore.add(entry)
        }
    }

    fun deleteHistory(id: String) = viewModelScope.launch {
        _history.value = historyStore.delete(id)
    }

    fun newImageSelection() {
        _analysis.value = AnalysisUi()
        _result.value = ResultUi()
        currentImage = null
        currentHistoryId = null
    }

    // ----------------------------------------------------------------- result

    fun openResult() {
        val image = currentImage ?: return
        _result.value = ResultUi(
            available = true,
            before = image.bitmap,
            after = image.bitmap,
            outputBuffer = image.buffer,
            outputWidth = image.width,
            outputHeight = image.height,
            quality = null,
            restored = false
        )
    }

    fun resetRestore() {
        val image = currentImage ?: return
        _result.update {
            it.copy(
                after = image.bitmap,
                outputBuffer = image.buffer,
                outputWidth = image.width,
                outputHeight = image.height,
                quality = null,
                restored = false,
                ops = emptyList(),
                message = null
            )
        }
    }

    fun applyRestore(settings: RestoreSettings) {
        val image = currentImage ?: return
        if (_result.value.busy) return
        if (settings.isNoOp) {
            resetRestore()
            return
        }
        val jobId = UUID.randomUUID().toString()
        activeJobId = jobId
        val started = SystemClock.elapsedRealtime()
        setProcessing(JobStage.RESTORING, 0f, 0.05f, started, jobId)
        _result.update { it.copy(busy = true, error = null, message = null) }
        activeJob = viewModelScope.launch {
            try {
                val output = repo.copyBuffer(image.buffer)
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
                    repo.bitmapFromBuffer(output, image.width, image.height)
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
            } catch (e: Exception) {
                _result.update { it.copy(busy = false, error = friendly(e)) }
                setProcessing(JobStage.FAILED, 0f, 0f, started, jobId, active = false)
            } finally {
                activeJobId = null
            }
        }
    }

    fun updateExportSettings(settings: ExportSettings) {
        _result.update { it.copy(exportSettings = settings) }
    }

    /** Target format after applying the "keep source" rule. Used by legacy SAF export. */
    fun resolvedTargetFormat(): ExportFormat {
        val requested = _result.value.exportSettings.format
        val sourceFormat = currentImage?.format ?: "PNG"
        return when {
            requested != ExportFormat.KEEP -> requested
            sourceFormat == "JPEG" -> ExportFormat.JPEG
            sourceFormat == "WEBP" -> ExportFormat.WEBP
            else -> ExportFormat.PNG
        }
    }

    /** Writes the current working pixels to a user-chosen SAF document (API 26–28 path). */
    fun exportToDocument(uri: Uri) {
        val state = _result.value
        val buffer = state.outputBuffer ?: currentImage?.buffer ?: return
        if (state.busy) return
        val target = resolvedTargetFormat()
        viewModelScope.launch {
            _result.update { it.copy(busy = true, error = null) }
            try {
                val bytes = encodeToBytes(target, buffer, state.outputWidth, state.outputHeight, state.exportSettings)
                withContext(Dispatchers.IO) {
                    getApplication<android.app.Application>().contentResolver
                        .openOutputStream(uri, "w")?.use { it.write(bytes) }
                        ?: throw IllegalStateException("Unable to open the chosen destination")
                }
                _result.update {
                    it.copy(
                        busy = false,
                        savedUri = uri,
                        message = "Saved to chosen location • ${bytes.size / 1024} KB • ${target.label}"
                    )
                }
                updateHistoryAfterExport(uri, target)
            } catch (e: Exception) {
                _result.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    private suspend fun updateHistoryAfterExport(uri: Uri, target: ExportFormat) {
        val id = currentHistoryId ?: return
        val entry = _history.value.firstOrNull { it.id == id } ?: return
        _history.value = historyStore.update(
            entry.copy(
                ssim = _result.value.quality?.ssim,
                psnr = _result.value.quality?.psnr,
                outputUri = uri.toString(),
                note = "Exported ${target.label}"
            )
        )
    }

    fun exportToGallery() {
        val state = _result.value
        val buffer = state.outputBuffer ?: currentImage?.buffer ?: return
        val width = state.outputWidth
        val height = state.outputHeight
        val sourceFormat = currentImage?.format ?: "PNG"
        val requested = state.exportSettings.format
        val target = when {
            requested != ExportFormat.KEEP -> requested
            sourceFormat == "JPEG" -> ExportFormat.JPEG
            sourceFormat == "WEBP" -> ExportFormat.WEBP
            else -> ExportFormat.PNG
        }
        viewModelScope.launch {
            _result.update { it.copy(busy = true, error = null) }
            try {
                val bytes = encodeToBytes(target, buffer, width, height, state.exportSettings)
                val uri = ImageExporter.export(
                    getApplication(), bytes, target.mime, target.extension,
                    currentImage?.displayName ?: "image"
                )
                _result.update {
                    it.copy(
                        busy = false,
                        savedUri = uri,
                        message = "Saved to Gallery/PixelEngine • ${bytes.size / 1024} KB • ${target.label}"
                    )
                }
                currentHistoryId?.let { id ->
                    val entry = _history.value.firstOrNull { it.id == id }
                    if (entry != null) {
                        _history.value = historyStore.update(
                            entry.copy(
                                ssim = state.quality?.ssim,
                                psnr = state.quality?.psnr,
                                outputUri = uri.toString(),
                                note = "Exported ${target.label}"
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                _result.update { it.copy(busy = false, error = friendly(e)) }
            }
        }
    }

    fun shareResult() {
        val state = _result.value
        val buffer = state.outputBuffer ?: return
        val sourceFormat = currentImage?.format ?: "PNG"
        val target = when {
            state.exportSettings.format != ExportFormat.KEEP -> state.exportSettings.format
            sourceFormat == "JPEG" -> ExportFormat.JPEG
            sourceFormat == "WEBP" -> ExportFormat.WEBP
            else -> ExportFormat.PNG
        }
        viewModelScope.launch {
            _result.update { it.copy(busy = true, error = null) }
            try {
                val bytes = encodeToBytes(target, buffer, state.outputWidth, state.outputHeight, state.exportSettings)
                val uri = ImageExporter.prepareShare(getApplication(), bytes, target.mime, target.extension)
                _result.update { it.copy(busy = false, shareUri = uri, shareMime = target.mime) }
            } catch (e: Exception) {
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
        settings: ExportSettings
    ): ByteArray {
        return if (target == ExportFormat.WEBP) {
            withContext(Dispatchers.Default) {
                val bitmap = repo.bitmapFromBuffer(buffer, width, height)
                val out = ByteArrayOutputStream()
                val format = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(format, settings.jpegQuality, out)
                out.toByteArray()
            }
        } else {
            repo.encode(buffer, width, height, target.name, settings.jpegQuality, settings.backgroundColor)
        }
    }

    // -------------------------------------------------------------- engine lab

    fun labLoad(uri: Uri) {
        if (_lab.value.busy) return
        _lab.value = LabUi(busy = true)
        viewModelScope.launch {
            try {
                val image = repo.loadImage(uri, _settings.value.maxPixels)
                val report = repo.analyze(image, UUID.randomUUID().toString()) { _, _, _ -> }
                val originalDetect = repo.detect(image.buffer, image.width, image.height, "pe-lab-key", 40)
                _lab.value = LabUi(
                    busy = false,
                    original = image,
                    report = report,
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
                val marked = repo.copyBuffer(original.buffer)
                val embed = repo.embed(marked, original.width, original.height, key, strength) { _, _, _ -> }
                val quality = repo.compare(original.buffer, marked, original.width, original.height)
                val bitmap = withContext(Dispatchers.Default) {
                    repo.bitmapFromBuffer(marked, original.width, original.height)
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
            it.copy(markedBuffer = null, markedBitmap = null, embed = null, quality = null, detectMarked = null)
        }
    }

    fun clearLab() {
        _lab.value = LabUi()
    }

    // ------------------------------------------------------------------ batch

    fun addBatchUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val existing = _batch.value.items.map { it.uri.toString() }.toSet()
        val additions = uris.filter { it.toString() !in existing }.map {
            val name = repo.fileMeta(it).first
            BatchItem(UUID.randomUUID().toString(), it, name)
        }
        _batch.update { it.copy(items = it.items + additions, error = null) }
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
        batchJob = viewModelScope.launch {
            var index = 0
            while (index < _batch.value.items.size) {
                val item = _batch.value.items[index]
                if (item.state != BatchState.QUEUED) { index++; continue }
                _batch.update { it.copy(currentIndex = index) }
                updateBatchItem(item.id) { it.copy(state = BatchState.RUNNING, detail = "Decoding…") }
                var jobId: String? = null
                try {
                    val image = repo.loadImage(item.uri, _settings.value.maxPixels)
                    jobId = UUID.randomUUID().toString()
                    activeJobId = jobId
                    updateBatchItem(item.id) { it.copy(detail = "Analyzing…") }
                    val report = repo.analyze(image, jobId) { _, _, _ -> }
                    val inspection = repo.inspect(item.uri, image.displayName)
                    updateBatchItem(item.id) {
                        it.copy(
                            state = BatchState.DONE,
                            detail = "Noise σ ${"%.2f".format(report.pixel.noiseSigma)} • FFT ${report.frequency.fftSize} • C2PA ${if (inspection.presence.c2pa) "present" else "not found"}"
                        )
                    }
                } catch (c: CancellationException) {
                    updateBatchItem(item.id) { it.copy(state = BatchState.CANCELLED, detail = "Cancelled") }
                    throw c
                } catch (e: Exception) {
                    updateBatchItem(item.id) { it.copy(state = BatchState.FAILED, detail = friendly(e)) }
                } finally {
                    activeJobId = null
                }
                index++
            }
            _batch.update { it.copy(running = false, currentIndex = -1) }
        }
    }

    fun cancelBatch() {
        activeJobId?.let { repo.abort(it) }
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

    // ----------------------------------------------------------------- helpers

    private fun setProcessing(
        stage: JobStage,
        stageFraction: Float,
        overall: Float,
        startedAt: Long,
        jobId: String?,
        active: Boolean = true
    ) {
        _processing.value = ProcessingUi(
            active = active,
            stage = stage,
            stageFraction = stageFraction.coerceIn(0f, 1f),
            overall = overall.coerceIn(0f, 1f),
            startedAt = startedAt,
            jobId = jobId
        )
    }

    private fun buildRows(
        image: LoadedImage,
        info: SessionInfo,
        inspection: BinaryInspection,
        exif: ExifSummary,
        report: AnalysisReport
    ): List<AnalysisRow> {
        val rows = mutableListOf<AnalysisRow>()
        rows += AnalysisRow(
            "File structure",
            if (inspection.structurallyValid) AnalysisStatus.VALID else AnalysisStatus.ERROR,
            "${inspection.format} • ${inspection.segments.size} container segments" +
                if (inspection.truncatedPrefix) " • prefix inspected" else "",
            details = listOf(
                "Container" to "${inspection.format} (${inspection.mime})",
                "Declared size" to "${inspection.width}×${inspection.height}",
                "Decoded size" to "${image.width}×${image.height}",
                "Pixel layout" to inspection.detail
            ) + inspection.segments.take(8).map { it.name to "${it.bytes} bytes" } +
                inspection.notes.map { "Note" to it }
        )
        rows += AnalysisRow(
            "EXIF",
            if (exif.present) AnalysisStatus.PRESENT else AnalysisStatus.NOT_FOUND,
            if (exif.present) {
                "${exif.values.size} fields" +
                    if (exif.gpsPresent) " • GPS present" else ""
            } else "No EXIF block found",
            details = exif.values.entries.map { it.key to it.value } +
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

    private fun friendly(e: Exception): String {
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
        super.onCleared()
    }
}
