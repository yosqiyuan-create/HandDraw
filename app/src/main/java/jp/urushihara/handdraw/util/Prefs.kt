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

    fun penColor(pen: String, def: Int): Int = sp.getInt("color_$pen", def)
    fun setPenColor(pen: String, c: Int) = sp.edit().putInt("color_$pen", c).apply()
    fun penLevel(pen: String): Int = sp.getInt("level_$pen", 1)
    fun setPenLevel(pen: String, l: Int) = sp.edit().putInt("level_$pen", l).apply()

    companion object {
        /** AI ボタンで開く Muse の場所（設定画面で変えられる） */
        const val DEFAULT_MUSE_URL = "https://www.meta.ai/"
    }
}
