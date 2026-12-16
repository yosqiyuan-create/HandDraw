package jp.urushihara.handdraw.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/**
 * 設定画面の「試し書き欄」。触れた所の大きさ（mm）を出し、
 * しきい値より大きい（＝手のひらとして描かない）タッチは赤で示す。
 */
class TouchMeterView(context: Context) : View(context) {
    var maxMm: Float = 15f
    var sizeCheck: Boolean = true
    /** 最後に測った大きさを知らせる（mm、端末が報告しない時は 0） */
    var onMeasured: ((Float) -> Unit)? = null

    private class T(val x: Float, val y: Float, val mm: Float, val rPx: Float)
    private val touches = HashMap<Int, T>()
    private val bg = Paint().apply { color = 0xFFF5F5F2.toInt() }
    private val okPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5532A852 }
    private val ngPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66D32F2F }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF222222.toInt(); textSize = 14f * context.resources.displayMetrics.scaledDensity
    }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF888888.toInt(); textSize = 13f * context.resources.displayMetrics.scaledDensity
    }

    private fun mm(px: Float): Float {
        if (px <= 0f) return 0f
        val dm = resources.displayMetrics
        val dpi = (dm.xdpi + dm.ydpi) / 2f
        return if (dpi > 0f) px / dpi * 25.4f else 0f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touches.clear()
            MotionEvent.ACTION_POINTER_UP -> touches.remove(e.getPointerId(e.actionIndex))
            else -> for (i in 0 until e.pointerCount) {
                val m = mm(e.getTouchMajor(i))
                touches[e.getPointerId(i)] = T(e.getX(i), e.getY(i), m, e.getTouchMajor(i) / 2f)
                onMeasured?.invoke(m)
            }
        }
        invalidate()
        return true
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        if (touches.isEmpty()) {
            c.drawText("ここにペンや手のひらを置くと、触れた大きさ（mm）が出ます。赤は「描かない」になる大きさです。",
                16f, height / 2f, hint)
        }
        val d = resources.displayMetrics.density
        for (t in touches.values) {
            val big = sizeCheck && t.mm > maxMm
            c.drawCircle(t.x, t.y, maxOf(t.rPx, 10f * d), if (big) ngPaint else okPaint)
            val label = if (t.mm <= 0f) "大きさ不明" else String.format("%.1f mm%s", t.mm, if (big) "（描かない）" else "")
            c.drawText(label, t.x + 18f * d, t.y - 18f * d, text)
        }
    }
}
