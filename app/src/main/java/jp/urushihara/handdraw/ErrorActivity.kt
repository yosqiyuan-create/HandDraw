package jp.urushihara.handdraw

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import jp.urushihara.handdraw.util.copyToClipboard
import java.io.File

/** 異常終了した時に、エラーの全文と「全文をコピー」を出す画面（別プロセスで動く） */
class ErrorActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = File(filesDir, HandDrawApp.CRASH_FILE)
        val text = if (file.exists()) file.readText() else "（エラー内容が見つかりませんでした）"
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.addView(TextView(this).apply {
            this.text = "エラーが起きました。下の「全文をコピー」を押して、そのまま Claude に貼り付けてください。"
            textSize = 18f
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            this.text = "全文をコピー"
            setOnClickListener {
                copyToClipboard(this@ErrorActivity, "HandDraw エラー", text)
                Toast.makeText(this@ErrorActivity, "エラーの全文をコピーしました", Toast.LENGTH_SHORT).show()
            }
        })
        row.addView(Button(this).apply {
            this.text = "アプリを開き直す"
            setOnClickListener {
                file.delete()
                startActivity(Intent(this@ErrorActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                finish()
            }
        })
        root.addView(row)
        val tv = TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
            textSize = 12f
        }
        root.addView(ScrollView(this).apply { addView(tv) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root, android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
}
