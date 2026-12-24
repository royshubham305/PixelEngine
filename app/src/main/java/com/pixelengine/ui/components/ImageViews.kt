package com.pixelengine.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelengine.ui.theme.SurfaceHigh
import com.pixelengine.ui.theme.TextPrimary
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ZoomableImage(bitmap: Bitmap, modifier: Modifier = Modifier) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val imageBitmap = bitmap.asImageBitmap()
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceHigh)
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale <= 1.01f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    scale = 1f
                    offset = Offset.Zero
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = imageBitmap,
            contentDescription = "Image preview",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
        if (scale <= 1.01f) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.45f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Text(
                    "Pinch to zoom · double-tap to reset",
                    color = TextPrimary.copy(alpha = 0.8f), fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
fun CompareSlider(
    before: Bitmap,
    after: Bitmap,
    modifier: Modifier = Modifier
) {
    var fraction by remember { mutableFloatStateOf(0.5f) }
    val beforeBitmap = remember(before) { before.asImageBitmap() }
    val afterBitmap = remember(after) { after.asImageBitmap() }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(320.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    fraction = (change.position.x / size.width).coerceIn(0.02f, 0.98f)
                }
            }
    ) {
        Image(
            bitmap = afterBitmap,
            contentDescription = "Output image",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val imgW = beforeBitmap.width.toFloat()
            val imgH = beforeBitmap.height.toFloat()
            if (imgW <= 0f || imgH <= 0f) return@Canvas
            val scale = min(size.width / imgW, size.height / imgH)
            val dw = (imgW * scale).roundToInt()
            val dh = (imgH * scale).roundToInt()
            val dx = ((size.width - dw) / 2f).roundToInt()
            val dy = ((size.height - dh) / 2f).roundToInt()
            clipRect(right = size.width * fraction) {
                drawImage(
                    image = beforeBitmap,
                    dstOffset = IntOffset(dx, dy),
                    dstSize = IntSize(dw, dh)
                )
            }
        }
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val x = size.width * fraction
            drawLine(Color.White.copy(alpha = 0.9f), Offset(x, 0f), Offset(x, size.height), 2f)
        }
        Surface(
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.92f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((maxWidth.toPx() * fraction).roundToInt() - 13.dp.roundToPx(), 0) }
                .size(26.dp)
        ) {}
        Surface(
            shape = RoundedCornerShape(6.dp), color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
        ) {
            Text("BEFORE", color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(6.dp))
        }
        Surface(
            shape = RoundedCornerShape(6.dp), color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
        ) {
            Text("AFTER", color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(6.dp))
        }
    }
}
