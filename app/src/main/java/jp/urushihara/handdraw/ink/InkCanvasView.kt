package jp.urushihara.handdraw.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import jp.urushihara.handdraw.model.PAGE_H
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PenType
import jp.urushihara.handdraw.model.Stroke
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 手書きのキャンバス。
 * - 1本指（またはペン）で書く / 消す / 範囲を囲む
 * - 2本指でつまんで拡大縮小・移動（書きかけの線は取り消し）
 * - 画面サイズに合わせてページ全体が収まるように伸縮（どのタブレットでも同じ座標で保存）
 */
class InkCanvasView(context: Context) : View(context) {

    enum class Tool { PEN, ERASER, LASSO }

    interface Listener {
        fun onStrokesChanged(strokes: List<Stroke>)
        fun onHistoryChanged()
        fun onLassoFinished(selected: List<Stroke>)
    }

    var listener: Listener? = null

    var tool: Tool = Tool.PEN
    var pen: PenType = PenType.FINE
    var color: Int = 0xFF1A1A1A.toInt()
    var strokeWidth: Float = 2.4f
    /** false の時、指は書かずにスクロール（ペン専用モード） */
    var fingerDraws: Boolean = true

    private var page: Page? = null
    var strokes: List<Stroke> = emptyList()
        private set
    private val undoStack = ArrayDeque<List<Stroke>>()
    private val redoStack = ArrayDeque<List<Stroke>>()

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    // ---- 表示の変換（ページ座標 → 画面座標） ----
    private val viewMatrix = Matrix()
    private val inverse = Matrix()
    private var baseScale = 1f
    private val tmpPt = FloatArray(2)

    // ---- 描きかけ ----
    private enum class Mode { NONE, DRAW, ERASE, LASSO, PAN, ZOOM }
    private var mode = Mode.NONE
    private var activeId = -1
    private var curXs = FloatArray(256)
    private var curYs = FloatArray(256)
    private var curDt = IntArray(256)
    private var curN = 0
    private var curT0 = 0L
    private var curPen = PenType.FINE
    private var eraseSnapshot: List<Stroke>? = null
    private var lastEraseX = 0f
    private var lastEraseY = 0f
    private var eraserCursor: FloatArray? = null
    private val lassoPts = ArrayList<Float>()
    private var selection: List<Stroke> = emptyList()
    private var selectionBox: RectF? = null

    // ---- 2本指 ----
    private val startMatrix = Matrix()
    private var startDist = 1f
    private var startFx = 0f
    private var startFy = 0f
    private var panLastX = 0f
    private var panLastY = 0f

    // ---- 描画済みのキャッシュ ----
    private var cache: Bitmap? = null
    private var cacheValid = false
    private val boundsCache = WeakHashMap<Stroke, FloatArray>()

    private val outsideColor = 0xFFDADAD6.toInt()
    private val shadowPaint = Paint().apply { color = 0x22000000 }
    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFF1A73E8.toInt(); strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val selFill = Paint().apply { color = 0x221A73E8 }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFF555555.toInt(); strokeWidth = 1.5f
    }

    init {
        isFocusable = true
    }

    // ================= 公開 API =================

    fun setPage(p: Page) {
        page = p
        strokes = p.strokes
        undoStack.clear(); redoStack.clear()
        clearSelection()
        resetView()
        invalidateCache()
        listener?.onHistoryChanged()
    }

    /** 用紙・背景色を変えた時 */
    fun refreshPaper() = invalidateCache()

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(strokes)
        applyStrokes(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(strokes)
        applyStrokes(next)
    }

    fun clearSelection() {
        selection = emptyList(); selectionBox = null; lassoPts.clear(); invalidate()
    }

    fun resetView() {
        if (width == 0 || height == 0) return
        baseScale = min(width / PAGE_W, height / PAGE_H) * 0.97f
        viewMatrix.setScale(baseScale, baseScale)
        viewMatrix.postTranslate((width - PAGE_W * baseScale) / 2f, (height - PAGE_H * baseScale) / 2f)
        viewMatrix.invert(inverse)
        invalidateCache()
    }

    // ================= 内部 =================

    private fun applyStrokes(list: List<Stroke>) {
        strokes = list
        page?.strokes = list
        clearSelection()
        invalidateCache()
        listener?.onStrokesChanged(list)
        listener?.onHistoryChanged()
    }

    private fun pushHistory(before: List<Stroke>) {
        undoStack.addLast(before)
        if (undoStack.size > 300) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun invalidateCache() { cacheValid = false; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cache?.recycle(); cache = null
        resetView()
    }

    private fun currentScale(): Float {
        val v = FloatArray(9); viewMatrix.getValues(v); return v[Matrix.MSCALE_X]
    }

    private fun toPage(x: Float, y: Float): FloatArray {
        tmpPt[0] = x; tmpPt[1] = y
        inverse.mapPoints(tmpPt)
        return tmpPt
    }

    private fun rebuildCache() {
        if (width == 0 || height == 0) return
        var bmp = cache
        if (bmp == null || bmp.width != width || bmp.height != height) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            cache = bmp
        }
        val c = Canvas(bmp!!)
        drawWorld(c)
        cacheValid = true
    }

    private fun drawWorld(c: Canvas) {
        c.drawColor(outsideColor)
        c.save()
        c.concat(viewMatrix)
        c.drawRect(4f, 6f, PAGE_W + 4f, PAGE_H + 6f, shadowPaint)
        c.clipRect(0f, 0f, PAGE_W, PAGE_H)
        val p = page
        if (p != null) InkRenderer.drawPaper(c, p.paper, p.bgColor)
        InkRenderer.drawStrokes(c, strokes)
        c.restore()
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.ZOOM || mode == Mode.PAN) {
            drawWorld(canvas)
        } else {
            if (!cacheValid) rebuildCache()
            cache?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        }
        canvas.save()
        canvas.concat(viewMatrix)
        canvas.clipRect(0f, 0f, PAGE_W, PAGE_H)
        if (mode == Mode.DRAW && curN > 0) {
            val s = Stroke(curPen, color, strokeWidth, curT0, curXs.copyOf(curN), curYs.copyOf(curN), curDt.copyOf(curN))
            InkRenderer.drawStroke(canvas, s)
        }
        val sb = selectionBox
        if (sb != null) {
            canvas.drawRect(sb, selFill)
            lassoPaint.strokeWidth = 2f / currentScale()
            canvas.drawRect(sb, lassoPaint)
        }
        if (mode == Mode.LASSO && lassoPts.size >= 4) {
            val path = Path()
            path.moveTo(lassoPts[0], lassoPts[1])
            var i = 2
            while (i < lassoPts.size) { path.lineTo(lassoPts[i], lassoPts[i + 1]); i += 2 }
            lassoPaint.strokeWidth = 2f / currentScale()
            canvas.drawPath(path, lassoPaint)
        }
        eraserCursor?.let {
            cursorPaint.strokeWidth = 1.5f / currentScale()
            canvas.drawCircle(it[0], it[1], it[2], cursorPaint)
        }
        canvas.restore()
    }

    // ================= タッチ =================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activeId = e.getPointerId(0)
                val tt = e.getToolType(0)
                val m = when {
                    tt == MotionEvent.TOOL_TYPE_ERASER -> Mode.ERASE
                    tt == MotionEvent.TOOL_TYPE_FINGER && !fingerDraws -> Mode.PAN
                    tool == Tool.ERASER -> Mode.ERASE
                    tool == Tool.LASSO -> Mode.LASSO
                    else -> Mode.DRAW
                }
                begin(m, e, 0)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val tt = e.getToolType(idx)
                if (mode == Mode.PAN && tt == MotionEvent.TOOL_TYPE_STYLUS) {
                    // 手のひらを置いたままペンで書き始めた
                    activeId = e.getPointerId(idx)
                    begin(if (tool == Tool.ERASER) Mode.ERASE else if (tool == Tool.LASSO) Mode.LASSO else Mode.DRAW, e, idx)
                } else if (mode != Mode.ZOOM && e.pointerCount >= 2 &&
                    (mode == Mode.PAN || e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER)) {
                    cancelCurrent()
                    startZoom(e)
                }
            }
            MotionEvent.ACTION_MOVE -> move(e)
            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.ZOOM) {
                    mode = Mode.NONE
                    invalidateCache()
                } else if (e.getPointerId(e.actionIndex) == activeId && mode != Mode.PAN) {
                    finish()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (mode == Mode.ZOOM || mode == Mode.PAN) { mode = Mode.NONE; invalidateCache() }
                else finish()
            }
            MotionEvent.ACTION_CANCEL -> { cancelCurrent(); mode = Mode.NONE; invalidateCache() }
        }
        return true
    }

    private fun begin(m: Mode, e: MotionEvent, idx: Int) {
        mode = m
        val p = toPage(e.getX(idx), e.getY(idx))
        when (m) {
            Mode.DRAW -> {
                curN = 0; curT0 = e.eventTime; curPen = pen
                addPoint(p[0], p[1], e.eventTime, force = true)
            }
            Mode.ERASE -> {
                eraseSnapshot = strokes
                lastEraseX = p[0]; lastEraseY = p[1]
                eraseAt(p[0], p[1])
            }
            Mode.LASSO -> {
                selection = emptyList(); selectionBox = null
                lassoPts.clear(); lassoPts.add(p[0]); lassoPts.add(p[1])
            }
            Mode.PAN -> { panLastX = e.getX(idx); panLastY = e.getY(idx) }
            else -> Unit
        }
        invalidate()
    }

    private fun move(e: MotionEvent) {
        when (mode) {
            Mode.ZOOM -> { zoomMove(e); return }
            Mode.PAN -> {
                val x = e.getX(0); val y = e.getY(0)
                viewMatrix.postTranslate(x - panLastX, y - panLastY)
                clampMatrix()
                panLastX = x; panLastY = y
                invalidate(); return
            }
            Mode.NONE -> return
            else -> Unit
        }
        val idx = e.findPointerIndex(activeId)
        if (idx < 0) return
        for (h in 0 until e.historySize) handleMovePoint(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), e.getHistoricalEventTime(h))
        handleMovePoint(e.getX(idx), e.getY(idx), e.eventTime)
        invalidate()
    }

    private fun handleMovePoint(sx: Float, sy: Float, time: Long) {
        val p = toPage(sx, sy)
        val x = p[0]; val y = p[1]
        when (mode) {
            Mode.DRAW -> addPoint(x, y, time, force = false)
            Mode.ERASE -> {
                // 速く動かしても取りこぼさないように、間を埋めて消す
                val r = eraserRadius()
                val d = hypot(x - lastEraseX, y - lastEraseY)
                val steps = max(1, (d / (r * 0.5f)).toInt())
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    eraseAt(lastEraseX + (x - lastEraseX) * t, lastEraseY + (y - lastEraseY) * t)
                }
                lastEraseX = x; lastEraseY = y
            }
            Mode.LASSO -> { lassoPts.add(x); lassoPts.add(y) }
            else -> Unit
        }
    }

    private fun addPoint(x: Float, y: Float, time: Long, force: Boolean) {
        if (!force && curN > 0) {
            val d = hypot(x - curXs[curN - 1], y - curYs[curN - 1])
            if (d < 0.7f) return
        }
        if (curN == curXs.size) {
            curXs = curXs.copyOf(curN * 2); curYs = curYs.copyOf(curN * 2); curDt = curDt.copyOf(curN * 2)
        }
        curXs[curN] = x; curYs[curN] = y; curDt[curN] = (time - curT0).toInt(); curN++
    }

    private fun finish() {
        when (mode) {
            Mode.DRAW -> {
                if (curN > 0) {
                    val s = Stroke(curPen, color, strokeWidth, curT0 + System.currentTimeMillis() - android.os.SystemClock.uptimeMillis(),
                        curXs.copyOf(curN), curYs.copyOf(curN), curDt.copyOf(curN))
                    val before = strokes
                    strokes = before + s
                    page?.strokes = strokes
                    pushHistory(before)
                    val bmp = cache
                    if (cacheValid && bmp != null && s.pen != PenType.HIGHLIGHTER) {
                        val c = Canvas(bmp)
                        c.concat(viewMatrix)
                        c.clipRect(0f, 0f, PAGE_W, PAGE_H)
                        InkRenderer.drawStroke(c, s)
                    } else cacheValid = false
                    listener?.onStrokesChanged(strokes)
                    listener?.onHistoryChanged()
                }
                curN = 0
            }
            Mode.ERASE -> {
                eraserCursor = null
                val snap = eraseSnapshot
                if (snap != null && snap !== strokes) {
                    pushHistory(snap)
                    page?.strokes = strokes
                    listener?.onStrokesChanged(strokes)
                    listener?.onHistoryChanged()
                }
                eraseSnapshot = null
                invalidateCache()
            }
            Mode.LASSO -> finishLasso()
            else -> Unit
        }
        mode = Mode.NONE
        invalidate()
    }

    private fun cancelCurrent() {
        when (mode) {
            Mode.DRAW -> curN = 0
            Mode.ERASE -> {
                eraseSnapshot?.let { strokes = it }
                eraseSnapshot = null; eraserCursor = null
            }
            Mode.LASSO -> lassoPts.clear()
            else -> Unit
        }
        mode = Mode.NONE
    }

    // ---------- 2本指で拡大・移動 ----------

    private fun startZoom(e: MotionEvent) {
        mode = Mode.ZOOM
        startMatrix.set(viewMatrix)
        startDist = max(1f, hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)))
        startFx = (e.getX(0) + e.getX(1)) / 2f
        startFy = (e.getY(0) + e.getY(1)) / 2f
        invalidate()
    }

    private fun zoomMove(e: MotionEvent) {
        if (e.pointerCount < 2) return
        val d = max(1f, hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)))
        val fx = (e.getX(0) + e.getX(1)) / 2f
        val fy = (e.getY(0) + e.getY(1)) / 2f
        val v = FloatArray(9); startMatrix.getValues(v)
        val startScale = v[Matrix.MSCALE_X]
        val target = (startScale * d / startDist).coerceIn(baseScale, baseScale * 5f)
        val f = target / startScale
        viewMatrix.set(startMatrix)
        viewMatrix.postScale(f, f, startFx, startFy)
        viewMatrix.postTranslate(fx - startFx, fy - startFy)
        clampMatrix()
        invalidate()
    }

    /** ページが画面の外へ逃げないようにする */
    private fun clampMatrix() {
        val r = RectF(0f, 0f, PAGE_W, PAGE_H)
        viewMatrix.mapRect(r)
        var dx = 0f; var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else { if (r.left > 0) dx = -r.left; if (r.right < width) dx = width - r.right }
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else { if (r.top > 0) dy = -r.top; if (r.bottom < height) dy = height - r.bottom }
        viewMatrix.postTranslate(dx, dy)
        viewMatrix.invert(inverse)
    }

    // ---------- 消しゴム ----------

    private fun eraserRadius(): Float = 16f * resources.displayMetrics.density / currentScale()

    private fun boundsOf(s: Stroke): FloatArray = boundsCache.getOrPut(s) { s.bounds() }

    private fun eraseAt(x: Float, y: Float) {
        val r = eraserRadius()
        eraserCursor = floatArrayOf(x, y, r)
        var changed = false
        val out = ArrayList<Stroke>(strokes.size + 4)
        for (s in strokes) {
            val b = boundsOf(s)
            val rr = r + s.width / 2f
            if (x < b[0] - rr || x > b[2] + rr || y < b[1] - rr || y > b[3] + rr) { out.add(s); continue }
            val pieces = splitByEraser(s, x, y, rr)
            if (pieces == null) out.add(s) else { changed = true; out.addAll(pieces) }
        }
        if (changed) {
            strokes = out
            cacheValid = false
        }
    }

    /** 消しゴムが触れた所でストロークを切る。触れていなければ null */
    private fun splitByEraser(s: Stroke, x: Float, y: Float, r: Float): List<Stroke>? {
        val n = s.size
        val r2 = r * r
        val hit = BooleanArray(n) { i -> dist2(s.xs[i], s.ys[i], x, y) <= r2 }
        val brk = BooleanArray(n) // i-1 と i の間で切れる
        var any = hit.any { it }
        for (i in 1 until n) {
            if (!hit[i] && !hit[i - 1] && segDist2(x, y, s.xs[i - 1], s.ys[i - 1], s.xs[i], s.ys[i]) <= r2) {
                brk[i] = true; any = true
            }
        }
        if (!any) return null
        if (n == 1) return emptyList()
        val pieces = ArrayList<Stroke>()
        var start = -1
        for (i in 0 until n) {
            if (hit[i]) {
                if (start >= 0 && i - start >= 2) pieces.add(s.slice(start, i))
                start = -1; continue
            }
            if (start < 0) start = i
            else if (brk[i]) {
                if (i - start >= 2) pieces.add(s.slice(start, i))
                start = i
            }
        }
        if (start >= 0 && n - start >= 2) pieces.add(s.slice(start, n))
        return pieces
    }

    private fun dist2(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx; val dy = ay - by; return dx * dx + dy * dy
    }

    private fun segDist2(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax; val vy = by - ay
        val len2 = vx * vx + vy * vy
        if (len2 == 0f) return dist2(px, py, ax, ay)
        val t = (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0f, 1f)
        return dist2(px, py, ax + vx * t, ay + vy * t)
    }

    // ---------- 範囲選択（投げ縄） ----------

    private fun finishLasso() {
        val n = lassoPts.size / 2
        if (n < 3) { lassoPts.clear(); return }
        val px = FloatArray(n) { lassoPts[it * 2] }
        val py = FloatArray(n) { lassoPts[it * 2 + 1] }
        val sel = strokes.filter { s ->
            var inside = 0
            for (i in 0 until s.size) if (pointInPolygon(s.xs[i], s.ys[i], px, py)) inside++
            s.size > 0 && inside * 2 >= s.size
        }
        lassoPts.clear()
        selection = sel
        selectionBox = if (sel.isEmpty()) null else {
            var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var rr = -Float.MAX_VALUE; var bb = -Float.MAX_VALUE
            for (s in sel) {
                val b = boundsOf(s)
                l = min(l, b[0]); t = min(t, b[1]); rr = max(rr, b[2]); bb = max(bb, b[3])
            }
            RectF(l - 8f, t - 8f, rr + 8f, bb + 8f)
        }
        listener?.onLassoFinished(sel)
    }

    private fun pointInPolygon(x: Float, y: Float, px: FloatArray, py: FloatArray): Boolean {
        var inside = false
        var j = px.size - 1
        for (i in px.indices) {
            if ((py[i] > y) != (py[j] > y) && x < (px[j] - px[i]) * (y - py[i]) / (py[j] - py[i]) + px[i]) inside = !inside
            j = i
        }
        return inside
    }
}
