package jp.urushihara.handdraw.recog

import android.content.Context
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import jp.urushihara.handdraw.data.ImageStore
import jp.urushihara.handdraw.model.OcrLine
import jp.urushihara.handdraw.model.OcrPage
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 写真の文字を読み取る（v1.0.13）。Google ML Kit Text Recognition（日本語・縦書き対応）。
 * 端末の中だけで処理し、無料。写真や文字はどこへも送らない。
 * 行ごとに、元の写真の中の位置・大きさ・縦横・傾きを残す。
 */
object PhotoOcr {

    /** アプリにコピーした写真（files/images の name）を読み取る */
    suspend fun recognize(imageName: String): OcrPage {
        val bmp = ImageStore.bitmap(imageName)
            ?: throw IllegalStateException("取り込んだ写真を開けませんでした: $imageName")
        val client = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        try {
            val input = InputImage.fromBitmap(bmp, 0)
            // 初めての時は、端末が読み取りの部品を取るまで待つ（最大で約2分）
            var tries = 0
            val result = run {
                while (true) {
                    try { return@run client.process(input).await() }
                    catch (e: Exception) {
                        val m = (e.message ?: "").lowercase()
                        if (tries++ < 40 && (m.contains("download") || m.contains("waiting"))) kotlinx.coroutines.delay(3000)
                        else throw e
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                throw IllegalStateException()
            }
            val lines = ArrayList<OcrLine>()
            for (block in result.textBlocks) for (line in block.lines) {
                val t = line.text.trim()
                if (t.isEmpty()) continue
                val pts = line.cornerPoints
                val box = line.boundingBox
                lines.add(toLine(t, box?.let { floatArrayOf(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) },
                    pts?.takeIf { it.size == 4 }?.flatMap { listOf(it.x.toFloat(), it.y.toFloat()) }?.toFloatArray()) ?: continue)
            }
            return OcrPage(image = imageName, imgW = bmp.width, imgH = bmp.height, lines = readingOrder(lines))
        } finally {
            client.close()
        }
    }

    /**
     * 読む順に並べる。縦書きが多いページは、右の行から左へ（同じ列なら上から）。
     * 横書きのページは、上の行から下へ（同じ高さなら左から）。
     */
    fun readingOrder(lines: List<OcrLine>): List<OcrLine> {
        if (lines.size < 2) return lines
        val vertical = lines.count { it.vertical } * 2 > lines.size
        return if (vertical) lines.sortedWith(compareByDescending<OcrLine> { it.x + it.w }.thenBy { it.y })
        else {
            val unit = lines.map { it.h }.sorted()[lines.size / 2].coerceAtLeast(1f) * 0.5f
            lines.sortedWith(compareBy<OcrLine> { ((it.y + it.h / 2f) / unit).toInt() }.thenBy { it.x })
        }
    }

    /**
     * ML Kit の1行を、位置・大きさ・縦横・傾きにする。
     * box = [左, 上, 右, 下]（傾きを含んだ外側の四角）、corners = 4つの角 [x0,y0,...]（文字の向きの順）。
     */
    fun toLine(text: String, box: FloatArray?, corners: FloatArray?): OcrLine? {
        val n = text.codePointCount(0, text.length)
        if (box != null) {
            val bw = box[2] - box[0]; val bh = box[3] - box[1]
            // 縦長の行は縦書き（2文字以上）
            if (n >= 2 && bh > bw * 1.3f) return OcrLine(text, box[0], box[1], bw, bh, vertical = true)
        }
        if (corners != null) {
            val w = hypot(corners[2] - corners[0], corners[3] - corners[1])
            val h = hypot(corners[4] - corners[2], corners[5] - corners[3])
            val ang = Math.toDegrees(atan2((corners[3] - corners[1]).toDouble(), (corners[2] - corners[0]).toDouble())).toFloat()
            if (w > 0f && h > 0f && kotlin.math.abs(ang) <= 30f) {
                val cx = (corners[0] + corners[2] + corners[4] + corners[6]) / 4f
                val cy = (corners[1] + corners[3] + corners[5] + corners[7]) / 4f
                return OcrLine(text, cx - w / 2f, cy - h / 2f, w, h, vertical = false, angle = if (kotlin.math.abs(ang) < 0.7f) 0f else ang)
            }
        }
        if (box == null) return null
        return OcrLine(text, box[0], box[1], box[2] - box[0], box[3] - box[1])
    }

    private val json = Json { encodeDefaults = true; prettyPrint = true }

    /** 変換した文字を、写真とは別のファイルに保存する（.txt と .json）。保存したフォルダを返す */
    fun saveFiles(ctx: Context, noteTitle: String, ocr: OcrPage): File {
        val dir = (ctx.getExternalFilesDir("ocr") ?: File(ctx.filesDir, "ocr")).apply { mkdirs() }
        File(dir, "${ocr.id}.txt").writeText(ocr.fullText())
        File(dir, "${ocr.id}.json").writeText(json.encodeToString(OcrPage.serializer(), ocr))
        return dir
    }

    fun txtFile(ctx: Context, ocr: OcrPage): File =
        File(ctx.getExternalFilesDir("ocr") ?: File(ctx.filesDir, "ocr"), "${ocr.id}.txt")
}
