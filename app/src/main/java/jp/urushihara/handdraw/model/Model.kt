package jp.urushihara.handdraw.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** ページの論理サイズ（A4 比）。どの端末でも同じ座標系で保存し、表示時に画面へ合わせて伸縮する。 */
const val PAGE_W = 1000f
const val PAGE_H = 1414f

@Serializable
enum class PenType(val label: String) {
    FINE("細ペン"),
    MARKER("太ペン"),
    HIGHLIGHTER("蛍光ペン"),
    BRUSH("筆ペン");

    /** 太さの段階（ページ座標の単位） */
    val widths: List<Float>
        get() = when (this) {
            FINE -> listOf(1.6f, 2.4f, 3.4f, 4.8f)
            MARKER -> listOf(6f, 9f, 13f, 18f)
            HIGHLIGHTER -> listOf(14f, 20f, 28f, 38f)
            BRUSH -> listOf(3.5f, 5.5f, 8f, 11f)
        }
}

@Serializable
enum class PaperType(val label: String) { RULED("罫線"), GRID("方眼"), PLAIN("無地") }

/**
 * 1画分のストローク。座標はページ座標、時間は t0 からのミリ秒。
 * 手書き認識はこのストロークそのものを使う（画像 OCR ではない）。
 */
@Serializable
class Stroke(
    val pen: PenType,
    val color: Int,
    val width: Float,
    val t0: Long,
    val xs: FloatArray,
    val ys: FloatArray,
    val dt: IntArray,
    /** 「図形」で綺麗に直した線（文字の変換には使わない） */
    val shape: Boolean = false,
) {
    val size: Int get() = xs.size

    fun bounds(): FloatArray {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in xs.indices) {
            if (xs[i] < l) l = xs[i]; if (xs[i] > r) r = xs[i]
            if (ys[i] < t) t = ys[i]; if (ys[i] > b) b = ys[i]
        }
        return floatArrayOf(l, t, r, b)
    }

    /** i..j-1 の範囲を切り出した新しいストローク */
    fun slice(from: Int, to: Int): Stroke = Stroke(
        pen, color, width, t0,
        xs.copyOfRange(from, to), ys.copyOfRange(from, to), dt.copyOfRange(from, to), shape
    )
}

/**
 * ページに貼った写真。写真そのものはアプリの中（files/images/）にコピーして持つ。
 * 位置と大きさはページ座標（左上 x, y と幅 w, 高さ h）。
 */
@Serializable
class PageImage(
    val id: String = UUID.randomUUID().toString(),
    val file: String,
    var x: Float,
    var y: Float,
    var w: Float,
    var h: Float,
)

@Serializable
class Page(
    val id: String = UUID.randomUUID().toString(),
    var strokes: List<Stroke> = emptyList(),
    var paper: PaperType = PaperType.RULED,
    var bgColor: Int = 0xFFFFFFFF.toInt(),
    /** 「文章にする」で作ったテキスト（編集可）。検索の索引にもなる。 */
    var text: String = "",
    var updatedAt: Long = System.currentTimeMillis(),
    /** 貼った写真（下から順に重ねる） */
    var images: List<PageImage> = emptyList(),
    /** 下絵の写真（v1.0.8）。紙の上に薄く出し、その上から描く。ファイルは files/images に保存 */
    var trace: PageImage? = null,
    /** 下絵の濃さ（0.05〜0.9） */
    var traceAlpha: Float = 0.35f,
    /** 下絵を表示するか */
    var traceVisible: Boolean = true,
    /** 下絵を固定したか（固定したら動かない） */
    var traceLocked: Boolean = false,
    /** ベジェ曲線（v1.0.9）。手書きの線の下、写真の上に描く */
    var beziers: List<BezierPath> = emptyList(),
    /** 写真の文字を読み取ったページ（v1.0.13）。元の写真と、同じ形に並べた文字を持つ */
    var ocr: OcrPage? = null,
)

/**
 * 写真から読み取った文字の1行（v1.0.13）。位置と大きさは元の写真のピクセルで持つ。
 * vertical は縦書きの行（上から下へ1文字ずつ並べる）。
 */
@Serializable
data class OcrLine(
    val text: String,
    val x: Float, val y: Float, val w: Float, val h: Float,
    val vertical: Boolean = false,
    /** 行の傾き（度）。少し斜めに写った写真でも、同じ傾きで出す */
    val angle: Float = 0f,
)

/**
 * 写真の文字のページ（v1.0.13）。
 * image は元の写真のコピー（files/images。選んだ元の写真は書き換えない）。
 * 変換した文字は別ファイル（files/ocr/<id>.txt と .json）にも保存する。
 * view: 0 = 文字のページ, 1 = 元の写真, 2 = 写真に文字を重ねる
 */
@Serializable
data class OcrPage(
    val id: String = UUID.randomUUID().toString(),
    val image: String,
    val imgW: Int,
    val imgH: Int,
    val lines: List<OcrLine> = emptyList(),
    val view: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    /** コピー用の文字（読み取った順、行ごとに改行） */
    fun fullText(): String = lines.joinToString("\n") { it.text }

    /** 写真を紙（pw × ph）の中に、縦横比を保って一番大きく置いた時の [倍率, 左, 上] */
    fun fit(pw: Float, ph: Float): FloatArray {
        val k = minOf(pw / imgW.coerceAtLeast(1), ph / imgH.coerceAtLeast(1))
        return floatArrayOf(k, (pw - imgW * k) / 2f, (ph - imgH * k) / 2f)
    }
}

@Serializable
class Note(
    val id: String = UUID.randomUUID().toString(),
    var title: String,
    val createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var pages: List<Page> = listOf(Page()),
)

/** 書き出し・読み込み用の JSON の外側 */
@Serializable
class ExportFile(
    val format: String = "handdraw",
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val appVersion: String = "",
    val notes: List<Note>,
    /** 写真の中身（ファイル名 → base64）。別のタブレットでも写真が出るように一緒に入れる */
    val images: Map<String, String> = emptyMap(),
)

/** 背景色の選択肢 */
val PAPER_COLORS = listOf(
    0xFFFFFFFF.toInt(), // 白
    0xFFFAF6EA.toInt(), // クリーム
    0xFFF1F1F1.toInt(), // 薄いグレー
    0xFFEAF3FB.toInt(), // 薄い青
    0xFFEEF7EC.toInt(), // 薄い緑
    0xFF2B2B2B.toInt(), // 黒板風
)

/** ペンの色の選択肢 */
val INK_COLORS = listOf(
    0xFF1A1A1A.toInt(), // 黒
    0xFF1A4FD6.toInt(), // 青
    0xFFD62A2A.toInt(), // 赤
    0xFF1E8C3A.toInt(), // 緑
    0xFF8A4FD6.toInt(), // 紫
    0xFFE08A00.toInt(), // オレンジ
    0xFF7A7A7A.toInt(), // グレー
    0xFFFFFFFF.toInt(), // 白
)

val HIGHLIGHT_COLORS = listOf(
    0xFFFFE600.toInt(), // 黄
    0xFF7CFC7C.toInt(), // 緑
    0xFF7FD8FF.toInt(), // 水色
    0xFFFF9EC8.toInt(), // ピンク
    0xFFFFB347.toInt(), // オレンジ
)
