package jp.urushihara.handdraw.model

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * ベジェ曲線の点（v1.0.9）。座標はページ座標。
 * (hx, hy) は曲がり具合を決める取っ手（点から先へ出る側）。
 * 手前側の取っ手は点を中心に反対向き（2x - hx, 2y - hy）で、滑らかにつながる。
 * 取っ手が点と同じ位置なら、その点は角になる。
 */
@Serializable
data class BezierNode(val x: Float, val y: Float, val hx: Float = x, val hy: Float = y) {
    val inX: Float get() = 2 * x - hx
    val inY: Float get() = 2 * y - hy
    val hasHandle: Boolean get() = hypot(hx - x, hy - y) > 0.5f

    fun moveTo(nx: Float, ny: Float) = BezierNode(nx, ny, hx + (nx - x), hy + (ny - y))
}

/**
 * グラデーション塗り（v1.0.12）。閉じた形の中を、始まり (x1,y1) の色 c1 から終わり (x2,y2) の色 c2 へぼかして塗る。
 * 座標はページ座標なので、斜めにも入れられ、後から始まりと終わりを動かせる。
 */
@Serializable
data class BezierGradient(
    val c1: Int, val c2: Int,
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
)

/**
 * ベジェ曲線1本。点と取っ手の位置をそのまま保存するので、開き直しても同じ形で出て、後から直せる。
 * 値は変えずに作り直す形（戻す・進むのため）。
 */
@Serializable
data class BezierPath(
    val id: String = UUID.randomUUID().toString(),
    val nodes: List<BezierNode> = emptyList(),
    val color: Int = 0xFF1A1A1A.toInt(),
    val width: Float = 3f,
    /** 閉じた形（最後の点から最初の点へつなぐ） */
    val closed: Boolean = false,
    /** 中を塗る色。null なら塗らない */
    val fill: Int? = null,
    /** グラデーション塗り（閉じた形だけ）。ある時は fill より優先 */
    val gradient: BezierGradient? = null,
) {
    /** 形全体を (dx, dy) だけ動かす（グラデーションの印も一緒に） */
    fun translate(dx: Float, dy: Float) = copy(
        nodes = nodes.map { BezierNode(it.x + dx, it.y + dy, it.hx + dx, it.hy + dy) },
        gradient = gradient?.let { it.copy(x1 = it.x1 + dx, y1 = it.y1 + dy, x2 = it.x2 + dx, y2 = it.y2 + dy) },
    )

    /** 形の範囲に合わせたグラデーションの始まりと終わり。dir 0=横 1=縦 2=斜め */
    fun defaultGradient(c1: Int, c2: Int, dir: Int = 0): BezierGradient? {
        val b = bounds() ?: return null
        val cx = (b[0] + b[2]) / 2f; val cy = (b[1] + b[3]) / 2f
        return when (dir) {
            1 -> BezierGradient(c1, c2, cx, b[1], cx, b[3])
            2 -> BezierGradient(c1, c2, b[0], b[1], b[2], b[3])
            else -> BezierGradient(c1, c2, b[0], cy, b[2], cy)
        }
    }

    /** 各区間の制御点（始点, 取っ手1, 取っ手2, 終点）。閉じた形なら最後→最初も入る */
    fun segments(): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        val n = nodes.size
        if (n < 2) return out
        val last = if (closed) n else n - 1
        for (i in 0 until last) {
            val a = nodes[i]; val b = nodes[(i + 1) % n]
            out.add(floatArrayOf(a.x, a.y, a.hx, a.hy, b.inX, b.inY, b.x, b.y))
        }
        return out
    }

    /** 曲線の上の点を細かく取る（当たり判定・範囲の計算用） */
    fun sample(stepsPerSegment: Int = 16): List<FloatArray> {
        if (nodes.size == 1) return listOf(floatArrayOf(nodes[0].x, nodes[0].y))
        val out = ArrayList<FloatArray>()
        for (s in segments()) {
            for (k in 0..stepsPerSegment) {
                val t = k / stepsPerSegment.toFloat()
                val u = 1 - t
                val x = u * u * u * s[0] + 3 * u * u * t * s[2] + 3 * u * t * t * s[4] + t * t * t * s[6]
                val y = u * u * u * s[1] + 3 * u * u * t * s[3] + 3 * u * t * t * s[5] + t * t * t * s[7]
                out.add(floatArrayOf(x, y))
            }
        }
        return out
    }

    /** 線と取っ手を含まない、描いた形の範囲（線の太さ込み） */
    fun bounds(): FloatArray? {
        val pts = sample()
        if (pts.isEmpty()) return null
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (p in pts) { l = min(l, p[0]); t = min(t, p[1]); r = max(r, p[0]); b = max(b, p[1]) }
        val hw = width / 2f
        return floatArrayOf(l - hw, t - hw, r + hw, b + hw)
    }

    /** (x, y) が線から r 以内か */
    fun hits(x: Float, y: Float, r: Float): Boolean {
        val pts = sample()
        val rr = r + width / 2f
        if (pts.size == 1) return hypot(pts[0][0] - x, pts[0][1] - y) <= rr
        for (i in 1 until pts.size) {
            if (segDist(x, y, pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1]) <= rr) return true
        }
        return false
    }

    private fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        if (l2 == 0f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}
