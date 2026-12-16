package jp.urushihara.handdraw.ink

/**
 * 手のひらの誤描画を防ぐ判定（画面や Android に依存しない部分）。
 *
 * 静電式のペンは、タブレットからは「指」と同じに見えるので、次の3つで見分ける。
 * 1. 接触面積：触れた所の大きさ（mm）がしきい値を超えたら手のひらとみなす。
 * 2. 手を置く範囲：利き手側の下の隅で始まったタッチは描かない。
 * 3. 書いている間に増えた2つ目以降のタッチは無視する（判定は InkCanvasView 側）。
 */
class PalmFilter {
    /** 大きいタッチを無視するか */
    var sizeCheck: Boolean = true
    /** これより大きいタッチ（mm）は手のひらとして無視 */
    var maxTouchMm: Float = 15f
    /** 手を置く範囲を使うか */
    var guardOn: Boolean = true
    /** true = 右手で書く（右下を描かない範囲にする）、false = 左手（左下） */
    var rightHanded: Boolean = true
    /** 手を置く範囲の幅と高さ（画面に対する割合 0〜1） */
    var guardWidth: Float = 0.35f
    var guardHeight: Float = 0.30f

    enum class Verdict { OK, TOO_BIG, IN_GUARD }

    /** 手を置く範囲（画面座標）: left, top, right, bottom。使わない時は null */
    fun guardRect(viewW: Float, viewH: Float): FloatArray? {
        if (!guardOn || viewW <= 0f || viewH <= 0f) return null
        val w = viewW * guardWidth.coerceIn(0f, 1f)
        val h = viewH * guardHeight.coerceIn(0f, 1f)
        if (w <= 0f || h <= 0f) return null
        return if (rightHanded) floatArrayOf(viewW - w, viewH - h, viewW, viewH)
        else floatArrayOf(0f, viewH - h, w, viewH)
    }

    /** 大きさだけの判定。touchMm が 0 以下（端末が大きさを報告しない）なら判定しない */
    fun tooBig(touchMm: Float): Boolean = sizeCheck && touchMm > 0f && touchMm > maxTouchMm

    /**
     * 新しく置かれたタッチを描画に使ってよいか。
     * @param realStylus 端末がペン（電磁誘導・アクティブペン）と認識している時は true。その時は大きさと範囲は見ない。
     */
    fun judgeDown(realStylus: Boolean, touchMm: Float, x: Float, y: Float, viewW: Float, viewH: Float): Verdict {
        if (realStylus) return Verdict.OK
        if (tooBig(touchMm)) return Verdict.TOO_BIG
        val g = guardRect(viewW, viewH)
        if (g != null && x >= g[0] && x <= g[2] && y >= g[1] && y <= g[3]) return Verdict.IN_GUARD
        return Verdict.OK
    }
}
