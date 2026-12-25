package com.pixelengine.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelengine.domain.AnalysisRow
import com.pixelengine.domain.AnalysisStatus
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.Danger
import com.pixelengine.ui.theme.Success
import com.pixelengine.ui.theme.SurfaceCard
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning

@Composable
@ReadOnlyComposable
fun statusColor(status: AnalysisStatus): Color = when (status) {
    AnalysisStatus.VALID, AnalysisStatus.PRESENT -> Success
    AnalysisStatus.NOT_FOUND -> TextSecondary
    AnalysisStatus.UNSUPPORTED, AnalysisStatus.INCONCLUSIVE -> Warning
    AnalysisStatus.ERROR -> Danger
}

@Composable
@ReadOnlyComposable
fun statusColor(label: String?): Color = when (label) {
    "Valid", "Present", "Done", "Detected", "Ready" -> Success
    "Unsupported", "Inconclusive", "Warning" -> Warning
    "Error", "Failed" -> Danger
    "Not Found", "NotDetected", "Queued" -> TextSecondary
    else -> TextSecondary
}

@Composable
fun StatusChip(text: String, color: Color = statusColor(text), modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.12f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text,
                color = color,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    TopAppBar(
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge, color = TextPrimary, maxLines = 1)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
                }
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                }
            }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = TextPrimary
        )
    )
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    label: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = SurfaceCard
    ) {
        Column(Modifier.padding(18.dp)) {
            if (label != null || trailing != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary,
                        letterSpacing = 1.sp
                    )
                    trailing?.invoke()
                }
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

@Composable
fun InfoRow(label: String, value: String, valueColor: Color = TextPrimary) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary,
            modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(16.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor,
            modifier = Modifier.weight(1.4f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
fun MetricTile(label: String, value: String, sub: String? = null, modifier: Modifier = Modifier, accent: Color = Accent) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = SurfaceHigh) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = TextSecondary, maxLines = 1)
            Spacer(Modifier.height(6.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.SemiBold)
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
fun AnalysisRowCard(row: AnalysisRow, startExpanded: Boolean = false) {
    var expanded by remember { mutableStateOf(startExpanded) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = row.details.isNotEmpty()) { expanded = !expanded }
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(row.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        if (row.isExperimental) {
                            Spacer(Modifier.width(8.dp))
                            StatusChip("Experimental", Warning)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(row.detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.width(12.dp))
                StatusChip(row.status.label, statusColor(row.status))
                if (row.details.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 10.dp)) {
                    row.details.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(k, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
                            Text(v, style = MaterialTheme.typography.bodySmall, color = TextPrimary,
                                modifier = Modifier.weight(1.3f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyState(title: String, body: String, icon: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(shape = CircleShape, color = SurfaceHigh, modifier = Modifier.size(64.dp)) {
            Box(contentAlignment = Alignment.Center) { icon() }
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun ExperimentalBanner(text: String) {
    Surface(shape = RoundedCornerShape(14.dp), color = Warning.copy(alpha = 0.10f)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Text("EXPERIMENTAL", style = MaterialTheme.typography.labelSmall, color = Warning, fontSize = 10.sp,
                modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}
