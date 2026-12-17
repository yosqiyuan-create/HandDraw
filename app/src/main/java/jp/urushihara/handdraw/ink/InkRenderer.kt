package jp.urushihara.handdraw.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import jp.urushihara.handdraw.model.PAGE_H
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PageImage
import jp.urushihara.handdraw.data.ImageStore
import jp.urushihara.handdraw.model.PaperType
import jp.urushihara.handdraw.model.PenType
import jp.urushihara.handdraw.model.Stroke
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.max

/** 紙とストロークの描画。画面・サムネイル・PNG・PDF で共通に使う（座標はすべてページ座標）。 */
object InkRenderer {
    const val RULE_GAP = 50f
    const val RULE_TOP = 110f
    const val GRID_GAP = 40f

    private val pathCache = WeakHashMap<Stroke, Path>()
    private val widthCache = WeakHashMap<Stroke, FloatArray>()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun isDark(color: Int): Boolean =
        (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000 < 110

    fun drawPaper(c: Canvas, paper: PaperType, bg: Int) {
        dotPaint.color = bg
        c.drawRect(0f, 0f, PAGE_W, PAGE_H, dotPaint)
        linePaint.color = if (isDark(bg)) 0x40FFFFFF else 0x33000000
        linePaint.strokeWidth = 1.2f
        when (paper) {
            PaperType.RULED -> {
                var y = RULE_TOP
                while (y < PAGE_H - 30f) { c.drawLine(40f, y, PAGE_W - 40f, y, linePaint); y += RULE_GAP }
            }
            PaperType.GRID -> {
                var x = GRID_GAP
                while (x < PAGE_W) { c.drawLine(x, 0f, x, PAGE_H, linePaint); x += GRID_GAP }
                var y = GRID_GAP
                while (y < PAGE_H) { c.drawLine(0f, y, PAGE_W, y, linePaint); y += GRID_GAP }
            }
            PaperType.PLAIN -> Unit
        }
    }

    /** 蛍光ペンを先に（文字の下に）描き、その上に他のペンを書いた順に描く */
    fun drawStrokes(c: Canvas, strokes: List<Stroke>) {
        for (s in strokes) if (s.pen == PenType.HIGHLIGHTER) drawStroke(c, s)
        for (s in strokes) if (s.pen != PenType.HIGHLIGHTER) drawStroke(c, s)
    }

    /**
     * @param withTrace 下絵の写真を入れるか（初期値：表示中なら入れる）
     */
    fun drawPage(c: Canvas, page: Page, withTrace: Boolean = page.trace != null && page.traceVisible) {
        drawPaper(c, page.paper, page.bgColor)
        if (withTrace) drawTrace(c, page)
        drawImages(c, page.images)
        drawBeziers(c, page.beziers)
        drawStrokes(c, page.strokes)
    }

    private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val missingPaint = Paint().apply { color = 0x22000000 }
    private val missingText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt(); textSize = 22f }
    private val dst = android.graphics.RectF()

    private val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bezStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val bezFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun bezierPath(b: jp.urushihara.handdraw.model.BezierPath): Path {
        val p = Path()
        val n = b.nodes
        if (n.isEmpty()) return p
        p.moveTo(n[0].x, n[0].y)
        for (s in b.segments()) p.cubicTo(s[2], s[3], s[4], s[5], s[6], s[7])
        if (b.closed && n.size > 1) p.close()
        return p
    }

    /** ベジェ曲線（塗り → 線の順） */
    fun drawBeziers(c: Canvas, list: List<jp.urushihara.handdraw.model.BezierPath>) {
        for (b in list) {
            if (b.nodes.isEmpty()) continue
            if (b.nodes.size == 1) {
                bezFill.color = b.color
                c.drawCircle(b.nodes[0].x, b.nodes[0].y, b.width / 2f, bezFill)
                continue
            }
            val path = bezierPath(b)
            val f = b.fill
            val g = b.gradient
            if (b.closed && g != null) {
                bezFill.color = 0xFFFFFFFF.toInt()
                bezFill.shader = if (g.x1 == g.x2 && g.y1 == g.y2) null
                    else android.graphics.LinearGradient(g.x1, g.y1, g.x2, g.y2, g.c1, g.c2, android.graphics.Shader.TileMode.CLAMP)
                if (bezFill.shader == null) bezFill.color = g.c1
                c.drawPath(path, bezFill)
                bezFill.shader = null
            } else if (b.closed && f != null) { bezFill.color = f; c.drawPath(path, bezFill) }
            bezStroke.color = b.color; bezStroke.strokeWidth = b.width
            c.drawPath(path, bezStroke)
        }
    }

    /** 下絵の写真（紙のすぐ上・一番下に、薄く） */
    fun drawTrace(c: Canvas, page: Page) {
        val t = page.trace ?: return
        dst.set(t.x, t.y, t.x + t.w, t.y + t.h)
        val b = ImageStore.bitmap(t.file)
        if (b != null) {
            tracePaint.alpha = (page.traceAlpha.coerceIn(0.05f, 0.9f) * 255).toInt()
            c.drawBitmap(b, null, dst, tracePaint)
        } else {
            c.drawRect(dst, missingPaint)
            c.drawText("下絵の写真が見つかりません", t.x + 10f, t.y + 30f, missingText)
        }
    }

    /** 貼った写真（紙の上、手書きの下） */
    fun drawImages(c: Canvas, images: List<PageImage>) {
        for (im in images) {
            dst.set(im.x, im.y, im.x + im.w, im.y + im.h)
            val b = ImageStore.bitmap(im.file)
            if (b != null) c.drawBitmap(b, null, dst, imgPaint)
            else {
                c.drawRect(dst, missingPaint)
                c.drawText("写真が見つかりません", im.x + 10f, im.y + 30f, missingText)
            }
        }
    }

    fun drawStroke(c: Canvas, s: Stroke, alphaOverride: Int = -1) {
        if (s.size == 0) return
        val color = when {
            s.pen == PenType.HIGHLIGHTER -> (s.color and 0x00FFFFFF) or (0x66 shl 24)
            else -> s.color
        }
        if (s.size == 1) {
            dotPaint.color = color
            if (alphaOverride >= 0) dotPaint.alpha = alphaOverride
            c.drawCircle(s.xs[0], s.ys[0], s.width / 2f, dotPaint)
            return
        }
        strokePaint.color = color
        if (alphaOverride >= 0) strokePaint.alpha = alphaOverride
        when {
            s.shape && s.pen != PenType.HIGHLIGHTER -> {
                strokePaint.strokeWidth = s.width
                c.drawPath(pathOf(s), strokePaint)
            }
            s.pen == PenType.BRUSH -> {
                val w = brushWidths(s)
                for (i in 1 until s.size) {
                    strokePaint.strokeWidth = (w[i - 1] + w[i]) / 2f
                    c.drawLine(s.xs[i - 1], s.ys[i - 1], s.xs[i], s.ys[i], strokePaint)
                }
            }
            s.pen == PenType.HIGHLIGHTER -> {
                strokePaint.strokeCap = Paint.Cap.SQUARE
                strokePaint.strokeWidth = s.width
                c.drawPath(pathOf(s), strokePaint)
                strokePaint.strokeCap = Paint.Cap.ROUND
            }
            else -> {
                strokePaint.strokeWidth = s.width
                c.drawPath(pathOf(s), strokePaint)
            }
        }
    }

    /** 点の中点を結ぶ二次ベジェで、なめらかな線にする */
    fun pathOf(s: Stroke): Path = pathCache.getOrPut(s) {
        if (s.shape) Path().apply { moveTo(s.xs[0], s.ys[0]); for (i in 1 until s.size) lineTo(s.xs[i], s.ys[i]) }
        else buildPath(s.xs, s.ys, s.size)
    }

    fun buildPath(xs: FloatArray, ys: FloatArray, n: Int): Path {
        val p = Path()
        if (n == 0) return p
        p.moveTo(xs[0], ys[0])
        if (n == 2) { p.lineTo(xs[1], ys[1]); return p }
        for (i in 1 until n - 1) {
            val mx = (xs[i] + xs[i + 1]) / 2f
            val my = (ys[i] + ys[i + 1]) / 2f
            p.quadTo(xs[i], ys[i], mx, my)
        }
        p.lineTo(xs[n - 1], ys[n - 1])
        return p
    }

    /** 筆ペン：速く引くと細く、ゆっくり引くと太く */
    fun brushWidths(s: Stroke): FloatArray = widthCache.getOrPut(s) {
        brushWidths(s.xs, s.ys, s.dt, s.size, s.width)
    }

    fun brushWidths(xs: FloatArray, ys: FloatArray, dt: IntArray, n: Int, base: Float): FloatArray {
        val out = FloatArray(n)
        var f = 1.0f
        for (i in 0 until n) {
            if (i > 0) {
                val d = hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
                val t = max(1, dt[i] - dt[i - 1])
                val v = d / t // ページ単位 / ms
                val target = (1.55f / (1f + v * 1.1f)).coerceIn(0.28f, 1.55f)
                f += (target - f) * 0.35f
            }
            out[i] = base * f
        }
        // 書き始めと書き終わりを少し細くして筆らしくする
        if (n > 3) { out[0] *= 0.6f; out[n - 1] *= 0.5f }
        return out
    }

    fun renderBitmap(page: Page, widthPx: Int): Bitmap {
        val scale = widthPx / PAGE_W
        val bmp = Bitmap.createBitmap(widthPx, (PAGE_H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        drawPage(c, page)
        return bmp
    }
}
