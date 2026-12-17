package jp.urushihara.handdraw.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.LruCache
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 貼った写真の置き場所（アプリ専用領域 files/images/）。
 * 選んだ写真は場所（URI）ではなく中身をコピーして持つので、元の写真を消しても、
 * 再起動しても、別のタブレットへ JSON で移しても出る。
 */
object ImageStore {
    /** 保存する写真の長い辺の最大（ピクセル）。大きすぎる写真はここまで縮めて保存する */
    const val MAX_SIDE = 2400

    private lateinit var dir: File
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "images").apply { mkdirs() }
    }

    fun file(name: String) = File(dir, name)
    fun exists(name: String) = name.isNotBlank() && file(name).exists()

    class Imported(val file: String, val width: Int, val height: Int)

    /** 写真を読み込み、向きを直し、縮めてアプリの中へ JPEG で保存する */
    fun importFrom(ctx: Context, uri: Uri): Imported {
        val src: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
                val w = info.size.width; val h = info.size.height
                val big = max(w, h)
                if (big > MAX_SIDE) {
                    val f = MAX_SIDE.toFloat() / big
                    d.setTargetSize((w * f).roundToInt().coerceAtLeast(1), (h * f).roundToInt().coerceAtLeast(1))
                }
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
            val bmp = ctx.contentResolver.openInputStream(uri)!!.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw IllegalStateException("写真を読み込めませんでした: $uri")
            val rot = try {
                ctx.contentResolver.openInputStream(uri)!!.use {
                    when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                }
            } catch (_: Throwable) { 0f }
            var b = bmp
            if (rot != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot) }, true)
            val big = max(b.width, b.height)
            if (big > MAX_SIDE) {
                val f = MAX_SIDE.toFloat() / big
                b = Bitmap.createScaledBitmap(b, (b.width * f).roundToInt(), (b.height * f).roundToInt(), true)
            }
            b
        }
        val name = UUID.randomUUID().toString() + ".jpg"
        val tmp = File(dir, "$name.tmp")
        tmp.outputStream().use { src.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (!tmp.renameTo(file(name))) throw IllegalStateException("写真の保存に失敗しました: $name")
        val out = Imported(name, src.width, src.height)
        cache.put(name, src)
        return out
    }

    /** 表示用の写真。無ければ null（ファイルが無い時は描画側で枠だけ出す） */
    fun bitmap(name: String): Bitmap? {
        cache.get(name)?.let { return it }
        val f = file(name)
        if (!f.exists()) return null
        val b = BitmapFactory.decodeFile(f.path) ?: return null
        cache.put(name, b)
        return b
    }

    fun toBase64(name: String): String? {
        val f = file(name)
        return if (f.exists()) Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) else null
    }

    /** JSON から読み込んだ写真を書き込む。同じ名前の写真があればそのまま使う */
    fun writeBase64(name: String, data: String) {
        if (!name.matches(Regex("[A-Za-z0-9._-]+"))) throw IllegalArgumentException("写真の名前が正しくありません: $name")
        val f = file(name)
        if (f.exists()) return
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(Base64.decode(data, Base64.DEFAULT))
        tmp.renameTo(f)
    }

    /** どのノートからも使われていない写真を片付ける（起動時） */
    fun cleanUp(used: Set<String>) {
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".tmp") || (f.name !in used && System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L)) f.delete()
        }
    }
}
