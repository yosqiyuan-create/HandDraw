package jp.urushihara.handdraw.util

import android.content.Context
import android.content.SharedPreferences

/** 設定（端末ごと） */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var fingerDraws: Boolean
        get() = sp.getBoolean("fingerDraws", true)
        set(v) = sp.edit().putBoolean("fingerDraws", v).apply()

    var museUrl: String
        get() = sp.getString("museUrl", DEFAULT_MUSE_URL) ?: DEFAULT_MUSE_URL
        set(v) = sp.edit().putString("museUrl", v).apply()

    var defaultPaper: String
        get() = sp.getString("defaultPaper", "RULED") ?: "RULED"
        set(v) = sp.edit().putString("defaultPaper", v).apply()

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
    var guardOn: Boolean
        get() = sp.getBoolean("guardOn", true)
        set(v) = sp.edit().putBoolean("guardOn", v).apply()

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

    fun penColor(pen: String, def: Int): Int = sp.getInt("color_$pen", def)
    fun setPenColor(pen: String, c: Int) = sp.edit().putInt("color_$pen", c).apply()
    fun penLevel(pen: String): Int = sp.getInt("level_$pen", 1)
    fun setPenLevel(pen: String, l: Int) = sp.edit().putInt("level_$pen", l).apply()

    companion object {
        /** AI ボタンで開く Muse の場所（設定画面で変えられる） */
        const val DEFAULT_PALM_MM = 20f
        const val DEFAULT_MUSE_URL = "https://www.meta.ai/"
    }
}
