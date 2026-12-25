package com.pixelengine.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.DetectionResult
import com.pixelengine.domain.EmbedResult
import com.pixelengine.domain.QualityMetrics
import com.pixelengine.ui.components.EmptyState
import com.pixelengine.ui.components.ExperimentalBanner
import com.pixelengine.ui.components.InfoRow
import com.pixelengine.ui.components.MetricTile
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.components.ZoomableImage
import com.pixelengine.ui.components.statusColor
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.AccentButton
import com.pixelengine.ui.theme.OnAccentButton
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.OutlineSoft
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import com.pixelengine.viewmodel.AppViewModel
import kotlin.math.roundToInt

@Composable
fun EngineLabScreen(vm: AppViewModel) {
    val lab by vm.lab.collectAsStateWithLifecycle()

    // Saveable: leaving the tab must not silently reset the key that marked the copy.
    var key by rememberSaveable { mutableStateOf("pe-lab-key") }
    var strength by rememberSaveable { mutableIntStateOf(40) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.labLoad(uri, key.trim().ifEmpty { "pe-lab-key" }, strength)
    }
    val createDocument = rememberLauncherForActivityResult(
        remember { ActivityResultContracts.CreateDocument("image/png") }
    ) { uri ->
        if (uri != null) vm.labSaveMarked(uri)
    }
    val launchPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(Modifier.fillMaxSize()) {
        PeTopBar(
            title = "Watermark lab",
            subtitle = "Own encoder · honest limits"
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            ExperimentalBanner(
                "This lab embeds a key-seeded QIM mark into one mid-frequency DCT coefficient per " +
                    "8×8 block and detects it with a key-conditioned z-score. It is a controlled test " +
                    "encoder — not a detector for SynthID, C2PA, or any third-party watermark."
            )

            Spacer(Modifier.height(14.dp))

            if (lab.original == null) {
                EmptyState(
                    title = if (lab.error != null) "Could not load image" else "No test image",
                    body = lab.error
                        ?: "Choose an image to run our own encoder and detector on a copy held in memory.",
                    icon = { Icon(Icons.Outlined.Science, contentDescription = null, tint = Accent) }
                )
                Button(
                    onClick = launchPicker,
                    enabled = !lab.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                ) {
                    Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Choose a test image", fontWeight = FontWeight.SemiBold)
                }
                if (lab.busy) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
                }
                Spacer(Modifier.height(28.dp))
                return@Column
            }

            val original = lab.original ?: return@Column
            val preview = lab.markedBitmap ?: original.bitmap
            ZoomableImage(
                bitmap = preview,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (lab.markedBitmap != null) {
                    "Marked copy held in memory — ${original.width} × ${original.height} px"
                } else {
                    "Original pixels — ${original.width} × ${original.height} px · ${original.format}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            if (lab.busy) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
                Spacer(Modifier.height(4.dp))
                Text("Working in the native engine…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "DETECTION ON ORIGINAL") {
                val detection = lab.detectOriginal
                if (detection == null) {
                    Text(
                        "No detection yet. The original is measured with the current key and strength.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                } else {
                    DetectionBody(detection)
                }
            }

            Spacer(Modifier.height(14.dp))
            SectionCard(label = "TEST MARK") {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent,
                        unfocusedBorderColor = OutlineSoft,
                        focusedLabelColor = Accent,
                        unfocusedLabelColor = TextSecondary,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = Accent
                    )
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Strength", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    Text("$strength", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                }
                Slider(
                    value = strength.toFloat(),
                    onValueChange = { strength = it.roundToInt().coerceIn(10, 100) },
                    valueRange = 10f..100f
                )
                Text(
                    "The key selects which coefficient is modified and which blocks the detector scores. " +
                        "Detection must reuse the same key and strength as embedding; a different key " +
                        "must not produce a detection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { vm.labEmbed(key.trim(), strength) },
                    enabled = !lab.busy && key.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                ) {
                    Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Embed test mark", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { vm.labDetect(key.trim(), strength, marked = false) },
                        enabled = !lab.detecting && !lab.busy && key.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Search, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Detect original", color = TextPrimary)
                    }
                    OutlinedButton(
                        onClick = { vm.labDetect(key.trim(), strength, marked = true) },
                        enabled = !lab.detecting && !lab.busy && key.isNotBlank() && lab.markedBuffer != null,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Search, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Detect marked", color = TextPrimary)
                    }
                }
            }

            val embed = lab.embed
            if (embed != null) {
                Spacer(Modifier.height(14.dp))
                SectionCard(
                    label = "EMBED RESULT",
                    trailing = {
                        StatusChip(
                            if (embed.blocksMarked > 0) "Marked" else "Skipped",
                            if (embed.blocksMarked > 0) Accent else Warning
                        )
                    }
                ) {
                    EmbedBody(embed, lab.quality)
                }
            }

            val markedDetection = lab.detectMarked
            if (markedDetection != null) {
                Spacer(Modifier.height(14.dp))
                SectionCard(label = "DETECTION ON MARKED COPY") {
                    DetectionBody(markedDetection)
                }
            }

            val message = lab.message
            val error = lab.error
            if (message != null || error != null) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (error != null) Danger.copy(alpha = 0.12f) else SurfaceHigh
                ) {
                    Text(
                        error ?: message.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null) Danger else TextSecondary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            if (lab.markedBuffer != null) {
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 29) vm.labSaveMarked()
                        else createDocument.launch("pixelengine_marked.png")
                    },
                    enabled = !lab.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Save marked copy (PNG)", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = vm::labClearMark,
                    enabled = !lab.busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = TextSecondary)
                    Spacer(Modifier.width(8.dp))
                    Text("Discard marked copy", color = TextPrimary)
                }
            }
            Spacer(Modifier.height(14.dp))
            OutlinedButton(
                onClick = launchPicker,
                enabled = !lab.busy && !lab.detecting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, tint = Accent)
                Spacer(Modifier.width(8.dp))
                Text("Load another image", color = TextPrimary)
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun DetectionBody(result: DetectionResult) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(result.detector, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        StatusChip(result.status, statusColor(result.status))
    }
    Spacer(Modifier.height(8.dp))
    InfoRow("Conditioned z-score", "%.3f".format(result.zScore))
    InfoRow("Match rate", "%.4f".format(result.matchRate))
    InfoRow("Bit error rate", "%.4f".format(result.ber))
    InfoRow("Blocks evaluated", "${result.blocksEvaluated}")
    InfoRow("Key hash", result.keyHash)
    InfoRow("Confidence", "%.2f".format(result.confidence))
    Spacer(Modifier.height(8.dp))
    Text(result.calibration, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    Spacer(Modifier.height(6.dp))
    Text(result.limitations, style = MaterialTheme.typography.bodySmall, color = Warning)
    Spacer(Modifier.height(4.dp))
    Text(result.detectorScope, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
}

@Composable
private fun EmbedBody(embed: EmbedResult, quality: QualityMetrics?) {
    InfoRow("Blocks evaluated", "${embed.blocksEvaluated}")
    InfoRow("Blocks marked", "${embed.blocksMarked}")
    InfoRow("Strength", "${embed.strength}")
    InfoRow("Key hash", embed.keyHash)
    if (quality != null) {
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile(
                "PSNR",
                if (quality.psnrInfinite) "∞" else "%.2f dB".format(quality.psnr),
                "marked vs original",
                Modifier.weight(1f)
            )
            MetricTile(
                "SSIM",
                "%.5f".format(quality.ssim),
                "structural similarity",
                Modifier.weight(1f)
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(embed.note, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
}
