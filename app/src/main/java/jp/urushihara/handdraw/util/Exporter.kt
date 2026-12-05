package jp.urushihara.handdraw.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import jp.urushihara.handdraw.ink.InkRenderer
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.PAGE_H
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.Page
import java.io.File
import java.io.FileOutputStream

/** 画像・PDF・テキストにして他のアプリへ渡す */
object Exporter {

    private fun shareDir(ctx: Context): File = File(ctx.cacheDir, "share").apply {
        mkdirs()
        // 古い共有ファイルは片付ける
        listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L }?.forEach { it.delete() }
    }

    fun safeName(s: String): String = s.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40).ifBlank { "note" }

    fun pagePng(ctx: Context, note: Note, index: Int): File {
        val bmp = InkRenderer.renderBitmap(note.pages[index], 2000)
        val f = File(shareDir(ctx), "${safeName(note.title)}_p${index + 1}.png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return f
    }

    /** PDF は線をそのまま（ベクターで）描くので、拡大しても粗くならない。A4 サイズ。 */
    fun pdf(ctx: Context, note: Note, pages: List<Page>, name: String): File {
        val doc = PdfDocument()
        val w = 595; val h = 842
        pages.forEachIndexed { i, p ->
            val info = PdfDocument.PageInfo.Builder(w, h, i + 1).create()
            val pg = doc.startPage(info)
            pg.canvas.scale(w / PAGE_W, h / PAGE_H)
            InkRenderer.drawPage(pg.canvas, p)
            doc.finishPage(pg)
        }
        val f = File(shareDir(ctx), "$name.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    fun shareFile(ctx: Context, f: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, title))
    }

    fun shareText(ctx: Context, text: String, title: String) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, title)
        }
        ctx.startActivity(Intent.createChooser(i, title))
    }
}
