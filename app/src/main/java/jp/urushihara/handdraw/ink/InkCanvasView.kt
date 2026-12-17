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
import jp.urushihara.handdraw.model.BezierNode
import jp.urushihara.handdraw.model.BezierPath
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PageImage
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

    enum class Tool { PEN, ERASER, LASSO, IMAGE, BEZIER }

    interface Listener {
        fun onStrokesChanged(strokes: List<Stroke>)
        fun onHistoryChanged()
        fun onLassoFinished(selected: List<Stroke>)
        /** 「図形」で線を綺麗に直した */
        fun onShapeFixed(kind: ShapeFixer.Kind) {}
        /** 写真を動かした・大きさを変えた */
        fun onImagesChanged() {}
        /** 写真を選んだ（null は選択なし） */
        fun onImageSelected(id: String?) {}
        /** ベジェ曲線を選んだ・確定した時（設定の「終わる」「塗る」の表示を変えるため） */
        fun onBezierSelected() {}
    }

    /** true の時、描いた線が丸・四角・直線・矢印なら綺麗に直す */
    var shapeMode: Boolean = false

    /** 「範囲」で囲んだ線 */
    val selectedStrokes: List<Stroke> get() = selection

    /** 写真を動かすモードで選んでいる写真 */
    var selectedImageId: String? = null
        set(v) { field = v; invalidate() }

    var listener: Listener? = null

    var tool: Tool = Tool.PEN
        set(v) {
            if (field == v) return
            if (field == Tool.BEZIER) finishBezier()
            field = v; invalidate()
        }
    var pen: PenType = PenType.FINE
    var color: Int = 0xFF1A1A1A.toInt()
    var strokeWidth: Float = 2.4f
    /** false の時、指は書かずにスクロール（ペン専用モード） */
    var fingerDraws: Boolean = true

    private var page: Page? = null
    var strokes: List<Stroke> = emptyList()
        private set
    /** ベジェ曲線（ページの物と同じ） */
    var beziers: List<BezierPath> = emptyList()
        private set

    /** 戻す・進むの1段（手書きの線とベジェ曲線をまとめて持つ） */
    private class Snap(val strokes: List<Stroke>, val beziers: List<BezierPath>)
    private val undoStack = ArrayDeque<Snap>()
    private val redoStack = ArrayDeque<Snap>()

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    // ---- 表示の変換（ページ座標 → 画面座標） ----
    private val viewMatrix = Matrix()
    private val inverse = Matrix()
    private var baseScale = 1f
    private val tmpPt = FloatArray(2)

    // ---- 描きかけ ----
    private enum class Mode { NONE, DRAW, ERASE, LASSO, PAN, ZOOM, BEZIER }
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

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val guardFill = Paint().apply { color = 0x14000000 }
    private val guardEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0x55000000; strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }
    private val guardText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99000000.toInt(); textSize = 13f * context.resources.displayMetrics.scaledDensity
    }

    init {
        isFocusable = true
    }

    // ================= 公開 API =================

    fun setPage(p: Page) {
        page = p
        strokes = p.strokes
        beziers = p.beziers
        activeBezId = null; selectedBezId = null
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
        redoStack.addLast(Snap(strokes, beziers))
        applySnap(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(Snap(strokes, beziers))
        applySnap(next)
    }

    private fun applySnap(s: Snap) {
        val bezChanged = s.beziers !== beziers
        beziers = s.beziers
        page?.beziers = s.beziers
        if (activeBezId != null && beziers.none { it.id == activeBezId }) activeBezId = null
        if (selectedBezId != null && beziers.none { it.id == selectedBezId }) selectedBezId = null
        applyStrokes(s.strokes)
        if (bezChanged) listener?.onBezierSelected()
    }

    fun clearSelection() {
        selection = emptyList(); selectionBox = null; lassoPts.clear(); invalidate()
    }

    fun resetView() {
        if (width == 0 || height == 0) return
        // 紙を画面いっぱいに（余白は最小）。縦長の画面で上下に余りが出る時は、余りを上にまとめる
        // （上の余りに隅のボタンが乗るので、紙に重なりにくい）
        baseScale = min(width / PAGE_W, height / PAGE_H) * 0.995f
        viewMatrix.setScale(baseScale, baseScale)
        val spareY = height - PAGE_H * baseScale
        viewMatrix.postTranslate((width - PAGE_W * baseScale) / 2f, (spareY - 3f).coerceAtLeast(0f))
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

    private fun pushHistory(before: List<Stroke>) = pushSnap(Snap(before, beziers))

    private fun pushSnap(before: Snap) {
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
        if (p != null) {
            InkRenderer.drawPaper(c, p.paper, p.bgColor)
            if (p.trace != null && (p.traceVisible || traceMode)) InkRenderer.drawTrace(c, p)
            InkRenderer.drawImages(c, p.images)
        }
        InkRenderer.drawBeziers(c, beziers)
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
        // ベジェ：点と取っ手
        if (tool == Tool.BEZIER) { drawBezierHandles(canvas); drawLoupe(canvas) }
        // 写真を動かすモード：選んだ写真の枠と、大きさを変える丸
        if (tool == Tool.IMAGE) {
            selectedImage()?.let { im ->
                canvas.save(); canvas.concat(viewMatrix)
                lassoPaint.strokeWidth = 3f / currentScale()
                canvas.drawRect(im.x, im.y, im.x + im.w, im.y + im.h, lassoPaint)
                handlePaint.color = 0xFF1A73E8.toInt()
                canvas.drawCircle(im.x + im.w, im.y + im.h, handleRadius(), handlePaint)
                canvas.restore()
            }
        }
        // 手を置く範囲（ここで始まったタッチは描かない）を薄く表示
        palm.guardRect(width.toFloat(), height.toFloat())?.let { g ->
            canvas.drawRect(g[0], g[1], g[2], g[3], guardFill)
            canvas.drawRect(g[0], g[1], g[2], g[3], guardEdge)
            canvas.drawText("手を置く範囲", g[0] + 12f * resources.displayMetrics.density, g[3] - 12f * resources.displayMetrics.density, guardText)
        }
    }

    // ================= タッチ =================

    /** 手のひら対策の設定 */
    val palm = PalmFilter()
    /** 最後に触れたタッチの大きさ（mm）。設定画面の目安表示用 */
    var lastTouchMm: Float = 0f
        private set

    // 無視すると決めたタッチ（手のひらなど）
    private val ignored = HashSet<Int>()
    private var drawStartTime = 0L
    private var drawStartX = 0f
    private var drawStartY = 0f

    private fun isRealStylus(tt: Int) = tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER

    /** タッチの大きさ（mm）。端末が報告しない時は 0 */
    private fun touchMm(e: MotionEvent, idx: Int): Float {
        val px = e.getTouchMajor(idx)
        if (px <= 0f) return 0f
        return px / screenDpi() * 25.4f
    }

    private fun mmToPx(mm: Float): Float = mm / 25.4f * screenDpi()

    /** 画面の dpi。安いタブレットは xdpi が実際とずれて報告されることがあるので、大きくずれる時は densityDpi を使う */
    private fun screenDpi(): Float = robustDpi(resources.displayMetrics)

    private val drawingModes get() = mode == Mode.DRAW || mode == Mode.ERASE || mode == Mode.LASSO

    /**
     * 新しく置かれたタッチを受け付けるか決め、受け付けるなら書き始める。
     * すでに書いている時は呼ばない（2つ目以降は無視するため）。
     */
    private fun tryStart(e: MotionEvent, idx: Int) {
        val id = e.getPointerId(idx)
        val tt = e.getToolType(idx)
        val mm = touchMm(e, idx)
        lastTouchMm = mm
        val verdict = palm.judgeDown(isRealStylus(tt), mm, e.getX(idx), e.getY(idx), width.toFloat(), height.toFloat())
        if (verdict != PalmFilter.Verdict.OK) { ignored.add(id); return }
        activeId = id
        val m = when {
            tt == MotionEvent.TOOL_TYPE_ERASER -> Mode.ERASE
            tt == MotionEvent.TOOL_TYPE_FINGER && !fingerDraws -> Mode.PAN
            tool == Tool.ERASER -> Mode.ERASE
            tool == Tool.LASSO -> Mode.LASSO
            tool == Tool.BEZIER -> Mode.BEZIER
            else -> Mode.DRAW
        }
        drawStartTime = e.eventTime
        drawStartX = e.getX(idx); drawStartY = e.getY(idx)
        begin(m, e, idx)
    }

    /** 書き始めとほぼ同時に置かれた2本目の指か（2本指の拡大・移動のため） */
    private fun isQuickSecondFinger(e: MotionEvent, idx: Int): Boolean {
        val a = e.findPointerIndex(activeId)
        if (a < 0 || e.pointerCount != 2) return false
        if (isRealStylus(e.getToolType(a)) || isRealStylus(e.getToolType(idx))) return false
        if (palm.tooBig(touchMm(e, idx))) return false
        if (e.eventTime - drawStartTime > 150) return false
        return hypot(e.getX(a) - drawStartX, e.getY(a) - drawStartY) < mmToPx(2f)
    }

    private var lastDrawEnd = 0L

    /**
     * 線を書いている途中（と書き終えた直後 0.3 秒）は true。
     * この間に画面のボタンに触れても、押した事にしない。手を置いているだけの時は false。
     */
    val isWriting: Boolean
        get() = mode == Mode.DRAW || mode == Mode.ERASE || mode == Mode.LASSO || mode == Mode.BEZIER ||
            android.os.SystemClock.uptimeMillis() - lastDrawEnd < 300

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (mode == Mode.DRAW || mode == Mode.ERASE || mode == Mode.LASSO || mode == Mode.BEZIER) lastDrawEnd = android.os.SystemClock.uptimeMillis()
        if (tool == Tool.IMAGE) { imageTouch(e); return true }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                ignored.clear()
                mode = Mode.NONE
                activeId = -1
                tryStart(e, 0)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                val tt = e.getToolType(idx)
                when {
                    // まだ誰も書いていない（先に置いた手のひらは無視済み）→ このタッチで書き始められる
                    mode == Mode.NONE -> tryStart(e, idx)
                    // 指はページ移動だけの設定：手のひらを置いたままペンで書き始めた
                    mode == Mode.PAN && isRealStylus(tt) -> {
                        activeId = id
                        begin(if (tool == Tool.ERASER) Mode.ERASE else if (tool == Tool.LASSO) Mode.LASSO else Mode.DRAW, e, idx)
                    }
                    // 指はページ移動だけの設定：2本指で拡大・移動
                    mode == Mode.PAN && !palm.tooBig(touchMm(e, idx)) -> startZoom(e, idx)
                    // 書き始めとほぼ同時（0.15秒以内、ほとんど動いていない）に2本目の指が来た時だけ、
                    // 2本指の拡大・移動とみなす。それ以外の、書いている途中の2つ目以降のタッチは無視する。
                    drawingModes && isQuickSecondFinger(e, idx) -> {
                        cancelCurrent()
                        startZoom(e, idx)
                    }
                    else -> ignored.add(id)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                // 書き始めた線は、接触の大きさが途中で変わっても取り消さない（指は押すと接触が広がるため）。
                // 手のひらの判定は、タッチを置いた瞬間だけで行う。
                move(e)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                if (mode == Mode.ZOOM) {
                    mode = Mode.NONE
                    activeId = -1
                    invalidateCache()
                } else if (id == activeId && mode == Mode.PAN) {
                    mode = Mode.NONE; activeId = -1; invalidateCache()
                } else if (id == activeId) {
                    finish()
                    activeId = -1
                }
                ignored.remove(id)
            }
            MotionEvent.ACTION_UP -> {
                val id = e.getPointerId(e.actionIndex)
                if (mode == Mode.ZOOM || mode == Mode.PAN) { mode = Mode.NONE; invalidateCache() }
                else if (id == activeId) finish()
                mode = Mode.NONE
                activeId = -1
                ignored.clear()
            }
            MotionEvent.ACTION_CANCEL -> {
                // システムからタッチを取り上げられた時も、書いた所までの線は残す
                if (mode == Mode.DRAW || mode == Mode.ERASE || mode == Mode.BEZIER) finish() else cancelCurrent()
                mode = Mode.NONE; activeId = -1; ignored.clear(); invalidateCache()
            }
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
            Mode.BEZIER -> bezierDown(p[0], p[1])
            Mode.ERASE -> {
                eraseSnapshot = strokes
                eraseBezSnapshot = beziers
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
                val a = e.findPointerIndex(activeId)
                if (a < 0) return
                val x = e.getX(a); val y = e.getY(a)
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
            Mode.BEZIER -> bezierMove(x, y)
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
                    val fixed = if (shapeMode) try { ShapeFixer.fix(s, before.lastOrNull()) } catch (_: Throwable) { null } else null
                    strokes = when {
                        fixed == null -> before + s
                        fixed.removePrevious -> before.dropLast(1) + fixed.strokes
                        else -> before + fixed.strokes
                    }
                    page?.strokes = strokes
                    pushHistory(before)
                    // 図形に直した時は「手描きのまま」も1段として残す（1回目の「戻す」で手描きに戻る）
                    if (fixed != null) pushHistory(before + s)
                    if (fixed != null) { cacheValid = false; listener?.onShapeFixed(fixed.kind) }
                    val bmp = cache
                    if (fixed == null && cacheValid && bmp != null && s.pen != PenType.HIGHLIGHTER) {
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
                val bsnap = eraseBezSnapshot ?: beziers
                if (snap != null && (snap !== strokes || bsnap !== beziers)) {
                    pushSnap(Snap(snap, bsnap))
                    page?.strokes = strokes
                    page?.beziers = beziers
                    listener?.onStrokesChanged(strokes)
                    listener?.onHistoryChanged()
                }
                eraseSnapshot = null; eraseBezSnapshot = null
                invalidateCache()
            }
            Mode.BEZIER -> bezierUp()
            Mode.LASSO -> finishLasso()
            else -> Unit
        }
        mode = Mode.NONE
        invalidate()
    }

    private fun cancelCurrent() {
        when (mode) {
            Mode.DRAW -> curN = 0
            Mode.BEZIER -> bezierUp()
            Mode.ERASE -> {
                eraseSnapshot?.let { strokes = it }
                eraseBezSnapshot?.let { beziers = it; page?.beziers = it }
                eraseBezSnapshot = null
                eraseSnapshot = null; eraserCursor = null
            }
            Mode.LASSO -> lassoPts.clear()
            else -> Unit
        }
        mode = Mode.NONE
    }

    // ---------- 2本指で拡大・移動 ----------

    private var zoomA = -1
    private var zoomB = -1

    /** 書いている（動かしている）指と、今置いた指の2本で拡大・移動を始める */
    private fun startZoom(e: MotionEvent, newIdx: Int) {
        val a = e.findPointerIndex(activeId).takeIf { it >= 0 } ?: return
        zoomA = activeId; zoomB = e.getPointerId(newIdx)
        mode = Mode.ZOOM
        startMatrix.set(viewMatrix)
        startDist = max(1f, hypot(e.getX(a) - e.getX(newIdx), e.getY(a) - e.getY(newIdx)))
        startFx = (e.getX(a) + e.getX(newIdx)) / 2f
        startFy = (e.getY(a) + e.getY(newIdx)) / 2f
        invalidate()
    }

    private fun zoomMove(e: MotionEvent) {
        val a = e.findPointerIndex(zoomA); val b = e.findPointerIndex(zoomB)
        if (a < 0 || b < 0) return
        val d = max(1f, hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b)))
        val fx = (e.getX(a) + e.getX(b)) / 2f
        val fy = (e.getY(a) + e.getY(b)) / 2f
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
        // ベジェ曲線は消しゴムでは消さない（設定の「選んだ点を消す」「選んだ曲線を消す」で消す）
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

    // ---------- 写真を動かす・大きさを変える ----------

    private enum class ImgDrag { NONE, MOVE, RESIZE }
    private var imgDrag = ImgDrag.NONE
    private var imgOffX = 0f
    private var imgOffY = 0f
    private var imgAspect = 1f
    private var imgChanged = false

    /** true の時、写真を動かす操作は「下絵の写真」だけに効く */
    var traceMode = false
        set(v) { if (field != v) { field = v; invalidateCache() } }

    private fun movable(): List<PageImage> =
        if (traceMode) listOfNotNull(page?.trace?.takeIf { page?.traceLocked != true }) else page?.images ?: emptyList()

    private fun selectedImage(): PageImage? = movable().firstOrNull { it.id == selectedImageId }

    // ================= ベジェ曲線 =================

    /** 伸ばしている途中の曲線 */
    private var activeBezId: String? = null
    /** 選んでいる曲線（色・塗り・消すの対象） */
    private var selectedBezId: String? = null
    private var eraseBezSnapshot: List<BezierPath>? = null
    private enum class BzDrag { NONE, NEW_HANDLE, NODE, HANDLE_OUT, HANDLE_IN, TAP_LAST, TAP_FIRST, GRAD_START, GRAD_END, PATH }
    private var bzDrag = BzDrag.NONE
    private var bzPathId: String? = null
    private var bzIndex = -1
    private var bzStartX = 0f; private var bzStartY = 0f
    private var bzMoved = false
    private var bzBefore: Snap? = null
    private var bzPushed = false

    val selectedBezier: BezierPath? get() = beziers.firstOrNull { it.id == selectedBezId }
    val bezierActive: Boolean get() = activeBezId != null

    /** 掴む判定の広さ（見た目の四角・丸よりずっと広い。ペン先で掴みやすいように） */
    private fun nodeRadius(): Float = 30f * resources.displayMetrics.density / currentScale()

    /** 選んでいる点（その曲線の中の番号） */
    private var selectedNodeIdx = -1
    val selectedNodeIndex: Int get() = if (selectedBezier != null) selectedNodeIdx else -1

    /** 点や取っ手を動かしている間・点を置いた直後に、指の近くを拡大して見せる */
    private var loupeX = 0f; private var loupeY = 0f; private var loupeOn = false

    private fun bzSet(list: List<BezierPath>) {
        if (!bzPushed) { bzBefore?.let { pushSnap(it) } ?: pushSnap(Snap(strokes, beziers)); bzPushed = true }
        beziers = list
        page?.beziers = list
        invalidateCache()
    }

    private fun bzReplace(id: String, f: (BezierPath) -> BezierPath) {
        bzSet(beziers.map { if (it.id == id) f(it) else it })
    }

    private fun bezierDown(x: Float, y: Float) {
        bzMoved = false; bzPushed = false
        bzBefore = Snap(strokes, beziers)
        bzStartX = x; bzStartY = y
        bzDrag = BzDrag.NONE
        val r = nodeRadius()
        // 一番近い物を掴む（点・取っ手・グラデーションの印）。見た目は小さく、掴む判定は広い
        var best = r
        fun take(d: Float, kind: BzDrag, id: String, i: Int) {
            if (d <= best) { best = d; bzDrag = kind; bzPathId = id; bzIndex = i }
        }
        for (b in beziers) {
            // 伸ばしている途中はその曲線だけ、そうでなければ選んでいる曲線だけ（見えている点だけを掴む）
            if (b.id != (activeBezId ?: selectedBezId)) continue
            val showHandles = true
            if (b.id == selectedBezId && b.closed) b.gradient?.let { g ->
                take(hypot(g.x1 - x, g.y1 - y), BzDrag.GRAD_START, b.id, -1)
                take(hypot(g.x2 - x, g.y2 - y), BzDrag.GRAD_END, b.id, -1)
            }
            for ((i, nd) in b.nodes.withIndex()) {
                if (showHandles && nd.hasHandle) {
                    take(hypot(nd.hx - x, nd.hy - y) * 1.05f, BzDrag.HANDLE_OUT, b.id, i)
                    take(hypot(nd.inX - x, nd.inY - y) * 1.05f, BzDrag.HANDLE_IN, b.id, i)
                }
                val kind = when {
                    b.id == activeBezId && i == b.nodes.size - 1 -> BzDrag.TAP_LAST
                    b.id == activeBezId && i == 0 && b.nodes.size >= 2 && !b.closed -> BzDrag.TAP_FIRST
                    else -> BzDrag.NODE
                }
                take(hypot(nd.x - x, nd.y - y), kind, b.id, i)
            }
        }
        // 伸ばしている途中でなければ、曲線の線そのものを押すと選べて、引っ張ると形ごと動く
        if (bzDrag == BzDrag.NONE && activeBezId == null) {
            val lr = 12f * resources.displayMetrics.density / currentScale()
            val hit = beziers.lastOrNull { it.hits(x, y, lr) }
            if (hit != null) { bzDrag = BzDrag.PATH; bzPathId = hit.id; bzIndex = -1 }
        }
        if (bzDrag != BzDrag.NONE) {
            selectedBezId = bzPathId
            if (bzIndex >= 0 || bzDrag == BzDrag.PATH) selectedNodeIdx = bzIndex
            loupeOn = bzDrag != BzDrag.PATH; loupeX = x; loupeY = y
            listener?.onBezierSelected()
            invalidate()
            return
        }
        // 何も掴んでいない：点を置く
        val act = beziers.firstOrNull { it.id == activeBezId }
        if (act != null) {
            bzReplace(act.id) { it.copy(nodes = it.nodes + BezierNode(x, y)) }
            bzPathId = act.id; bzIndex = act.nodes.size
            selectedBezId = act.id
        } else {
            val nb = BezierPath(nodes = listOf(BezierNode(x, y)), color = color, width = strokeWidth)
            bzSet(beziers + nb)
            activeBezId = nb.id; selectedBezId = nb.id
            bzPathId = nb.id; bzIndex = 0
            listener?.onBezierSelected()
        }
        bzDrag = BzDrag.NEW_HANDLE
        selectedNodeIdx = bzIndex
        loupeOn = true; loupeX = x; loupeY = y
        listener?.onBezierSelected()
    }

    private fun bezierMove(x: Float, y: Float) {
        loupeX = x; loupeY = y; invalidate()
        // 細かい所もなぞれるよう、動き始めの判定は小さく（見た目の点の大きさくらい）
        if (!bzMoved && hypot(x - bzStartX, y - bzStartY) > nodeRadius() * 0.2f) bzMoved = true
        if (!bzMoved) return
        val id = bzPathId ?: return
        val i = bzIndex
        when (bzDrag) {
            BzDrag.NEW_HANDLE, BzDrag.HANDLE_OUT -> bzReplace(id) { b -> b.copy(nodes = b.nodes.mapIndexed { k, n -> if (k == i) n.copy(hx = x, hy = y) else n }) }
            BzDrag.HANDLE_IN -> bzReplace(id) { b -> b.copy(nodes = b.nodes.mapIndexed { k, n -> if (k == i) n.copy(hx = 2 * n.x - x, hy = 2 * n.y - y) else n }) }
            BzDrag.GRAD_START -> bzReplace(id) { b -> b.copy(gradient = b.gradient?.copy(x1 = x, y1 = y)) }
            BzDrag.GRAD_END -> bzReplace(id) { b -> b.copy(gradient = b.gradient?.copy(x2 = x, y2 = y)) }
            BzDrag.PATH -> { val b0 = bzBefore?.beziers?.firstOrNull { it.id == id } ?: return
                bzSet(beziers.map { if (it.id == id) b0.translate(x - bzStartX, y - bzStartY) else it }) }
            BzDrag.NODE, BzDrag.TAP_LAST, BzDrag.TAP_FIRST -> bzReplace(id) { b -> b.copy(nodes = b.nodes.mapIndexed { k, n -> if (k == i) n.moveTo(x, y) else n }) }
            BzDrag.NONE -> Unit
        }
    }

    private fun bezierUp() {
        if (!bzMoved) {
            when (bzDrag) {
                BzDrag.TAP_LAST -> finishBezier()             // 最後の点をもう一度押した：確定
                BzDrag.TAP_FIRST -> {                          // 最初の点を押した：閉じて確定
                    val id = activeBezId
                    if (id != null) bzReplace(id) { it.copy(closed = true) }
                    finishBezier()
                }
                else -> Unit
            }
        }
        if (bzPushed) {
            listener?.onStrokesChanged(strokes)
            listener?.onHistoryChanged()
        }
        bzDrag = BzDrag.NONE; bzPushed = false; bzBefore = null
        loupeOn = false
        invalidate()
    }

    /** 伸ばしている曲線を確定する（設定の「終わる」） */
    fun finishBezier() {
        if (activeBezId == null) return
        activeBezId = null
        invalidate()
        listener?.onBezierSelected()
    }

    private fun bzCommand(f: () -> Unit) {
        bzPushed = false; bzBefore = null
        f()
        if (bzPushed) { listener?.onStrokesChanged(strokes); listener?.onHistoryChanged(); listener?.onBezierSelected() }
        bzPushed = false
    }

    /** 選んでいる（または伸ばしている）曲線を閉じた形にする */
    fun closeBezier(): Boolean {
        val b = beziers.firstOrNull { it.id == (activeBezId ?: selectedBezId) } ?: return false
        if (b.nodes.size < 2) return false
        bzCommand { bzReplace(b.id) { it.copy(closed = true) } }
        selectedBezId = b.id
        finishBezier()
        return true
    }

    /** 選んでいる閉じた形の塗り（null で塗らない） */
    fun setBezierFill(c: Int?): Boolean {
        val b = selectedBezier ?: return false
        if (!b.closed) return false
        bzCommand { bzReplace(b.id) { it.copy(fill = c, gradient = null) } }
        return true
    }

    /** 選んでいる閉じた形をグラデーション塗りにする。dir 0=横 1=縦 2=斜め、null なら今の向きのまま色だけ変える */
    fun setBezierGradient(c1: Int, c2: Int, dir: Int? = null): Boolean {
        val b = selectedBezier ?: return false
        if (!b.closed) return false
        val old = b.gradient
        val g = if (old != null && dir == null) old.copy(c1 = c1, c2 = c2) else b.defaultGradient(c1, c2, dir ?: 0) ?: return false
        bzCommand { bzReplace(b.id) { it.copy(gradient = g) } }
        invalidate()
        return true
    }

    /** 選んでいる曲線の色と太さを変える */
    fun setBezierStyle(c: Int, w: Float) {
        val b = selectedBezier ?: return
        if (b.color == c && b.width == w) return
        bzCommand { bzReplace(b.id) { it.copy(color = c, width = w) } }
    }

    /** 選んでいる点だけを消す（手書きの線や他の曲線はそのまま） */
    fun deleteSelectedNode(): Boolean {
        val b = selectedBezier ?: return false
        val i = selectedNodeIdx
        if (i !in b.nodes.indices) return false
        val left = b.nodes.filterIndexed { k, _ -> k != i }
        bzCommand {
            if (left.isEmpty()) bzSet(beziers.filterNot { it.id == b.id })
            else bzReplace(b.id) { it.copy(nodes = left, closed = it.closed && left.size >= 3, fill = if (it.closed && left.size >= 3) it.fill else null) }
        }
        if (left.isEmpty()) { if (activeBezId == b.id) activeBezId = null; selectedBezId = null; selectedNodeIdx = -1 }
        else selectedNodeIdx = (i - 1).coerceAtLeast(0).coerceAtMost(left.size - 1)
        listener?.onBezierSelected()
        invalidate()
        return true
    }

    fun deleteSelectedBezier(): Boolean {
        val b = selectedBezier ?: return false
        bzCommand { bzSet(beziers.filterNot { it.id == b.id }) }
        if (activeBezId == b.id) activeBezId = null
        selectedBezId = null
        listener?.onBezierSelected()
        return true
    }

    private val bzLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF1A73E8.toInt() }
    private val bzNodeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val bzNodeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /**
     * 点（四角）と取っ手（丸）。Illustrator と同じぐらい小さく描く（線や絵を隠さない）。
     * 掴む判定は nodeRadius() で、見た目よりずっと広い。
     */
    private fun drawBezierHandles(canvas: Canvas) {
        if (beziers.isEmpty()) return
        canvas.save(); canvas.concat(viewMatrix)
        val d = resources.displayMetrics.density / currentScale()
        val nr = 3f * d          // 四角の半分（6dp 角）
        val hr = 2.5f * d        // 取っ手の丸の半径（5dp）
        bzLine.strokeWidth = 1f * d
        bzNodeLine.strokeWidth = 1f * d
        val blue = 0xFF1A73E8.toInt()
        for (b in beziers) {
            val showHandles = b.id == activeBezId || b.id == selectedBezId
            if (b.id == selectedBezId && b.closed) b.gradient?.let { g ->
                // グラデーションの向き：始まり（丸）から終わり（四角）への線
                bzLine.color = 0xFF333333.toInt()
                canvas.drawLine(g.x1, g.y1, g.x2, g.y2, bzLine)
                bzNodeFill.color = g.c1; canvas.drawCircle(g.x1, g.y1, 5f * d, bzNodeFill)
                bzNodeLine.color = 0xFFFFFFFF.toInt(); canvas.drawCircle(g.x1, g.y1, 5f * d, bzNodeLine)
                bzNodeLine.color = 0xFF333333.toInt(); canvas.drawCircle(g.x1, g.y1, 6f * d, bzNodeLine)
                bzNodeFill.color = g.c2; canvas.drawRect(g.x2 - 4.5f * d, g.y2 - 4.5f * d, g.x2 + 4.5f * d, g.y2 + 4.5f * d, bzNodeFill)
                bzNodeLine.color = 0xFFFFFFFF.toInt(); canvas.drawRect(g.x2 - 4.5f * d, g.y2 - 4.5f * d, g.x2 + 4.5f * d, g.y2 + 4.5f * d, bzNodeLine)
                bzNodeLine.color = 0xFF333333.toInt(); canvas.drawRect(g.x2 - 5.5f * d, g.y2 - 5.5f * d, g.x2 + 5.5f * d, g.y2 + 5.5f * d, bzNodeLine)
                bzLine.color = blue
            }
            for ((i, n) in b.nodes.withIndex()) {
                if (showHandles && n.hasHandle) {
                    canvas.drawLine(n.inX, n.inY, n.hx, n.hy, bzLine)
                    bzNodeFill.color = blue
                    canvas.drawCircle(n.hx, n.hy, hr, bzNodeFill)
                    canvas.drawCircle(n.inX, n.inY, hr, bzNodeFill)
                }
                if (!showHandles && b.id != selectedBezId) continue  // 選んでいない曲線は点を出さない（絵を隠さない）
                val last = b.id == activeBezId && i == b.nodes.size - 1
                val first = b.id == activeBezId && i == 0 && b.nodes.size >= 2 && !b.closed
                val sel = b.id == selectedBezId && i == selectedNodeIdx
                bzNodeFill.color = when {
                    last -> 0xFFE53935.toInt()      // 赤：最後の点（もう一度押すと終わる）
                    first -> 0xFF43A047.toInt()     // 緑：最初の点（押すと閉じる）
                    sel -> blue                     // 塗りつぶし：選んでいる点（Illustrator と同じ）
                    else -> 0xFFFFFFFF.toInt()      // 白抜き：選んでいない点
                }
                canvas.drawRect(n.x - nr, n.y - nr, n.x + nr, n.y + nr, bzNodeFill)
                bzNodeLine.color = if (last || first) 0xFFFFFFFF.toInt() else blue
                canvas.drawRect(n.x - nr, n.y - nr, n.x + nr, n.y + nr, bzNodeLine)
            }
        }
        canvas.restore()
    }

    private val loupeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF1A73E8.toInt() }
    private val loupeCross = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xCCE53935.toInt() }
    private val loupeBg = Paint().apply { color = 0xFFFFFFFF.toInt() }
    private val loupeClip = Path()

    /** 拡大鏡：指（ペン先）の近くを 3 倍で、指に隠れない所に丸く出す */
    private fun drawLoupe(canvas: Canvas) {
        if (!loupeOn || tool != Tool.BEZIER) return
        val d = resources.displayMetrics.density
        val rad = 70f * d
        val zoom = 3f
        tmpPt[0] = loupeX; tmpPt[1] = loupeY
        viewMatrix.mapPoints(tmpPt)
        val fx = tmpPt[0]; val fy = tmpPt[1]
        // 指の左上に出す。上に余りが無い時は下に、左に余りが無い時は右に
        var cx = fx - rad * 1.3f; var cy = fy - rad * 1.9f
        if (cy - rad < 0) cy = fy + rad * 1.9f
        if (cx - rad < 0) cx = fx + rad * 1.3f
        if (cx + rad > width) cx = width - rad
        canvas.save()
        loupeClip.reset(); loupeClip.addCircle(cx, cy, rad, Path.Direction.CW)
        canvas.clipPath(loupeClip)
        canvas.drawCircle(cx, cy, rad, loupeBg)
        canvas.translate(cx, cy); canvas.scale(zoom, zoom); canvas.translate(-fx, -fy)
        cache?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        drawBezierHandles(canvas)
        canvas.restore()
        loupeCross.strokeWidth = 1.2f * d
        canvas.drawLine(cx - 12f * d, cy, cx + 12f * d, cy, loupeCross)
        canvas.drawLine(cx, cy - 12f * d, cx, cy + 12f * d, loupeCross)
        loupeBorder.strokeWidth = 2.5f * d
        canvas.drawCircle(cx, cy, rad, loupeBorder)
    }

    private fun handleRadius(): Float = 26f * resources.displayMetrics.density / currentScale()

    private fun imageTouch(e: MotionEvent) {
        val p = toPage(e.getX(0), e.getY(0))
        val x = p[0]; val y = p[1]
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                imgChanged = false
                val sel = selectedImage()
                if (sel != null && hypot(x - (sel.x + sel.w), y - (sel.y + sel.h)) <= handleRadius() * 1.4f) {
                    imgDrag = ImgDrag.RESIZE; imgAspect = sel.h / max(1f, sel.w)
                    return
                }
                val hit = movable().lastOrNull { x >= it.x && x <= it.x + it.w && y >= it.y && y <= it.y + it.h }
                if (hit != null) {
                    if (hit.id != selectedImageId) { selectedImageId = hit.id; listener?.onImageSelected(hit.id) }
                    imgDrag = ImgDrag.MOVE; imgOffX = x - hit.x; imgOffY = y - hit.y
                } else {
                    imgDrag = ImgDrag.NONE
                    if (selectedImageId != null) { selectedImageId = null; listener?.onImageSelected(null) }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val im = selectedImage() ?: return
                when (imgDrag) {
                    ImgDrag.MOVE -> {
                        im.x = (x - imgOffX).coerceIn(-im.w * 0.8f, PAGE_W - im.w * 0.2f)
                        im.y = (y - imgOffY).coerceIn(-im.h * 0.8f, PAGE_H - im.h * 0.2f)
                    }
                    ImgDrag.RESIZE -> {
                        val nw = (x - im.x).coerceIn(40f, PAGE_W * 1.5f)
                        im.w = nw; im.h = nw * imgAspect
                    }
                    ImgDrag.NONE -> return
                }
                imgChanged = true
                invalidateCache()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                imgDrag = ImgDrag.NONE
                if (imgChanged) { imgChanged = false; listener?.onImagesChanged() }
            }
        }
    }

    /** 写真を足した・消した時に描き直す */
    fun refreshImages() = invalidateCache()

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

/** xdpi/ydpi が densityDpi から 30% 以上ずれている時は densityDpi を使う */
internal fun robustDpi(dm: android.util.DisplayMetrics): Float {
    val d = dm.densityDpi.toFloat().takeIf { it > 0f } ?: 160f
    val x = (dm.xdpi + dm.ydpi) / 2f
    return if (x <= 0f || kotlin.math.abs(x - d) / d > 0.3f) d else x
}
