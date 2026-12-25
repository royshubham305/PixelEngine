package com.pixelengine.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.BuildConfig
import com.pixelengine.domain.ExportFormat
import com.pixelengine.repository.AppSettings
import com.pixelengine.ui.components.InfoRow
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.viewmodel.AppViewModel
import kotlin.math.roundToInt

/** The engine rejects images above 64 MP, so a larger budget would have no effect. */
private const val MAX_BUDGET_MB = 512

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var budget by remember(settings.memoryBudgetMb) { mutableIntStateOf(settings.memoryBudgetMb.coerceAtMost(MAX_BUDGET_MB)) }
    var quality by remember(settings.jpegQuality) { mutableIntStateOf(settings.jpegQuality) }

    Column(Modifier.fillMaxSize()) {
        PeTopBar(title = "Settings", subtitle = "Offline by design")
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            SectionCard(label = "APPEARANCE") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Palette, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Theme", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeChip("System", "system", settings.theme, vm::updateTheme)
                    ThemeChip("Dark", "dark", settings.theme, vm::updateTheme)
                    ThemeChip("Light", "light", settings.theme, vm::updateTheme)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "The dark palette is the default. Light mode keeps the same information density.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "DEFAULT EXPORT") {
                Text(
                    "Preselected format when a new restoration workspace opens. You can always change it " +
                        "per export.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ExportFormat.entries.forEach { format ->
                        FilterChip(
                            selected = settings.defaultFormat == format.name ||
                                (settings.defaultFormat == "KEEP" && format == ExportFormat.KEEP),
                            onClick = { vm.updateDefaultFormat(format.name) },
                            label = { Text(format.label) },
                            colors = chipColors()
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("JPEG / WebP quality", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    Text("$quality", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                }
                Slider(
                    value = quality.toFloat(),
                    onValueChange = { quality = it.roundToInt().coerceIn(60, 100) },
                    onValueChangeFinished = { vm.updateJpegQuality(quality) },
                    valueRange = 60f..100f
                )
                Text(
                    "PNG is always lossless. WebP encoding uses the platform codec; the native encoder " +
                        "reports WebP as unsupported by design.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "MEMORY BUDGET") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Memory, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Decode ceiling", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Spacer(Modifier.weight(1f))
                    Text("$budget MB", style = MaterialTheme.typography.titleSmall, color = Accent)
                }
                Slider(
                    value = budget.toFloat(),
                    onValueChange = { budget = (it / 32f).roundToInt() * 32 },
                    onValueChangeFinished = { vm.updateMemoryBudget(budget) },
                    valueRange = 128f..MAX_BUDGET_MB.toFloat()
                )
                val mp = AppSettings(memoryBudgetMb = budget).maxPixels / 1_000_000L
                InfoRow("Approximate pixel budget", "≈ $mp megapixels per image")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Images above the budget are rejected before decoding with a clear error instead of " +
                        "risking an out-of-memory crash. Raise it carefully on high-resolution devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "PRIVACY & STORAGE") {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.WifiOff, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("No network access", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "The manifest declares no INTERNET permission. There are no accounts, ads, " +
                                "analytics, or remote APIs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Originals are opened read-only. Exports are written as a new MediaStore item under " +
                        "Pictures/PixelEngine. Export re-encoding does not carry source EXIF/XMP/IPTC blocks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "ABOUT") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("PixelEngine", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(10.dp))
                InfoRow("App version", BuildConfig.VERSION_NAME)
                InfoRow("Native engine", vm.engineVersion)
                InfoRow("Detector", "pe-ss-dct-qim-1.0")
                InfoRow("Native library", if (vm.engineReady) "Loaded" else "Unavailable")
                vm.engineLoadError?.let { InfoRow("Load error", it) }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Minimum Android 8.0 (API 26). Primary ABI arm64-v8a, with x86_64 for emulators. " +
                        "Image decoding uses platform codecs; stb_image is bundled for the standalone " +
                        "native harness (public domain / MIT).",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "PixelEngine does not detect or remove SynthID or third-party watermarks. Absence of " +
                        "metadata is not proof of human origin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun ThemeChip(label: String, value: String, selectedValue: String, onSelect: (String) -> Unit) {
    FilterChip(
        selected = selectedValue == value,
        onClick = { onSelect(value) },
        label = { Text(label) },
        colors = chipColors()
    )
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Accent.copy(alpha = 0.18f),
    selectedLabelColor = Accent,
    labelColor = TextSecondary
)
