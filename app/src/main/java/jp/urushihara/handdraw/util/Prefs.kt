package jp.urushihara.handdraw.util

import android.content.Context
import android.content.SharedPreferences

/** 設定（端末ごと） */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var fingerDraws: Boolean
        get() = sp.getBoolean("fingerDraws", true)
        set(v) = sp.edit().putBoolean("fingerDraws", v).apply()

    /** AI ボタンで開く場所。以前の初期値（Meta AI）のままなら Claude にする */
    var museUrl: String
        get() = (sp.getString("museUrl", DEFAULT_MUSE_URL) ?: DEFAULT_MUSE_URL).let { if (it == OLD_DEFAULT_URL) DEFAULT_MUSE_URL else it }
        set(v) = sp.edit().putString("museUrl", v).apply()

    /** カラーホイールで選んだ色（新しい順、最大 8 色）。次回も上に並べる */
    var recentColors: List<Int>
        get() = (sp.getString("recentColors", "") ?: "").split(',').mapNotNull { it.toLongOrNull()?.toInt() }
        set(v) = sp.edit().putString("recentColors", v.distinct().take(8).joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() }).apply()

    fun addRecentColor(c: Int) { recentColors = listOf(c) + recentColors.filter { it != c } }

    var defaultPaper: String
        get() = sp.getString("defaultPaper", "RULED") ?: "RULED"
        set(v) = sp.edit().putString("defaultPaper", v).apply()

    /** 図形を綺麗に直す（初期値はオフ） */
    var shapeFix: Boolean
        get() = sp.getBoolean("shapeFix", false)
        set(v) = sp.edit().putBoolean("shapeFix", v).apply()

    var lastPen: String
        get() = sp.getString("lastPen", "FINE") ?: "FINE"
        set(v) = sp.edit().putString("lastPen", v).apply()

    // ---- 手のひら対策 ----
    /** 接触面積の大きいタッチは描かない */
    var palmSizeCheck: Boolean
        get() = sp.getBoolean("palmSizeCheck", true)
        set(v) = sp.edit().putBoolean("palmSizeCheck", v).apply()

    /** これより大きいタッチ（mm）は手のひらとして描かない */
    var palmMaxMm: Float
        get() = sp.getFloat("palmMaxMm2", DEFAULT_PALM_MM)
        set(v) = sp.edit().putFloat("palmMaxMm2", v).apply()

    /** 手を置く範囲を使う */
    /** 手を置く範囲の入り切り。覚えずに、アプリを開く度に「入」から始める（v1.0.12） */
    var guardOn: Boolean
        get() = sessionGuardOn
        set(v) { sessionGuardOn = v }

    /** true = 右手で書く */
    var rightHanded: Boolean
        get() = sp.getBoolean("rightHanded", true)
        set(v) = sp.edit().putBoolean("rightHanded", v).apply()

    /** 手を置く範囲の幅・高さ（%） */
    var guardWidthPct: Int
        get() = sp.getInt("guardWidthPct", 35)
        set(v) = sp.edit().putInt("guardWidthPct", v).apply()
    var guardHeightPct: Int
        get() = sp.getInt("guardHeightPct", 25)
        set(v) = sp.edit().putInt("guardHeightPct", v).apply()

    /** キャンバスの手のひら判定へ設定を写す */
    fun applyTo(f: jp.urushihara.handdraw.ink.PalmFilter) {
        f.sizeCheck = palmSizeCheck
        f.maxTouchMm = palmMaxMm
        f.guardOn = guardOn
        f.rightHanded = rightHanded
        f.guardWidth = guardWidthPct / 100f
        f.guardHeight = guardHeightPct / 100f
    }

    /** ベジェの塗りの色（最後に選んだ色を覚える） */
    var bezFill: Int
        get() = sp.getInt("bez_fill", 0xFF90CAF9.toInt())
        set(v) = sp.edit().putInt("bez_fill", v).apply()
    /** グラデーションの始まりと終わりの色 */
    var gradC1: Int
        get() = sp.getInt("grad_c1", 0xFFFFEB3B.toInt())
        set(v) = sp.edit().putInt("grad_c1", v).apply()
    var gradC2: Int
        get() = sp.getInt("grad_c2", 0xFFE53935.toInt())
        set(v) = sp.edit().putInt("grad_c2", v).apply()

    fun penColor(pen: String, def: Int): Int = sp.getInt("color_$pen", def)
    fun setPenColor(pen: String, c: Int) = sp.edit().putInt("color_$pen", c).apply()
    fun penLevel(pen: String): Int = sp.getInt("level_$pen", 1)
    fun setPenLevel(pen: String, l: Int) = sp.edit().putInt("level_$pen", l).apply()

    companion object {
        /** 手を置く範囲（このアプリを開いている間だけ覚える） */
        @Volatile var sessionGuardOn: Boolean = true
        /** AI ボタンで開く場所（設定画面で変えられる） */
        const val DEFAULT_PALM_MM = 20f
        const val DEFAULT_MUSE_URL = "https://claude.ai/new"
        const val OLD_DEFAULT_URL = "https://www.meta.ai/"
    }
}
