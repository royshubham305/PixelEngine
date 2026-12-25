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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixelengine.domain.CleanState
import com.pixelengine.ui.components.EmptyState
import com.pixelengine.ui.components.PeTopBar
import com.pixelengine.ui.components.SectionCard
import com.pixelengine.ui.components.StatusChip
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.AccentButton
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.OnAccentButton
import com.pixelengine.ui.theme.Success
import com.pixelengine.ui.theme.SurfaceCard
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import com.pixelengine.viewmodel.AppViewModel
import com.pixelengine.viewmodel.CleanItem

@Composable
fun CleanScreen(vm: AppViewModel, onBack: () -> Unit) {
    val clean by vm.clean.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        vm.addCleanUris(uris)
    }
    // Android 8–9 has no permission-free gallery write, so each copy is saved through the document picker.
    val savesToGallery = Build.VERSION.SDK_INT >= 29
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { uri ->
        val id = pendingId
        pendingId = null
        if (uri != null && id != null) vm.cleanToDocument(id, uri)
    }
    val remaining = clean.items.count { it.state != CleanState.DONE }

    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        PeTopBar(
            title = "Clean metadata",
            subtitle = "Remove hidden file information",
            onBack = onBack,
            actions = {
                if (clean.items.isNotEmpty() && !clean.busy) {
                    TextButton(onClick = vm::clearClean) { Text("Clear", color = TextSecondary) }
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
            SectionCard(label = "WHAT THIS REMOVES") {
                Text(
                    "Location, camera details, software, dates, embedded text and Content Credentials (C2PA). " +
                        "You get a new, re-encoded copy; the original is not changed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "This cleans file information only. It does not detect or remove invisible watermarks " +
                        "in the pixels, such as SynthID, so a clean copy may still be identified as AI-made.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Warning
                )
            }
            Spacer(Modifier.height(14.dp))
            PrimaryOrOutlined(
                primary = clean.items.isEmpty(),
                text = if (clean.items.isEmpty()) "Choose pictures" else "Add more pictures",
                enabled = !clean.busy
            ) {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            if (savesToGallery && remaining > 0) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { vm.cleanAll() },
                    enabled = !clean.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
                ) {
                    Icon(Icons.Outlined.CleaningServices, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (remaining == 1) "Save clean copy" else "Save $remaining clean copies",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            if (clean.busy) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
            }
            Spacer(Modifier.height(14.dp))
            if (clean.items.isEmpty()) {
                EmptyState(
                    title = "No pictures chosen",
                    body = "Pick one or more pictures to see what information is hidden in each file.",
                    icon = { Icon(Icons.Outlined.CleaningServices, contentDescription = null, tint = Accent) }
                )
            }
            clean.items.forEach { item ->
                CleanCard(
                    item = item,
                    enabled = !clean.busy,
                    onRemove = { vm.removeCleanItem(item.id) },
                    onSave = {
                        pendingId = item.id
                        createDocument.launch(item.name.substringBeforeLast('.') + "_clean")
                    }.takeIf { !savesToGallery && item.state != CleanState.DONE }
                )
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PrimaryOrOutlined(primary: Boolean, text: String, enabled: Boolean, onClick: () -> Unit) {
    val modifier = Modifier
        .fillMaxWidth()
        .height(if (primary) 52.dp else 48.dp)
    val shape = RoundedCornerShape(14.dp)
    if (primary) {
        Button(
            onClick = onClick, enabled = enabled, modifier = modifier, shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = AccentButton, contentColor = OnAccentButton)
        ) {
            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text(text, fontWeight = FontWeight.SemiBold)
        }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier, shape = shape) {
            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, tint = Accent)
            Spacer(Modifier.width(10.dp))
            Text(text, color = TextPrimary)
        }
    }
}

@Composable
private fun CleanCard(item: CleanItem, enabled: Boolean, onRemove: () -> Unit, onSave: (() -> Unit)?) {
    val (label, color) = when (item.state) {
        CleanState.SCANNING -> "Checking" to Accent
        CleanState.READY -> if (item.found.isEmpty()) "Nothing found" to TextSecondary else "${item.found.size} found" to Warning
        CleanState.CLEANING -> "Cleaning" to Accent
        CleanState.DONE -> "Clean copy saved" to Success
        CleanState.FAILED -> "Failed" to Danger
    }
    Surface(shape = RoundedCornerShape(16.dp), color = SurfaceCard, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp, end = 6.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(label, color)
                IconButton(onClick = onRemove, enabled = enabled) {
                    Icon(Icons.Outlined.Close, contentDescription = "Remove ${item.name}", tint = TextSecondary)
                }
            }
            if (item.found.isNotEmpty()) {
                Text("In the original:", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                item.found.forEach {
                    Text("• $it", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                }
            }
            if (item.detail.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    item.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.state == CleanState.FAILED) Danger else TextSecondary
                )
            }
            if (onSave != null) {
                TextButton(onClick = onSave, enabled = enabled && item.state != CleanState.SCANNING) {
                    Text("Save clean copy…", color = Accent)
                }
            }
        }
    }
}
