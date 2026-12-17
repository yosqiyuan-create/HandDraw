package jp.urushihara.handdraw.ink

import jp.urushihara.handdraw.model.Stroke
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 手で描いた丸・四角・直線・矢印を、綺麗な形に直す（「図形」ボタンがオンの時だけ使う）。
 * 直した線は shape = true の印を付ける（文字の変換には使わない）。
 */
object ShapeFixer {
    enum class Kind(val label: String) { LINE("直線"), CIRCLE("丸"), ELLIPSE("楕円"), RECT("四角"), ARROW("矢印") }

    /**
     * @param removePrevious true の時、直前の線（矢印の軸）も置き換える
     */
    class Result(val kind: Kind, val strokes: List<Stroke>, val removePrevious: Boolean = false)

    fun fix(s: Stroke, previous: Stroke?): Result? {
        if (s.size < 2) return null
        val xs = s.xs; val ys = s.ys; val n = s.size
        val b = s.bounds()
        val w = b[2] - b[0]; val h = b[3] - b[1]
        val diag = hypot(w, h)
        if (diag < 15f) {
            // 小さな「く」の字：直前の直線の先に付けた矢じり
            return arrowHead(s, previous)
        }
        var len = 0f
        for (i in 1 until n) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        val gap = hypot(xs[n - 1] - xs[0], ys[n - 1] - ys[0])

        // ---- 直線 ----
        val chord = gap
        if (chord > 20f && len < chord * 1.08f) {
            var maxDev = 0f
            for (i in 0 until n) maxDev = max(maxDev, segDist(xs[i], ys[i], xs[0], ys[0], xs[n - 1], ys[n - 1]))
            if (maxDev < chord * 0.06f) {
                var x1 = xs[n - 1]; var y1 = ys[n - 1]
                val ang = Math.toDegrees(atan2((y1 - ys[0]).toDouble(), (x1 - xs[0]).toDouble()))
                val a = ((ang % 90.0) + 90.0) % 90.0
                if (a < 6.0 || a > 84.0) { // ほぼ水平・垂直ならまっすぐに
                    if (abs(x1 - xs[0]) > abs(y1 - ys[0])) y1 = ys[0] else x1 = xs[0]
                }
                return Result(Kind.LINE, listOf(make(s, floatArrayOf(xs[0], x1), floatArrayOf(ys[0], y1))))
            }
        }

        // ---- 矢印を一筆で（軸 → 矢じり） ----
        oneStrokeArrow(s, len)?.let { return it }

        // ---- 矢じりだけ（直前の直線の先） ----
        arrowHead(s, previous)?.let { return it }

        // ---- 閉じた形：丸・四角 ----
        if (gap < max(w, h) * 0.3f && len > 60f && w > 12f && h > 12f) {
            val simp = simplifyClosed(xs, ys, n, diag * 0.07f)
            val corners = simp.size
            if (corners in 4..5 && rectLike(xs, ys, n, b)) {
                return Result(Kind.RECT, listOf(make(s,
                    floatArrayOf(b[0], b[2], b[2], b[0], b[0]),
                    floatArrayOf(b[1], b[1], b[3], b[3], b[1]))))
            }
            // 楕円としてのずれ
            val cx = (b[0] + b[2]) / 2f; val cy = (b[1] + b[3]) / 2f
            val rx = w / 2f; val ry = h / 2f
            var dev = 0f
            for (i in 0 until n) {
                val dx = (xs[i] - cx) / rx; val dy = (ys[i] - cy) / ry
                dev += abs(sqrt(dx * dx + dy * dy) - 1f)
            }
            dev /= n
            if (dev < 0.18f) {
                val circle = abs(w - h) < max(w, h) * 0.18f
                val r = (rx + ry) / 2f
                val ex = if (circle) r else rx; val ey = if (circle) r else ry
                val m = 72
                val px = FloatArray(m + 1); val py = FloatArray(m + 1)
                for (i in 0..m) {
                    val t = (2 * Math.PI * i / m)
                    px[i] = cx + ex * cos(t).toFloat(); py[i] = cy + ey * sin(t).toFloat()
                }
                return Result(if (circle) Kind.CIRCLE else Kind.ELLIPSE, listOf(make(s, px, py)))
            }
            if (rectLike(xs, ys, n, b)) {
                return Result(Kind.RECT, listOf(make(s,
                    floatArrayOf(b[0], b[2], b[2], b[0], b[0]),
                    floatArrayOf(b[1], b[1], b[3], b[3], b[1]))))
            }
        }
        return null
    }

    /** 点の多くが外枠（四角の辺）の近くにあるか */
    private fun rectLike(xs: FloatArray, ys: FloatArray, n: Int, b: FloatArray): Boolean {
        val tol = max(b[2] - b[0], b[3] - b[1]) * 0.12f
        var near = 0
        for (i in 0 until n) {
            val d = min(min(abs(xs[i] - b[0]), abs(xs[i] - b[2])), min(abs(ys[i] - b[1]), abs(ys[i] - b[3])))
            if (d < tol) near++
        }
        return near >= n * 0.85f
    }

    private fun oneStrokeArrow(s: Stroke, len: Float): Result? {
        val pts = simplify(s.xs, s.ys, s.size, max(4f, len * 0.04f))
        if (pts.size < 3) return null
        val tipX = pts[1][0]; val tipY = pts[1][1]
        val shaft = hypot(tipX - pts[0][0], tipY - pts[0][1])
        if (shaft < len * 0.55f || shaft < 40f) return null
        // 2つ目以降の点は全部、先端の近く（矢じり）
        for (i in 2 until pts.size) {
            if (hypot(pts[i][0] - tipX, pts[i][1] - tipY) > shaft * 0.45f) return null
        }
        return Result(Kind.ARROW, arrowStrokes(s, pts[0][0], pts[0][1], tipX, tipY))
    }

    /** 直前の直線の端の近くに描いた小さな「く」の字 → その直線を矢印にする */
    private fun arrowHead(s: Stroke, prev: Stroke?): Result? {
        if (prev == null || prev.size < 2) return null
        val sb = s.bounds()
        val sd = hypot(sb[2] - sb[0], sb[3] - sb[1])
        val pts = simplify(s.xs, s.ys, s.size, max(3f, sd * 0.15f))
        if (pts.size !in 3..4) return null
        val px0 = prev.xs[0]; val py0 = prev.ys[0]; val px1 = prev.xs[prev.size - 1]; val py1 = prev.ys[prev.size - 1]
        val plen = hypot(px1 - px0, py1 - py0)
        if (plen < 40f) return null
        // 直前の線がほぼ直線か
        for (i in 0 until prev.size) if (segDist(prev.xs[i], prev.ys[i], px0, py0, px1, py1) > plen * 0.08f) return null
        // 「く」の頂点：始点と終点を結ぶ線から一番遠い点
        val fx = s.xs[0]; val fy = s.ys[0]; val lx = s.xs[s.size - 1]; val ly = s.ys[s.size - 1]
        var vi = 0; var vd = -1f
        for (i in 0 until s.size) { val d = segDist(s.xs[i], s.ys[i], fx, fy, lx, ly); if (d > vd) { vd = d; vi = i } }
        if (vd < sd * 0.2f) return null
        val vx = s.xs[vi]; val vy = s.ys[vi]
        val b = s.bounds()
        if (hypot(b[2] - b[0], b[3] - b[1]) > plen * 0.6f) return null
        val d1 = hypot(vx - px1, vy - py1); val d0 = hypot(vx - px0, vy - py0)
        val near = plen * 0.25f
        return when {
            d1 < near && d1 <= d0 -> Result(Kind.ARROW, arrowStrokes(prev, px0, py0, px1, py1), removePrevious = true)
            d0 < near -> Result(Kind.ARROW, arrowStrokes(prev, px1, py1, px0, py0), removePrevious = true)
            else -> null
        }
    }

    private fun arrowStrokes(src: Stroke, x0: Float, y0: Float, x1: Float, y1: Float): List<Stroke> {
        val len = hypot(x1 - x0, y1 - y0)
        val head = (len * 0.22f).coerceIn(14f, 60f)
        val ang = atan2(y1 - y0, x1 - x0)
        val a1 = ang + Math.PI.toFloat() * 5f / 6f
        val a2 = ang - Math.PI.toFloat() * 5f / 6f
        val shaft = make(src, floatArrayOf(x0, x1), floatArrayOf(y0, y1))
        val tip = make(src,
            floatArrayOf(x1 + head * cos(a1), x1, x1 + head * cos(a2)),
            floatArrayOf(y1 + head * sin(a1), y1, y1 + head * sin(a2)))
        return listOf(shaft, tip)
    }

    private fun make(src: Stroke, xs: FloatArray, ys: FloatArray): Stroke =
        Stroke(src.pen, src.color, src.width, src.t0, xs, ys, IntArray(xs.size) { it * 10 }, shape = true)

    // ---------- 計算の道具 ----------

    fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        if (l2 == 0f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Ramer–Douglas–Peucker で角だけ残す */
    fun simplify(xs: FloatArray, ys: FloatArray, n: Int, eps: Float): List<FloatArray> {
        if (n < 2) return listOf(floatArrayOf(xs[0], ys[0]))
        val keep = BooleanArray(n); keep[0] = true; keep[n - 1] = true
        fun rec(a: Int, b: Int) {
            var md = 0f; var mi = -1
            for (i in a + 1 until b) {
                val d = segDist(xs[i], ys[i], xs[a], ys[a], xs[b], ys[b])
                if (d > md) { md = d; mi = i }
            }
            if (mi >= 0 && md > eps) { keep[mi] = true; rec(a, mi); rec(mi, b) }
        }
        rec(0, n - 1)
        return (0 until n).filter { keep[it] }.map { floatArrayOf(xs[it], ys[it]) }
    }

    /** 閉じた形の角の数（始点を一番遠い点に取り直してから簡略化） */
    private fun simplifyClosed(xs: FloatArray, ys: FloatArray, n: Int, eps: Float): List<FloatArray> {
        var far = 0; var fd = 0f
        for (i in 0 until n) { val d = hypot(xs[i] - xs[0], ys[i] - ys[0]); if (d > fd) { fd = d; far = i } }
        val a = simplify(xs.copyOfRange(0, far + 1), ys.copyOfRange(0, far + 1), far + 1, eps)
        val b = simplify(xs.copyOfRange(far, n), ys.copyOfRange(far, n), n - far, eps)
        // 両方の端（始点と一番遠い点）が重複するので除く。始点と終点が近いので終点も除く
        val pts = a + b.drop(1)
        return pts.dropLast(1).let { l -> if (l.size > 1 && hypot(l.last()[0] - l[0][0], l.last()[1] - l[0][1]) < eps * 2) l.dropLast(1) else l }
    }
}
