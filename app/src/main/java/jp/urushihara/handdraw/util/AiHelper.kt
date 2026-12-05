package jp.urushihara.handdraw.util

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * AI ボタン：アプリの中から AI は呼ばない。
 * 質問文を組み立ててクリップボードにコピーし、ブラウザで Muse を開くところまで。
 * 貼り付けと送信は本人が行う。
 */
object AiHelper {
    enum class Kind(val label: String, val ask: String) {
        SUMMARY("要約する", "この内容を要約して、要点を箇条書きにしてください。"),
        CLEAN("誤字を直して清書する", "手書き認識の誤りを文脈から直して、読みやすい文章に清書してください。意味は変えないでください。"),
        TODO("やる事を抜き出す", "この内容から、やる事（ToDo）と期限があれば抜き出して一覧にしてください。"),
        FREE("自由に質問する（文章だけ渡す）", ""),
    }

    fun buildPrompt(kind: Kind, noteTitle: String, pageNo: Int, text: String): String = buildString {
        appendLine("以下は、手書きノート「$noteTitle」の $pageNo ページ目を文字にしたものです。")
        appendLine("（手書き文字の自動認識なので、誤字が混ざっているかもしれません。）")
        if (kind.ask.isNotEmpty()) appendLine(kind.ask)
        appendLine()
        appendLine("---")
        appendLine(text.trim())
        appendLine("---")
        if (kind == Kind.FREE) { appendLine(); append("質問：") }
    }

    fun copyAndOpen(ctx: Context, prompt: String, url: String) {
        copyToClipboard(ctx, "HandDraw → Muse", prompt)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}
