package com.pixelengine.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.HistoryEntry
import com.pixelengine.ui.components.InfoRow
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.AccentButton
import com.pixelengine.ui.theme.OnAccentButton
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import com.pixelengine.viewmodel.AppViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    vm: AppViewModel,
    onAnalysisRequested: () -> Unit,
    onOpenClean: () -> Unit,
    onOpenLab: () -> Unit,
    onOpenBatch: () -> Unit,
    onOpenGallery: () -> Unit
) {
    val history by vm.history.collectAsStateWithLifecycle()
    val processing by vm.processing.collectAsStateWithLifecycle()
    val selfTestError by vm.selfTestError.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            vm.analyze(uri)
            onAnalysisRequested()
        }
    }
    val launchPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(Modifier.fillMaxSize()) {
        PeTopBar(
            title = "PixelEngine",
            subtitle = "Offline image inspection & research"
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = SurfaceHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        "Understand the pixels,\nnot the marketing.",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Inspect container structure, metadata presence, pixel statistics and " +
                            "frequency distributions — entirely on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = launchPicker,
                        enabled = !processing.active,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentButton,
                            contentColor = OnAccentButton
                        )
                    ) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (processing.active) "Analysis in progress…" else "Analyze an image",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenClean,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.CleaningServices, contentDescription = null, tint = Accent)
                        Spacer(Modifier.width(10.dp))
                        Text("Clean metadata", color = TextPrimary)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onOpenLab,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Science, contentDescription = null, tint = Accent)
                        Spacer(Modifier.width(10.dp))
                        Text("Watermark research lab", color = TextPrimary)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            SectionCard(label = "ENGINE") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Native C++20 engine", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    StatusChip(
                        if (!vm.engineReady) "Unavailable" else if (selfTestError != null) "Self-test failed" else "Ready",
                        if (vm.engineReady && selfTestError == null) com.pixelengine.ui.theme.Success else Danger
                    )
                }
                Spacer(Modifier.height(10.dp))
                InfoRow("Version", vm.engineVersion)
                InfoRow("Device ABI", android.os.Build.SUPPORTED_ABIS?.firstOrNull() ?: "Unknown")
                (vm.engineLoadError ?: selfTestError)?.let { InfoRow("Engine error", it, Danger) }
            }

            Spacer(Modifier.height(14.dp))

            SectionCard(label = "WHAT THIS APP DOES") {
                HomeFeatureRow(
                    "Container & metadata presence",
                    "Walks JPEG markers, PNG chunks and WebP RIFF chunks to report EXIF, XMP, IPTC, ICC and C2PA markers. Presence is not authenticity."
                )
                HomeFeatureRow(
                    "Pixel & frequency analysis",
                    "Histograms, entropy, noise estimate, edge density, 8×8 blockiness, sampled FFT, DCT bands and Haar wavelets."
                )
                HomeFeatureRow(
                    "Ordinary restoration",
                    "Edge-preserving denoise, JPEG block-edge smoothing, unsharp and tone adjustments with PSNR/SSIM feedback."
                )
                HomeFeatureRow(
                    "Honest watermark research",
                    "Only our own key-seeded test encoder is measurable. Detection results never extend to SynthID or proprietary systems."
                )
            }

            Spacer(Modifier.height(14.dp))

            SectionCard(label = "PRIVACY") {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.WifiOff, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "No INTERNET permission is declared. Nothing leaves the device, and originals are " +
                            "never overwritten — exports go to a new gallery item.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.Security, contentDescription = null, tint = Warning, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Absence of metadata is not evidence of human origin, and presence is not proof of AI " +
                            "generation. PixelEngine reports what can be measured, nothing more.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuickAction(
                    "Batch",
                    Icons.Outlined.Layers,
                    onOpenBatch,
                    Modifier.weight(1f)
                )
                QuickAction(
                    "Library",
                    Icons.Outlined.PhotoLibrary,
                    onOpenGallery,
                    Modifier.weight(1f)
                )
            }

            if (history.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("RECENT", style = MaterialTheme.typography.labelMedium, color = TextSecondary, letterSpacing = 1.sp)
                    Text(
                        "View all",
                        style = MaterialTheme.typography.labelMedium,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenGallery)
                            .padding(horizontal = 12.dp, vertical = 14.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                history.take(3).forEach { entry ->
                    RecentRow(entry, onClick = onOpenGallery)
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun HomeFeatureRow(title: String, body: String) {
    Column(Modifier.padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        Spacer(Modifier.height(3.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}

@Composable
private fun QuickAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(72.dp),
        shape = RoundedCornerShape(16.dp),
        color = SurfaceHigh
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun RecentRow(entry: HistoryEntry, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = com.pixelengine.ui.theme.SurfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val thumb = remember(entry.thumbFile) {
                entry.thumbFile?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SurfaceHigh),
                contentAlignment = Alignment.Center
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = TextSecondary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1
                )
                Text(
                    "${entry.format} · ${entry.width}×${entry.height} · ${formatDate(entry.timestamp)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1
                )
            }
            StatusChip(entry.provenanceStatus)
        }
    }
}

internal fun formatDate(timestamp: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestamp))
