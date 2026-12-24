package com.pixelengine.ui.screens

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.JobStage
import com.pixelengine.ui.components.AnalysisRowCard
import com.pixelengine.ui.components.ChartCaption
import com.pixelengine.ui.components.EmptyState
import com.pixelengine.ui.components.FftPreview
import com.pixelengine.ui.components.HistogramChart
import com.pixelengine.ui.components.InfoRow
import com.pixelengine.ui.components.MetricTile
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.RadialSpectrum
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.components.WaveletBars
import com.pixelengine.ui.components.ZoomableImage
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.AccentDeep
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import com.pixelengine.viewmodel.AnalysisUi
import com.pixelengine.viewmodel.AppViewModel
import com.pixelengine.viewmodel.ProcessingUi
import kotlinx.coroutines.delay

@Composable
fun AnalysisScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenResult: () -> Unit
) {
    val analysis by vm.analysis.collectAsStateWithLifecycle()
    val processing by vm.processing.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.analyze(uri)
    }
    val launchPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        PeTopBar(
            title = "Analysis",
            subtitle = analysis.image?.displayName ?: "Not loaded",
            onBack = onBack
        )
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when {
                analysis.busy -> ProcessingPane(
                    processing = processing,
                    onCancel = vm::cancelProcessing,
                    modifier = Modifier.fillMaxSize()
                )

                analysis.image == null -> Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    EmptyState(
                        title = if (analysis.error != null) "Analysis failed" else "No image loaded",
                        body = analysis.error
                            ?: "Pick a JPEG, PNG or WebP image to inspect its structure, metadata presence and pixel statistics.",
                        icon = { Icon(Icons.Outlined.Image, contentDescription = null, tint = Accent) }
                    )
                    Button(
                        onClick = launchPicker,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = AccentDeep)
                    ) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text("Choose an image", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(24.dp))
                }

                else -> AnalysisContent(
                    analysis = analysis,
                    onOpenResult = onOpenResult,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun ProcessingPane(processing: ProcessingUi, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(processing.active, processing.startedAt) {
        while (processing.active) {
            elapsed = SystemClock.elapsedRealtime() - processing.startedAt
            delay(200)
        }
    }

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(30.dp))
        Text(
            "Working on-device",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "All processing runs in the native engine. The original file is never modified.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
        Spacer(Modifier.height(24.dp))

        SectionCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(processing.stage.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(
                    "${(processing.overall * 100).toInt()}%  ·  ${formatElapsed(elapsed)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { processing.overall },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
                color = Accent,
                trackColor = SurfaceHigh
            )
            Spacer(Modifier.height(18.dp))
            PipelineStage("Decode with platform codecs", JobStage.DECODING, processing.stage)
            PipelineStage("Inspect container & metadata", JobStage.INSPECTING, processing.stage)
            PipelineStage("Pixel statistics", JobStage.PIXEL_ANALYSIS, processing.stage)
            PipelineStage("FFT · DCT · wavelets", JobStage.FREQUENCY_ANALYSIS, processing.stage)
            PipelineStage("Experimental detector", JobStage.WATERMARK_RESEARCH, processing.stage)
            PipelineStage("Quality verification", JobStage.QUALITY, processing.stage)
        }

        Spacer(Modifier.height(18.dp))
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Cancel analysis", color = TextPrimary)
        }
        Spacer(Modifier.height(32.dp))
    }
}

private val pipeline = listOf(
    JobStage.DECODING,
    JobStage.INSPECTING,
    JobStage.PIXEL_ANALYSIS,
    JobStage.FREQUENCY_ANALYSIS,
    JobStage.WATERMARK_RESEARCH,
    JobStage.QUALITY
)

@Composable
private fun PipelineStage(label: String, stage: JobStage, current: JobStage) {
    val currentIndex = pipeline.indexOf(current).let { if (it < 0) pipeline.size else it }
    val index = pipeline.indexOf(stage)
    val done = index in 0 until currentIndex
    val active = index == currentIndex
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(
                    when {
                        done -> Accent.copy(alpha = 0.18f)
                        active -> Accent.copy(alpha = 0.28f)
                        else -> SurfaceHigh
                    },
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (done) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = Accent, modifier = Modifier.size(13.dp))
            } else {
                Box(
                    Modifier
                        .size(6.dp)
                        .background(if (active) Accent else TextSecondary.copy(alpha = 0.4f), CircleShape)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                active -> TextPrimary
                done -> TextSecondary
                else -> TextSecondary.copy(alpha = 0.55f)
            }
        )
    }
}

@Composable
private fun AnalysisContent(analysis: AnalysisUi, onOpenResult: () -> Unit, modifier: Modifier = Modifier) {
    val image = analysis.image ?: return
    val report = analysis.report
    val info = analysis.info

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))

        ZoomableImage(
            bitmap = image.bitmap,
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
        )

        if (analysis.error != null) {
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = Danger.copy(alpha = 0.12f)) {
                Text(
                    analysis.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        SectionCard(label = "SOURCE") {
            if (info != null) {
                InfoRow("Format", "${info.format} · ${info.mime}")
                InfoRow("Dimensions", "${info.width} × ${info.height} px")
                InfoRow("File size", formatBytes(info.sizeBytes))
                InfoRow("Alpha channel", if (info.hasAlpha) "Present" else "None")
                InfoRow("Orientation", info.orientation)
                InfoRow("Color space", info.colorSpace)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Provenance metadata", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                StatusChip(analysis.provenance)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                analysis.provenanceNote,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }

        if (report != null) {
            Spacer(Modifier.height(14.dp))
            SectionCard(label = "PIXEL STATISTICS") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        "Noise σ",
                        "%.2f".format(report.pixel.noiseSigma),
                        "Immerkær estimate",
                        Modifier.weight(1f)
                    )
                    MetricTile(
                        "Entropy",
                        "%.2f".format(report.pixel.luma.entropy),
                        "bits / luma",
                        Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        "Edges",
                        "%.1f%%".format(report.pixel.edgeDensity * 100),
                        "Sobel density",
                        Modifier.weight(1f)
                    )
                    MetricTile(
                        "Blockiness",
                        "%.3f".format(report.pixel.blockiness),
                        "boundary excess",
                        Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                InfoRow("Mean luminance", "%.2f".format(report.pixel.luma.mean))
                InfoRow("Luminance σ", "%.2f".format(report.pixel.luma.stdDev))
                InfoRow("Sharpness ∇²", "%.1f".format(report.pixel.sharpness))
                InfoRow("Alpha coverage", "%.1f%%".format(report.pixel.alphaCoverage * 100))
                InfoRow("Pixels measured", "${report.pixel.pixels}")
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "HISTOGRAMS") {
                HistogramChart(
                    histR = report.pixel.histR,
                    histG = report.pixel.histG,
                    histB = report.pixel.histB,
                    histLuma = report.pixel.histLuma
                )
                ChartCaption("RGB channels with luminance fill · log-scaled counts")
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "FREQUENCY DOMAIN") {
                Text("FFT log-magnitude", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                FftPreview(
                    base64 = report.frequency.previewBase64,
                    width = report.frequency.previewWidth,
                    height = report.frequency.previewHeight
                )
                ChartCaption(report.frequency.samplingNote)
                Spacer(Modifier.height(14.dp))
                Text("Radial energy spectrum", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                RadialSpectrum(report.frequency.radial)
                ChartCaption("Normalized energy from low (left) to high (right) frequencies.")
                Spacer(Modifier.height(14.dp))
                InfoRow("FFT size", "${report.frequency.fftSize} × ${report.frequency.fftSize}")
                InfoRow("DCT blocks", "${report.frequency.dct.blocks}")
                InfoRow("DCT mid-band ratio", "%.4f".format(report.frequency.dct.midFrequencyRatio))
                InfoRow("DCT high-band ratio", "%.4f".format(report.frequency.dct.highFrequencyRatio))
                InfoRow("DCT DC variance", "%.2f".format(report.frequency.dct.dcVariance))
                Spacer(Modifier.height(14.dp))
                Text("Haar wavelet detail", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                WaveletBars(
                    report.frequency.wavelet.level1DetailRatio,
                    report.frequency.wavelet.level2DetailRatio,
                    report.frequency.wavelet.level3DetailRatio
                )
                ChartCaption(
                    "L1 %.3f · L2 %.3f · L3 %.3f (detail energy share)".format(
                        report.frequency.wavelet.level1DetailRatio,
                        report.frequency.wavelet.level2DetailRatio,
                        report.frequency.wavelet.level3DetailRatio
                    )
                )
            }

            if (report.warnings.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Surface(shape = RoundedCornerShape(14.dp), color = Warning.copy(alpha = 0.10f)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("WARNINGS", style = MaterialTheme.typography.labelSmall, color = Warning)
                        Spacer(Modifier.height(6.dp))
                        report.warnings.forEach {
                            Text("• $it", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            "EVIDENCE",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        analysis.rows.forEach { row ->
            AnalysisRowCard(row)
            Spacer(Modifier.height(8.dp))
        }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onOpenResult,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = AccentDeep)
        ) {
            Text("Open restoration workspace", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onOpenResult, modifier = Modifier.fillMaxWidth()) {
            Text(
                "Restoration changes pixels; it is not watermark removal.",
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Spacer(Modifier.height(28.dp))
    }
}

internal fun formatElapsed(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return if (minutes > 0) "%d:%02d".format(minutes, seconds) else "%ds".format(seconds)
}

internal fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "Unknown"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
}
