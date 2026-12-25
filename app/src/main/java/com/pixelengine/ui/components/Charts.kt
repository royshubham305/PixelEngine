package com.pixelengine.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.pixelengine.ui.theme.Accent
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextSecondary
import com.pixelengine.ui.theme.Warning
import java.util.Base64
import kotlin.math.ln

private fun normalized(values: LongArray): FloatArray {
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toDouble()
    val logMax = ln(1.0 + max)
    return FloatArray(values.size) { i -> (ln(1.0 + values[i].toDouble()) / logMax).toFloat() }
}

@Composable
fun HistogramChart(
    histR: LongArray,
    histG: LongArray,
    histB: LongArray,
    histLuma: LongArray,
    modifier: Modifier = Modifier
) {
    val r = remember(histR) { normalized(histR) }
    val g = remember(histG) { normalized(histG) }
    val b = remember(histB) { normalized(histB) }
    val l = remember(histLuma) { normalized(histLuma) }
    val grid = TextSecondary.copy(alpha = 0.10f)
    val lumaFill = TextSecondary.copy(alpha = 0.28f)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceHigh)
    ) {
        val w = size.width
        val h = size.height
        // grid
        for (i in 1..3) {
            val y = h * i / 4f
            drawLine(grid, Offset(0f, y), Offset(w, y), 1f)
        }
        fun pathFor(data: FloatArray): Path {
            val p = Path()
            data.forEachIndexed { i, v ->
                val x = i / 255f * w
                val y = h - v * (h * 0.92f)
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            return p
        }
        val fill = pathFor(l).apply {
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(fill, lumaFill)
        drawPath(pathFor(r), Color(0xFFF87171).copy(alpha = 0.75f), style = Stroke(width = 1.6f))
        drawPath(pathFor(g), Color(0xFF86EFAC).copy(alpha = 0.75f), style = Stroke(width = 1.6f))
        drawPath(pathFor(b), Color(0xFF93C5FD).copy(alpha = 0.85f), style = Stroke(width = 1.6f))
    }
}

@Composable
fun RadialSpectrum(values: List<Double>, modifier: Modifier = Modifier) {
    val line = Accent
    val axis = TextSecondary.copy(alpha = 0.2f)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(100.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceHigh)
            .padding(8.dp)
    ) {
        if (values.size < 2) return@Canvas
        val w = size.width
        val h = size.height
        val path = Path()
        values.forEachIndexed { i, raw ->
            val v = raw.coerceIn(0.0, 1.0).toFloat()
            val x = i / (values.size - 1f) * w
            val y = h - v * h * 0.95f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 1.8f))
        drawLine(axis, Offset(0f, h), Offset(w, h), 1f)
    }
}

@Composable
fun FftPreview(base64: String, width: Int, height: Int, modifier: Modifier = Modifier) {
    val bitmap = remember(base64) {
        runCatching {
            val raw = Base64.getDecoder().decode(base64)
            if (raw.size < width * height) null
            else {
                val pixels = IntArray(width * height) { i ->
                    val v = raw[i].toInt() and 0xFF
                    (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
                Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            }
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmapCompat(),
            contentDescription = "Log-magnitude FFT preview",
            modifier = modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Fit
        )
    } else {
        Box(
            modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SurfaceHigh),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            Text("Spectrum preview unavailable", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

fun Bitmap.asImageBitmapCompat() = this.asImageBitmap()

@Composable
fun WaveletBars(l1: Double, l2: Double, l3: Double, modifier: Modifier = Modifier) {
    val values = listOf(l1, l2, l3)
    val colors = listOf(Accent, Accent, Warning)
    val track = SurfaceHigh
    Canvas(
        modifier
            .fillMaxWidth()
            .height(90.dp)
    ) {
        val bw = size.width / 4f
        values.forEachIndexed { i, v ->
            val hNorm = v.coerceIn(0.0, 1.0).toFloat()
            val left = bw * (0.25f + 1.25f * i)
            drawRoundRect(
                color = track,
                topLeft = Offset(left, 0f),
                size = androidx.compose.ui.geometry.Size(bw, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
            )
            drawRoundRect(
                color = colors[i],
                topLeft = Offset(left, size.height - hNorm * size.height),
                size = androidx.compose.ui.geometry.Size(bw, hNorm * size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
            )
        }
    }
}

@Composable
fun ChartCaption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = TextSecondary,
        modifier = Modifier.padding(top = 6.dp))
}
