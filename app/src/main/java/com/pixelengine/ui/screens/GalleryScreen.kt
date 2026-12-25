package com.pixelengine.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.HistoryEntry
import com.pixelengine.storage.ImageExporter
import com.pixelengine.ui.components.EmptyState
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.SurfaceCard
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.viewmodel.AppViewModel

@Composable
fun GalleryScreen(vm: AppViewModel) {
    val history by vm.history.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        PeTopBar(
            title = "Library",
            subtitle = "${history.size} local ${if (history.size == 1) "entry" else "entries"}",
            actions = {
                if (history.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text("Clear", color = TextSecondary)
                    }
                }
            }
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Local analysis history only. Thumbnails and summaries live in app storage; deleting them " +
                    "never touches originals or gallery exports.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
            Spacer(Modifier.height(10.dp))

            if (history.isEmpty()) {
                EmptyState(
                    title = "No analyses yet",
                    body = "Analyze an image and its summary will appear here. Everything stays on this device.",
                    icon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = Accent) }
                )
            } else {
                history.forEach { entry ->
                    HistoryCard(entry = entry, onDelete = { vm.deleteHistory(entry.id) })
                    Spacer(Modifier.height(10.dp))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear analysis history?") },
            text = {
                Text(
                    "This removes local summaries and thumbnails. Original images, exported copies and " +
                        "gallery files are not deleted."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.clearHistory()
                        confirmClear = false
                    }
                ) { Text("Clear history", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun HistoryCard(entry: HistoryEntry, onDelete: () -> Unit) {
    val context = LocalContext.current
    Surface(shape = RoundedCornerShape(16.dp), color = SurfaceCard, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            val thumb = remember(entry.thumbFile) {
                entry.thumbFile?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
            }
            Box(
                Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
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
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${entry.format} · ${entry.width}×${entry.height} · ${formatDate(entry.timestamp)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusChip(entry.provenanceStatus)
                    entry.psnr?.let { psnr ->
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "PSNR %.1f dB".format(psnr),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    entry.ssim?.let { ssim ->
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "SSIM %.4f".format(ssim),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                val exported = entry.outputUri
                if (exported != null) {
                    Text(
                        "Open export",
                        style = MaterialTheme.typography.labelMedium,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val opened = runCatching {
                                    context.startActivity(ImageExporter.viewIntent(Uri.parse(exported)))
                                }.isSuccess
                                if (!opened) {
                                    Toast.makeText(context, "The exported file is no longer available", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(vertical = 12.dp, horizontal = 4.dp)
                    )
                }
                if (entry.note.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(entry.note, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "Remove ${entry.displayName} from history",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
