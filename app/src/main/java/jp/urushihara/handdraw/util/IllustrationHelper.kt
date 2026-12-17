package jp.urushihara.handdraw.util

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import jp.urushihara.handdraw.ink.InkRenderer
import android.graphics.Canvas
import android.graphics.Color
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.PAGE_H
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.Page
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「イラストにする」の入口。
 * アプリの中では絵を作らない（有料 API も使わない）。
 * 今のページを PNG に保存し、決まった質問文をコピーして、共有画面で Muse アプリへ渡せるようにするだけ。
 * Muse を選ぶ所と送信は本人が行う。
 */
object IllustrationHelper {
    const val PROMPT = "このフリーハンドの絵を、線の配置と色は変えずに、めっちゃ綺麗なイラストに変えてください。描かれていない物は足さないでください。"

    /** 長辺の最小ピクセル数 */
    const val MIN_LONG_SIDE = 1024
    private const val MAX_LONG_SIDE = 4096

    /**
     * 絵だけを書き出す。背景は白一色。罫線・方眼・手を置く範囲・ボタン・ページ番号は入れない。
     * 入れるのは手書きの線と色、綺麗に直した図形、貼った写真だけ。
     * 絵と写真のある範囲に少し余白を付けて切り取り、長辺が 1024px 以上になるように拡大する
     * （普通の書き出しより縮める事はしないので、線は細くならない）。
     */
    fun renderIllustration(page: Page, withTrace: Boolean = false): Bitmap {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (s in page.strokes) {
            if (s.size == 0) continue
            val bb = s.bounds(); val hw = s.width
            l = min(l, bb[0] - hw); t = min(t, bb[1] - hw); r = max(r, bb[2] + hw); b = max(b, bb[3] + hw)
        }
        for (bz in page.beziers) {
            val bb = bz.bounds() ?: continue
            l = min(l, bb[0]); t = min(t, bb[1]); r = max(r, bb[2]); b = max(b, bb[3])
        }
        val tr = if (withTrace) page.trace else null
        for (im in page.images + listOfNotNull(tr)) {
            l = min(l, im.x); t = min(t, im.y); r = max(r, im.x + im.w); b = max(b, im.y + im.h)
        }
        if (l > r || t > b) throw NothingToDrawException()
        // 紙の外は画面にも出ないので切る
        l = max(l, 0f); t = max(t, 0f); r = min(r, PAGE_W); b = min(b, PAGE_H)
        if (l >= r || t >= b) throw NothingToDrawException()
        // 余白：長辺の 6%（最低 16）
        val pad = max(16f, max(r - l, b - t) * 0.06f)
        l -= pad; t -= pad; r += pad; b += pad
        val w = r - l; val h = b - t
        val long = max(w, h)
        // 普通の書き出し（紙の幅 2000px）より小さくしない。長辺は 1024px 以上、大き過ぎる時は 4096px まで
        var scale = max(2000f / PAGE_W, MIN_LONG_SIDE / long)
        scale = min(scale, MAX_LONG_SIDE / long).coerceAtLeast(MIN_LONG_SIDE / long)
        val bw = (w * scale).roundToInt().coerceAtLeast(1)
        val bh = (h * scale).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.scale(scale, scale)
        c.translate(-l, -t)
        if (tr != null) InkRenderer.drawTrace(c, page)
        InkRenderer.drawImages(c, page.images)
        InkRenderer.drawBeziers(c, page.beziers)
        InkRenderer.drawStrokes(c, page.strokes)
        return bmp
    }

    class NothingToDrawException : Exception("このページには絵がありません。先に絵を描いてください。")

    /** 保存した PNG */
    class Saved(val uri: Uri, val where: String, val fileName: String)

    /**
     * 今のページの絵（手書き・直した図形・写真。背景は白）を PNG にして保存する。
     * Android 10 以降：内部ストレージの「Pictures/HandDraw」（写真アプリからも見える）。
     * Android 9 以前：アプリ専用の写真フォルダ（場所は画面に出す）。
     * 元のノートには何もしない。
     */
    fun savePng(ctx: Context, note: Note, index: Int, withTrace: Boolean = false): Saved {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.JAPAN).format(Date())
        val name = "HandDraw_${Exporter.safeName(note.title)}_p${index + 1}_$stamp.png"
        val bmp = renderIllustration(note.pages[index], withTrace)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rel = Environment.DIRECTORY_PICTURES + "/HandDraw"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, rel)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val cr = ctx.contentResolver
                val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("画像の保存先（Pictures/HandDraw）を作れませんでした")
                try {
                    cr.openOutputStream(uri, "w")!!.use { out ->
                        if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) error("PNG に変換できませんでした")
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    cr.update(uri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { cr.delete(uri, null, null) }
                    throw t
                }
                return Saved(uri, "内部ストレージ/Pictures/HandDraw/$name", name)
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "HandDraw").apply { mkdirs() }
                val f = File(dir, name)
                FileOutputStream(f).use { out ->
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) error("PNG に変換できませんでした")
                }
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                return Saved(uri, "内部ストレージ/Android/data/${ctx.packageName}/files/Pictures/HandDraw/$name", name)
            }
        } finally {
            bmp.recycle()
        }
    }

    /** 画像と質問文を渡す共有の Intent */
    fun shareIntent(saved: Saved): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, saved.uri)
        putExtra(Intent.EXTRA_TEXT, PROMPT)
        clipData = ClipData.newRawUri(saved.fileName, saved.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** 共有先に Muse アプリが出るか（アプリ名か部品名に "Muse" を含む物を探す） */
    fun museTargets(ctx: Context, intent: Intent): List<String> {
        val pm = ctx.packageManager
        val list = if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        return list.filter {
            val label = runCatching { it.loadLabel(pm).toString() }.getOrDefault("")
            val appLabel = runCatching { it.activityInfo.applicationInfo.loadLabel(pm).toString() }.getOrDefault("")
            label.contains("muse", true) || appLabel.contains("muse", true) ||
                it.activityInfo.packageName.contains("muse", true) || label.contains("ミューズ") || appLabel.contains("ミューズ")
        }.map { it.activityInfo.packageName }.distinct()
    }
}
