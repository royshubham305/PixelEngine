package com.pixelengine.ui.screens

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ImageNotSupported
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.ExportFormat
import com.pixelengine.ui.components.CompareSlider
import com.pixelengine.ui.components.EmptyState
import com.pixelengine.ui.components.InfoRow
import com.pixelengine.ui.components.MetricTile
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.AccentButton
import com.pixelengine.ui.theme.OnAccentButton
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.Success
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import com.pixelengine.viewmodel.AppViewModel
import kotlin.math.roundToInt

@Composable
fun ResultScreen(vm: AppViewModel, onBack: () -> Unit) {
    val result by vm.result.collectAsStateWithLifecycle()
    val processing by vm.processing.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        if (!vm.result.value.available) vm.openResult()
    }

    LaunchedEffect(result.shareUri) {
        val uri = result.shareUri ?: return@LaunchedEffect
        val intent = Intent.createChooser(
            com.pixelengine.storage.ImageExporter.shareIntent(uri, result.shareMime),
            "Share image"
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        vm.clearShareRequest()
    }

    val restore = result.restore

    val createDocument = rememberLauncherForActivityResult(
        remember(result.targetFormat) { ActivityResultContracts.CreateDocument(result.targetFormat.mime) }
    ) { uri ->
        if (uri != null) vm.exportToDocument(uri)
    }

    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        PeTopBar(
            title = "Restore & export",
            subtitle = if (result.restored) "Adjusted copy in memory" else "Original pixels",
            onBack = onBack
        )
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (!result.available) {
                EmptyState(
                    title = "No image in this workspace",
                    body = "Analyze an image first, then apply ordinary restoration and export a new copy.",
                    icon = { Icon(Icons.Outlined.ImageNotSupported, contentDescription = null, tint = TextSecondary) }
                )
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    Spacer(Modifier.height(8.dp))

                    val before = result.before
                    val after = result.after
                    if (before != null && after != null) {
                        CompareSlider(before = before, after = after)
                        Text(
                            "Drag to compare the original pixels (left) with the working copy (right).",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }

                    if (result.busy) {
                        Spacer(Modifier.height(14.dp))
                        Surface(shape = RoundedCornerShape(14.dp), color = SurfaceHigh) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    if (processing.active) processing.stage.label else "Working…",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                Spacer(Modifier.height(10.dp))
                                if (processing.active) {
                                    LinearProgressIndicator(
                                        progress = { processing.overall },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp),
                                        color = Accent,
                                        trackColor = SurfaceHigh
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = Accent,
                                        trackColor = SurfaceHigh
                                    )
                                }
                                // Only the filter pass has cancellation checkpoints; encoding does not.
                                if (processing.active) {
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = vm::cancelProcessing,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Cancel", color = TextPrimary)
                                    }
                                }
                            }
                        }
                    }

                    val quality = result.quality
                    if (quality != null) {
                        Spacer(Modifier.height(14.dp))
                        SectionCard(
                            label = "QUALITY VS ORIGINAL",
                            trailing = {
                                StatusChip(
                                    if (quality.identical) "Identical" else if (quality.psnrInfinite || quality.psnr >= 40) "High fidelity" else "Adjusted",
                                    if (quality.identical) Success else Accent
                                )
                            }
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetricTile(
                                    "PSNR",
                                    if (quality.psnrInfinite) "∞" else "%.2f dB".format(quality.psnr),
                                    if (quality.psnrInfinite) "identical buffers" else "peak signal-to-noise",
                                    Modifier.weight(1f)
                                )
                                MetricTile(
                                    "SSIM",
                                    "%.5f".format(quality.ssim),
                                    "8×8 windows, stride 4",
                                    Modifier.weight(1f)
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            InfoRow("Max channel delta", "${quality.maxAbsDiff}")
                            InfoRow("MSE", "%.4f".format(quality.mse))
                            Spacer(Modifier.height(8.dp))
                            Text(
                                quality.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    SectionCard(label = "ORDINARY RESTORATION") {
                        RestoreSlider("Edge-preserving denoise", restore.denoise, 0..100) {
                            vm.updateRestore(restore.copy(denoise = it))
                        }
                        RestoreSlider("JPEG block edges", restore.artifactReduction, 0..100) {
                            vm.updateRestore(restore.copy(artifactReduction = it))
                        }
                        RestoreSlider("Unsharp mask", restore.sharpen, 0..100) {
                            vm.updateRestore(restore.copy(sharpen = it))
                        }
                        RestoreSlider("Contrast", restore.contrast, -100..100) {
                            vm.updateRestore(restore.copy(contrast = it))
                        }
                        RestoreSlider("Saturation", restore.saturation, -100..100) {
                            vm.updateRestore(restore.copy(saturation = it))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { vm.applyRestore() },
                                enabled = !result.busy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                            ) {
                                Icon(Icons.Outlined.AutoFixHigh, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Apply", fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = vm::resetRestore,
                                enabled = !result.busy,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Outlined.RestartAlt, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Reset", color = TextPrimary)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Restoration smooths, sharpens and tone-maps pixels. It is not watermark " +
                                "removal and does not claim to defeat any provenance system.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    SectionCard(label = "EXPORT") {
                        Text(
                            "Output ${result.outputWidth} × ${result.outputHeight} px",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ExportFormat.entries.forEach { format ->
                                FilterChip(
                                    selected = result.exportSettings.format == format,
                                    onClick = {
                                        vm.updateExportSettings(result.exportSettings.copy(format = format))
                                    },
                                    label = { Text(format.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Accent.copy(alpha = 0.18f),
                                        selectedLabelColor = Accent,
                                        labelColor = TextSecondary
                                    )
                                )
                            }
                        }
                        val target = result.targetFormat
                        if (result.exportSettings.format == ExportFormat.KEEP) {
                            Text(
                                "Source is ${result.sourceFormat}; the copy will be ${target.label}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        if (target == ExportFormat.JPEG && result.hasAlpha) {
                            Text(
                                "JPEG has no transparency: transparent areas become white. Choose PNG or WebP to keep them.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Warning
                            )
                        }
                        val needsQuality = target == ExportFormat.JPEG || target == ExportFormat.WEBP
                        if (needsQuality) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Quality", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                                Text("${result.exportSettings.jpegQuality}", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            }
                            Slider(
                                value = result.exportSettings.jpegQuality.toFloat(),
                                onValueChange = {
                                    vm.updateExportSettings(
                                        result.exportSettings.copy(jpegQuality = it.roundToInt().coerceIn(60, 100))
                                    )
                                },
                                valueRange = 60f..100f
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Exports are re-encoded and never include the source EXIF/XMP/IPTC blocks. " +
                                "The original file is left byte-for-byte untouched.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= 29) {
                                    vm.exportToGallery()
                                } else {
                                    createDocument.launch("pixelengine_export.${target.extension}")
                                }
                            },
                            enabled = !result.busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (Build.VERSION.SDK_INT >= 29) "Save to Gallery" else "Save a copy…",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = vm::shareResult,
                            enabled = !result.busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null, tint = Accent)
                            Spacer(Modifier.width(8.dp))
                            Text("Share a copy", color = TextPrimary)
                        }
                    }

                    val message = result.message
                    val error = result.error
                    if (message != null || error != null) {
                        Spacer(Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (error != null) Danger.copy(alpha = 0.12f) else Success.copy(alpha = 0.10f)
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    error ?: message.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (error != null) Danger else TextSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "Dismiss",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Accent,
                                    modifier = Modifier
                                        .padding(start = 10.dp)
                                        .clickable { vm.clearResultMessage() }
                                        .padding(horizontal = 6.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun RestoreSlider(
    label: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit
) {
    Column(Modifier.padding(top = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Text("$value", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(range.first, range.last)) },
            valueRange = range.first.toFloat()..range.last.toFloat()
        )
    }
}
