package com.pixelengine.ui.screens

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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.BatchState
import com.pixelengine.ui.components.EmptyState
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.AccentButton
import com.pixelengine.ui.theme.OnAccentButton
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.SurfaceCard
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import com.pixelengine.viewmodel.AppViewModel
import com.pixelengine.viewmodel.BatchItem

@Composable
fun BatchScreen(vm: AppViewModel, onOpenAnalysis: () -> Unit) {
    val processing by vm.processing.collectAsStateWithLifecycle()
    val batch by vm.batch.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) vm.addBatchUris(uris)
    }
    val launchPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    val total = batch.items.size
    val done = batch.items.count { it.state == BatchState.DONE }
    val failed = batch.items.count { it.state == BatchState.FAILED || it.state == BatchState.CANCELLED }

    Column(Modifier.fillMaxSize()) {
        PeTopBar(
            title = "Batch",
            subtitle = if (total == 0) "Nothing queued" else "$done of $total analyzed"
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            SectionCard(label = "SEQUENTIAL OFFLINE QUEUE") {
                Text(
                    "Images are analyzed one at a time so peak memory stays within the configured budget " +
                        "(${settings.memoryBudgetMb} MB ≈ ${settings.maxPixels / 1_000_000} MP per image). " +
                        "Nothing is uploaded and originals are never modified.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = launchPicker,
                        enabled = !batch.running,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                    ) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add images", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = vm::clearBatch,
                        enabled = !batch.running && total > 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Clear queue", color = TextPrimary)
                    }
                }
            }

            if (batch.running) {
                Spacer(Modifier.height(14.dp))
                Surface(shape = RoundedCornerShape(16.dp), color = SurfaceHigh) {
                    Column(Modifier.padding(16.dp)) {
                        val current = batch.items.getOrNull(batch.currentIndex)
                        Text(
                            "Analyzing ${(batch.currentIndex + 1).coerceAtLeast(1)} of $total",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        if (current != null) {
                            Text(
                                current.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { if (total > 0) (done + failed).toFloat() / total else 0f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = Accent,
                            trackColor = SurfaceCard
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = vm::cancelBatch,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Cancel batch", color = TextPrimary)
                        }
                    }
                }
            }

            if (total > 0 && !batch.running) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = vm::startBatch,
                        enabled = batch.items.any { it.state == BatchState.QUEUED || it.state == BatchState.FAILED },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                    ) {
                        Text("Start analysis", fontWeight = FontWeight.SemiBold)
                    }
                    if (failed > 0) {
                        OutlinedButton(
                            onClick = vm::retryFailedBatch,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Retry failed", color = TextPrimary)
                        }
                    }
                }
            }

            batch.error?.let {
                Spacer(Modifier.height(10.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = Danger.copy(alpha = 0.12f)) {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Danger,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            if (total == 0) {
                EmptyState(
                    title = "Queue is empty",
                    body = "Add several images to inspect them sequentially. Each result stays on this device.",
                    icon = { Icon(Icons.Outlined.Layers, contentDescription = null, tint = Accent) }
                )
            } else {
                batch.items.forEachIndexed { index, item ->
                    BatchRow(
                        item = item,
                        index = index,
                        isCurrent = batch.running && index == batch.currentIndex,
                        onRemove = { vm.removeBatchItem(item.id) },
                        canRemove = !batch.running,
                        onOpen = {
                            vm.analyze(item.uri)
                            onOpenAnalysis()
                        }.takeIf { item.state == BatchState.DONE && !batch.running && !processing.active }
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun BatchRow(
    item: BatchItem,
    index: Int,
    isCurrent: Boolean,
    canRemove: Boolean,
    onRemove: () -> Unit,
    onOpen: (() -> Unit)?
) {
    val label = when (item.state) {
        BatchState.QUEUED -> "Queued"
        BatchState.RUNNING -> "Analyzing"
        BatchState.DONE -> "Done"
        BatchState.FAILED -> "Failed"
        BatchState.CANCELLED -> "Cancelled"
    }
    val color = when (item.state) {
        BatchState.DONE -> com.pixelengine.ui.theme.Success
        BatchState.RUNNING -> Accent
        BatchState.FAILED -> Danger
        BatchState.CANCELLED -> Warning
        BatchState.QUEUED -> TextSecondary
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isCurrent) SurfaceHigh else SurfaceCard,
        onClick = onOpen ?: {},
        enabled = onOpen != null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "%02d".format(index + 1),
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
                modifier = Modifier.width(26.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1
                )
                if (item.detail.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 2
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            StatusChip(label, color)
            if (canRemove) {
                IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Remove ${item.name}",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}
