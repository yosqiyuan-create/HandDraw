package jp.urushihara.handdraw.recog

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.PenType
import jp.urushihara.handdraw.model.Stroke
import kotlinx.coroutines.tasks.await
import kotlin.math.max
import kotlin.math.min

/** 1行分の認識結果。candidates[0] が一番それらしい候補 */
class LineResult(val candidates: List<String>)

/**
 * Google ML Kit Digital Ink Recognition（日本語）。
 * 書いた筆の運び（ストローク）から認識する。端末内で処理し、無料。
 * 初回だけ日本語モデル（約20MB）をダウンロードする必要がある。それ以降はネットなしで動く。
 */
object HandwritingRecognizer {
    private val model: DigitalInkRecognitionModel by lazy {
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag("ja")
            ?: throw IllegalStateException("日本語の手書き認識モデルが見つかりません")
        DigitalInkRecognitionModel.builder(id).build()
    }
    private var recognizer: DigitalInkRecognizer? = null

    suspend fun isModelReady(): Boolean =
        RemoteModelManager.getInstance().isModelDownloaded(model).await()

    suspend fun downloadModel() {
        RemoteModelManager.getInstance()
            .download(model, DownloadConditions.Builder().build())
            .await()
    }

    suspend fun deleteModel() {
        RemoteModelManager.getInstance().deleteDownloadedModel(model).await()
        recognizer?.close(); recognizer = null
    }

    private fun client(): DigitalInkRecognizer =
        recognizer ?: DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
            .also { recognizer = it }

    /** 文字として認識する対象（蛍光ペンは文字ではないので外す） */
    fun textStrokes(strokes: List<Stroke>) = strokes.filter { it.pen != PenType.HIGHLIGHTER && !it.shape && it.size > 0 }

    /** ストロークを行ごとに分けて、行ごとに候補を出す */
    suspend fun recognize(strokes: List<Stroke>): List<LineResult> {
        val lines = splitLines(textStrokes(strokes))
        val out = ArrayList<LineResult>()
        var pre = ""
        for (line in lines) {
            val b = boundsOf(line)
            val ink = Ink.builder()
            for (s in line) {
                val sb = Ink.Stroke.builder()
                for (i in 0 until s.size) sb.addPoint(Ink.Point.create(s.xs[i], s.ys[i], s.t0 + s.dt[i]))
                ink.addStroke(sb.build())
            }
            val ctx = RecognitionContext.builder()
                .setPreContext(pre.takeLast(20))
                .setWritingArea(WritingArea(max(PAGE_W, b[2] - b[0]), max(40f, b[3] - b[1])))
                .build()
            val result = client().recognize(ink.build(), ctx).await()
            val cands = result.candidates.map { it.text }.filter { it.isNotBlank() }.distinct().take(8)
            if (cands.isNotEmpty()) {
                out.add(LineResult(cands))
                pre += cands[0]
            }
        }
        return out
    }

    private fun boundsOf(list: List<Stroke>): FloatArray {
        val r = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (s in list) {
            val b = s.bounds()
            r[0] = min(r[0], b[0]); r[1] = min(r[1], b[1]); r[2] = max(r[2], b[2]); r[3] = max(r[3], b[3])
        }
        return r
    }

    /**
     * 行分け：縦方向の位置が重なるストロークを同じ行にまとめる。
     * 行の中は書いた順のまま（ML Kit は書き順の情報も使うため）。
     */
    fun splitLines(strokes: List<Stroke>): List<List<Stroke>> {
        if (strokes.isEmpty()) return emptyList()
        data class Item(val idx: Int, val s: Stroke, val top: Float, val bottom: Float) {
            val cy get() = (top + bottom) / 2f
            val h get() = bottom - top
        }
        class Line(var top: Float, var bottom: Float, val items: MutableList<Item> = ArrayList())

        val items = strokes.mapIndexed { i, s -> val b = s.bounds(); Item(i, s, b[1], b[3]) }
        // 行の高さの目安（大きすぎる線＝絵や囲み線に引っ張られないよう中央値を使う）
        val heights = items.map { it.h }.sorted()
        val typical = max(12f, heights[heights.size / 2])

        val lines = ArrayList<Line>()
        for (item in items.sortedBy { x -> x.cy }) {
            var best: Line? = null
            var bestScore = 0f
            for (l in lines) {
                val overlap = min(l.bottom, item.bottom) - max(l.top, item.top)
                val minH = max(4f, min(l.bottom - l.top, item.h))
                val centerInside = item.cy >= l.top - typical * 0.15f && item.cy <= l.bottom + typical * 0.15f
                val score = if (overlap > 0) overlap / minH else 0f
                if ((score > 0.35f || centerInside) && (best == null || score > bestScore)) { best = l; bestScore = score }
            }
            if (best == null) {
                lines.add(Line(item.top, item.bottom, mutableListOf(item)))
            } else {
                best.items.add(item)
                // 背の高い線で行が広がりすぎないように、広げるのは目安の 1.6 倍まで
                val center = (best.top + best.bottom) / 2f
                best.top = max(min(best.top, item.top), center - typical * 1.6f)
                best.bottom = min(max(best.bottom, item.bottom), center + typical * 1.6f)
            }
        }
        // 書く順によっては、横棒（高さがほぼ 0）などが別の行に分かれてしまう（例：「大」の一画目）。
        // 縦の範囲が重なる行、または片方の中心がもう片方の範囲に入る行は、1つの行にまとめ直す。
        fun span(l: Line): FloatArray = floatArrayOf(l.items.minOf { it.top }, l.items.maxOf { it.bottom })
        var merged = true
        while (merged) {
            merged = false
            loop@ for (i in lines.indices) for (j in lines.indices) {
                if (i == j) continue
                val a = span(lines[i]); val b = span(lines[j])
                val ha = a[1] - a[0]; val hb = b[1] - b[0]
                val overlap = min(a[1], b[1]) - max(a[0], b[0])
                val cb = (b[0] + b[1]) / 2f
                val centerIn = cb >= a[0] && cb <= a[1] && ha >= hb
                val bigOverlap = overlap > 0 && overlap / max(4f, min(ha, hb)) > 0.5f
                if (centerIn || bigOverlap) {
                    lines[i].items.addAll(lines[j].items)
                    lines[i].top = min(a[0], b[0]); lines[i].bottom = max(a[1], b[1])
                    lines.removeAt(j)
                    merged = true
                    break@loop
                }
            }
        }
        return lines.sortedBy { span(it)[0] }.map { l -> l.items.sortedBy { it.idx }.map { it.s } }
    }
}
