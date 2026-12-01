package pt.felipe.logbook.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayOutputStream

/** Decodes a "data:image/png;base64,…" signature for display. */
fun decodeDataUrl(s: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val b = Base64.decode(s.substringAfter("base64,"), Base64.DEFAULT)
    BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
}.getOrNull()

private val PEN_COLORS = listOf(Color.Black, Color(0xFF0B3D91), Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFFC62828))

/**
 * Full-screen signing sheet (finger or S Pen), as upstream's SignModal: pick
 * a colour, clear, save. Saves a transparent PNG data URL like signature_pad.
 */
@Composable
fun SignatureDialog(title: String, existing: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<Pair<Color, List<Offset>>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var color by remember { mutableStateOf(Color.Black) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var keepExisting by remember { mutableStateOf(existing.isNotBlank()) }
    val old = remember(existing) { decodeDataUrl(existing) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.7f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    PEN_COLORS.forEach { c ->
                        Box(Modifier.padding(3.dp).size(if (c == color) 26.dp else 20.dp).background(c, CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { color = c })
                    }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)
                        .background(Color.White, MaterialTheme.shapes.medium)
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                        .onSizeChanged { size = it }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { keepExisting = false; current = listOf(it) },
                                onDrag = { ch, _ -> current = current + ch.position },
                                onDragEnd = { strokes += color to current; current = emptyList() },
                            )
                        },
                ) {
                    if (keepExisting && old != null) Image(old, null, Modifier.fillMaxSize().padding(8.dp))
                    Canvas(Modifier.fillMaxSize()) {
                        (strokes + (color to current)).forEach { (c, pts) ->
                            if (pts.size > 1) drawPath(pts.toPath(), c, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    if (!keepExisting && strokes.isEmpty() && current.isEmpty()) {
                        Text("Sign here", Modifier.align(Alignment.Center), color = Color.Gray)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ strokes.clear(); keepExisting = false }) { Text("Clear") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onDismiss) { Text("Cancel") }
                    Button({
                        val result = when {
                            keepExisting -> existing
                            strokes.isEmpty() -> ""
                            else -> toPngDataUrl(strokes, size)
                        }
                        onSave(result)
                    }) { Text("Save") }
                }
            }
        }
    }
}

private fun List<Offset>.toPath() = Path().apply {
    moveTo(first().x, first().y)
    drop(1).forEach { lineTo(it.x, it.y) }
}

private fun toPngDataUrl(strokes: List<Pair<Color, List<Offset>>>, size: IntSize): String {
    val bmp = Bitmap.createBitmap(size.width.coerceAtLeast(1), size.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    strokes.forEach { (c, pts) ->
        val paint = Paint().apply {
            this.color = c.toArgb(); strokeWidth = 5f; style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; isAntiAlias = true
        }
        val path = android.graphics.Path()
        path.moveTo(pts.first().x, pts.first().y)
        pts.drop(1).forEach { path.lineTo(it.x, it.y) }
        canvas.drawPath(path, paint)
    }
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}
