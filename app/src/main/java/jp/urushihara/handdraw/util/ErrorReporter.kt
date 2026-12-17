package jp.urushihara.handdraw.util

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import jp.urushihara.handdraw.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * エラーは要約せず、全文を画面に出す（全文コピーして Claude に渡す運用のため）。
 */
object ErrorReporter {
    /** 画面に出すエラー全文。null なら非表示 */
    val current = mutableStateOf<String?>(null)
    private val main = Handler(Looper.getMainLooper())

    fun header(): String {
        val time = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN).format(Date())
        return buildString {
            appendLine("HandDraw by Urushihara v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("端末: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("日時: $time")
        }
    }

    fun format(t: Throwable, what: String): String = buildString {
        append(header())
        appendLine("内容: $what")
        appendLine()
        append(Log.getStackTraceString(t).ifBlank { t.toString() })
    }

    fun report(t: Throwable, what: String) {
        val text = format(t, what)
        Log.e("HandDraw", text)
        main.post {
            val prev = current.value
            current.value = if (prev == null) text else prev + "\n\n========\n\n" + text
        }
    }

    fun clear() { current.value = null }
}

fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
}
