package jp.urushihara.handdraw.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** カラーホイール（色あい・あざやかさ）と明るさのつまみで、好きな色を選ぶ */
@Composable
fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    // 黒っぽい色から開くと輪が真っ黒で選べないので、その時は明るさ最大から始める
    var value by remember { mutableFloatStateOf(if (hsv[2] < 0.35f) 1f else hsv[2]) }
    val picked = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))

    fun setFrom(pos: Offset, w: Float, h: Float) {
        val r = min(w, h) / 2f
        val dx = pos.x - w / 2f; val dy = pos.y - h / 2f
        hue = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 360.0) % 360.0).toFloat()
        sat = (hypot(dx, dy) / r).coerceIn(0f, 1f)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("色を選ぶ") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Canvas(
                    Modifier.size(240.dp)
                        .pointerInput(Unit) { detectTapGestures { setFrom(it, size.width.toFloat(), size.height.toFloat()) } }
                        .pointerInput(Unit) { detectDragGestures { ch, _ -> setFrom(ch.position, size.width.toFloat(), size.height.toFloat()) } }
                ) {
                    val r = min(size.width, size.height) / 2f
                    val hues = (0..12).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 30f, 1f, 1f))) }
                    drawCircle(Brush.sweepGradient(hues, center), r)
                    drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), center, r), r)
                    // 明るさを重ねる（暗くするほど黒に近づく）
                    drawCircle(Color.Black.copy(alpha = 1f - value), r)
                    val a = Math.toRadians(hue.toDouble())
                    val p = Offset(center.x + (cos(a) * sat * r).toFloat(), center.y + (sin(a) * sat * r).toFloat())
                    drawCircle(Color.White, 12f, p, style = Stroke(5f))
                    drawCircle(Color.Black, 15f, p, style = Stroke(2f))
                }
                Text("明るさ", fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp).fillMaxWidth())
                Slider(value = value, onValueChange = { value = it }, valueRange = 0.05f..1f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("選んだ色", fontSize = 14.sp)
                    Box(Modifier.size(width = 80.dp, height = 36.dp).background(Color(picked), RoundedCornerShape(8.dp))
                        .border(1.dp, Color(0xFF999999), RoundedCornerShape(8.dp)))
                    Box(Modifier.size(28.dp).background(Color(initial), CircleShape).border(1.dp, Color(0xFF999999), CircleShape))
                    Text("前の色", fontSize = 12.sp, color = Color(0xFF777777))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(picked) }) { Text("この色にする") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}
