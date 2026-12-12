package com.alphanav.app

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.alphanav.locationcore.LocationEngine
import com.alphanav.locationcore.LocationFix
import com.alphanav.mapcore.GeoPoint
import com.alphanav.mapcore.MapImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun MapScreen() {
    val context = LocalContext.current
    val engine = remember { LocationEngine(context) }

    var loaded by remember { mutableStateOf<MapRepository.Loaded?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var fix by remember { mutableStateOf<LocationFix?>(null) }
    var gpsStatus by remember { mutableStateOf("GPS не запущен") }
    var gpsActive by remember { mutableStateOf(false) }

    val openTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            runCatching { MapRepository.load(context, uri) }
                .onSuccess { loaded = it; errorText = null }
                .onFailure { errorText = it.message ?: it.toString() }
        }
    }

    val askPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            gpsActive = true
            gpsStatus = "GPS запускается…"
        } else {
            gpsStatus = "Нет разрешения на геолокацию"
        }
    }

    LaunchedEffect(gpsActive) {
        if (!gpsActive) return@LaunchedEffect
        runCatching {
            engine.fixes().collect { f ->
                if (fix == null || f.timeMillis >= (fix?.timeMillis ?: 0L)) fix = f
                gpsStatus = if (f.isUsable) {
                    "GPS: ${"%.5f".format(f.lat)}, ${"%.5f".format(f.lon)}, ±${f.accuracyMeters.roundToInt()} м"
                } else {
                    "GPS: сигнал слабый (±${f.accuracyMeters.roundToInt()} м)"
                }
            }
        }.onFailure { gpsStatus = it.message ?: "Ошибка GPS" }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = { openTree.launch(null) }) { Text("Карта") }
            Button(onClick = {
                if (!engine.hasPermission()) {
                    askPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                } else {
                    gpsActive = true
                    gpsStatus = if (engine.isGpsEnabled()) "GPS запускается…" else "GPS в системе выключен"
                }
            }) { Text("GPS") }
        }

        Text(
            text = errorText ?: loaded?.let { "${it.mapName} + ${it.imageName}" } ?: "Карта не открыта",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        Text(
            text = gpsStatus,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
        )
        loaded?.let { l ->
            Text(
                text = l.map.describe(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
            )
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            val l = loaded
            if (l != null) {
                MapCanvas(l, fix, Modifier.fillMaxSize())
            } else {
                Text(
                    "Выберите папку с картой OziExplorer: файл .map и изображение рядом",
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
    }
}

private class RegionDraw(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val bitmap: Bitmap
)

@Composable
private fun MapCanvas(
    loaded: MapRepository.Loaded,
    fix: LocationFix?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val map = loaded.map
    val imgW = map.width.toFloat()
    val imgH = map.height.toFloat()
    val metersPerPixel = remember(loaded) { map.metersPerPixel() }

    val image = remember(loaded) {
        MapImage(context.contentResolver, loaded.imageUri, map.width, map.height)
    }
    DisposableEffect(image) { onDispose { image.close() } }

    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(0f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var region by remember { mutableStateOf<RegionDraw?>(null) }

    val fitScale = if (viewport.width > 0 && viewport.height > 0)
        min(viewport.width / imgW, viewport.height / imgH) else 1f

    fun clampOffset(candidate: Offset, s: Float): Offset {
        val scaledW = imgW * s
        val scaledH = imgH * s
        val x = if (scaledW <= viewport.width) (viewport.width - scaledW) / 2f
        else candidate.x.coerceIn(viewport.width - scaledW, 0f)
        val y = if (scaledH <= viewport.height) (viewport.height - scaledH) / 2f
        else candidate.y.coerceIn(viewport.height - scaledH, 0f)
        return Offset(x, y)
    }

    LaunchedEffect(viewport, loaded) {
        if (viewport.width > 0 && viewport.height > 0 && scale <= 0f) {
            scale = fitScale
            offset = clampOffset(Offset.Zero, fitScale)
        }
    }

    val visible: Rect = if (scale > 0f && viewport.width > 0) {
        val left = ((0f - offset.x) / scale).coerceIn(0f, imgW)
        val top = ((0f - offset.y) / scale).coerceIn(0f, imgH)
        val right = ((viewport.width - offset.x) / scale).coerceIn(0f, imgW)
        val bottom = ((viewport.height - offset.y) / scale).coerceIn(0f, imgH)
        Rect(left, top, right, bottom)
    } else Rect.Zero

    val sample = if (scale > 0f) (1f / scale).toInt().coerceIn(1, 16) else 1

    LaunchedEffect(visible, sample) {
        if (visible.width < 1f || visible.height < 1f) return@LaunchedEffect
        delay(60)
        val left = visible.left.toInt()
        val top = visible.top.toInt()
        val right = visible.right.toInt().coerceAtLeast(left + 1)
        val bottom = visible.bottom.toInt().coerceAtLeast(top + 1)
        val src = android.graphics.Rect(left, top, right, bottom)
        val decoded = withContext(Dispatchers.IO) { image.loadRegion(src, sample) }
        if (decoded != null) region = RegionDraw(left, top, right, bottom, decoded)
    }

    Box(modifier) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { viewport = it }
                .pointerInput(loaded) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        if (scale <= 0f) return@detectTransformGestures
                        val minScale = fitScale * 0.5f
                        val maxScale = 40f
                        val zoomed = (scale * zoom).coerceIn(minScale, maxScale)
                        var newOffset = clampOffset(offset + pan, zoomed)
                        val imagePoint = (centroid - newOffset) / scale
                        newOffset = centroid - imagePoint * zoomed
                        offset = clampOffset(newOffset, zoomed)
                        scale = zoomed
                    }
                }
        ) {
            region?.let { rd ->
                val dstX = (offset.x + rd.left * scale).roundToInt()
                val dstY = (offset.y + rd.top * scale).roundToInt()
                val dstW = ((rd.right - rd.left) * scale).roundToInt()
                val dstH = ((rd.bottom - rd.top) * scale).roundToInt()
                if (dstW > 0 && dstH > 0) {
                    drawIntoCanvas { canvas ->
                        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                        canvas.nativeCanvas.drawBitmap(
                            rd.bitmap,
                            android.graphics.Rect(rd.left, rd.top, rd.right, rd.bottom),
                            android.graphics.Rect(dstX, dstY, dstX + dstW, dstY + dstH),
                            paint
                        )
                    }
                }
            }

            fix?.let { f ->
                val p = map.wgs84ToPixel(GeoPoint(f.lat, f.lon))
                val cx = offset.x + p[0].toFloat() * scale
                val cy = offset.y + p[1].toFloat() * scale
                val accuracyPx = (f.accuracyMeters / metersPerPixel * scale).toFloat()
                if (accuracyPx > 6f && accuracyPx.isFinite()) {
                    drawCircle(color = Color(0x221565C0), radius = accuracyPx, center = Offset(cx, cy))
                }
                drawCircle(color = Color.White, radius = 9.dp.toPx(), center = Offset(cx, cy))
                drawCircle(color = Color(0xFF1565C0), radius = 7.dp.toPx(), center = Offset(cx, cy))
            }
        }

        Button(
            onClick = {
                val f = fix ?: return@Button
                if (scale <= 0f) return@Button
                val p = map.wgs84ToPixel(GeoPoint(f.lat, f.lon))
                offset = clampOffset(
                    Offset(
                        viewport.width / 2f - p[0].toFloat() * scale,
                        viewport.height / 2f - p[1].toFloat() * scale
                    ),
                    scale
                )
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
        ) { Text("Где я") }
    }
}
