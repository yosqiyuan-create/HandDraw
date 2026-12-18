package jp.urushihara.handdraw

import jp.urushihara.handdraw.ink.ShapeFixer
import jp.urushihara.handdraw.model.ExportFile
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PageImage
import jp.urushihara.handdraw.model.PenType
import jp.urushihara.handdraw.model.Stroke
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class ShapeTest {
    private val rnd = Random(1)
    private fun st(pts: List<Pair<Float, Float>>) = Stroke(PenType.FINE, 0, 2f, 0L,
        pts.map { it.first }.toFloatArray(), pts.map { it.second }.toFloatArray(), IntArray(pts.size) { it * 10 })
    private fun jitter(v: Float) = v + (rnd.nextFloat() - 0.5f) * 4f
    private fun poly(vararg c: Pair<Float, Float>, step: Int = 20): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        for (i in 0 until c.size - 1) for (k in 0 until step) {
            val t = k / step.toFloat()
            out.add(jitter(c[i].first + (c[i + 1].first - c[i].first) * t) to jitter(c[i].second + (c[i + 1].second - c[i].second) * t))
        }
        out.add(c.last()); return out
    }

    @Test fun circle() {
        val pts = (0..80).map { val a = it / 80.0 * 2 * Math.PI * 1.02; jitter((300 + 100 * cos(a)).toFloat()) to jitter((300 + 100 * sin(a)).toFloat()) }
        val r = ShapeFixer.fix(st(pts), null)!!
        assertEquals(ShapeFixer.Kind.CIRCLE, r.kind)
        assertTrue(r.strokes.all { it.shape })
    }

    @Test fun rect() {
        val r = ShapeFixer.fix(st(poly(100f to 100f, 400f to 100f, 400f to 300f, 100f to 300f, 102f to 104f)), null)!!
        assertEquals(ShapeFixer.Kind.RECT, r.kind)
        assertEquals(5, r.strokes[0].size)
    }

    @Test fun line() {
        val r = ShapeFixer.fix(st(poly(100f to 100f, 400f to 104f)), null)!!
        assertEquals(ShapeFixer.Kind.LINE, r.kind)
        assertEquals(r.strokes[0].ys[0], r.strokes[0].ys[1]) // ほぼ水平はまっすぐに
    }

    @Test fun arrowOneStroke() {
        val r = ShapeFixer.fix(st(poly(100f to 300f, 400f to 300f, 360f to 270f, 400f to 300f, 360f to 330f, step = 15)), null)!!
        assertEquals(ShapeFixer.Kind.ARROW, r.kind)
        assertEquals(2, r.strokes.size)
    }

    @Test fun arrowHeadAfterLine() {
        val line = ShapeFixer.fix(st(poly(100f to 300f, 400f to 300f)), null)!!.strokes[0]
        val r = ShapeFixer.fix(st(poly(370f to 275f, 400f to 300f, 370f to 325f, step = 8)), line)!!
        assertEquals(ShapeFixer.Kind.ARROW, r.kind)
        assertTrue(r.removePrevious)
    }

    @Test fun letterIsNotShape() {
        // 「し」のような字
        assertNull(ShapeFixer.fix(st(poly(100f to 100f, 100f to 250f, 130f to 290f, 180f to 280f, 210f to 240f)), null))
    }

    @Test fun jsonWithImagesAndOldFormat() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val n = Note(title = "写真", pages = listOf(Page(images = listOf(PageImage(file = "a.jpg", x = 1f, y = 2f, w = 3f, h = 4f)))))
        val text = json.encodeToString(ExportFile.serializer(), ExportFile(notes = listOf(n), images = mapOf("a.jpg" to "AAAA")))
        val back = json.decodeFromString(ExportFile.serializer(), text)
        assertEquals("a.jpg", back.notes[0].pages[0].images[0].file)
        assertEquals("AAAA", back.images["a.jpg"])
        // 前の版の JSON（images も shape も無い）も読める
        val old = """{"format":"handdraw","version":1,"notes":[{"id":"x","title":"t","pages":[{"strokes":[{"pen":"FINE","color":0,"width":2.0,"t0":0,"xs":[1.0],"ys":[1.0],"dt":[0]}]}]}]}"""
        val o = json.decodeFromString(ExportFile.serializer(), old)
        assertEquals(0, o.notes[0].pages[0].images.size)
        assertEquals(false, o.notes[0].pages[0].strokes[0].shape)
    }

    @Test fun traceJsonAndOldFormat() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val pg = Page(trace = PageImage(file = "t.jpg", x = 0f, y = 0f, w = 100f, h = 50f), traceAlpha = 0.5f, traceVisible = false, traceLocked = true)
        val n = Note(title = "下絵", pages = listOf(pg))
        val back = json.decodeFromString(ExportFile.serializer(), json.encodeToString(ExportFile.serializer(), ExportFile(notes = listOf(n))))
        val b = back.notes[0].pages[0]
        assertEquals("t.jpg", b.trace!!.file)
        assertEquals(0.5f, b.traceAlpha)
        assertEquals(false, b.traceVisible)
        assertEquals(true, b.traceLocked)
        // 下絵のファイルも「使っている写真」に入る（掃除で消されない・JSON に入る）
        assertTrue(jp.urushihara.handdraw.data.NoteRepository.usedImages(listOf(n)).contains("t.jpg"))
        // 前の版の JSON（trace が無い）も読める
        val old = """{"notes":[{"id":"x","title":"t","pages":[{"strokes":[]}]}]}"""
        val o = json.decodeFromString(ExportFile.serializer(), old).notes[0].pages[0]
        assertEquals(null, o.trace)
        assertEquals(true, o.traceVisible)
    }

    @Test fun bezierSaveAndGeometry() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val bz = jp.urushihara.handdraw.model.BezierPath(
            nodes = listOf(
                jp.urushihara.handdraw.model.BezierNode(100f, 100f, 150f, 50f),
                jp.urushihara.handdraw.model.BezierNode(300f, 100f, 350f, 150f),
                jp.urushihara.handdraw.model.BezierNode(200f, 300f),
            ),
            color = 0xFFFF0000.toInt(), width = 4f, closed = true, fill = 0xFF00FF00.toInt(),
        )
        val n = Note(title = "ベジェ", pages = listOf(Page(beziers = listOf(bz))))
        val back = json.decodeFromString(ExportFile.serializer(), json.encodeToString(ExportFile.serializer(), ExportFile(notes = listOf(n))))
        // 点と取っ手の位置・色・塗り・閉じたかがそのまま戻る
        assertEquals(bz, back.notes[0].pages[0].beziers[0])
        // 閉じた形は 3 区間、取っ手の反対側は点を中心に反転
        assertEquals(3, bz.segments().size)
        assertEquals(50f, bz.nodes[0].inX)
        // 曲線の上の点に当たる・遠い所には当たらない
        assertTrue(bz.hits(100f, 100f, 2f))
        assertTrue(!bz.hits(700f, 700f, 2f))
        val b = bz.bounds()!!
        assertTrue(b[0] < 100f && b[2] > 300f)
        // 前の版の JSON（beziers が無い）も読める
        val old = """{"notes":[{"id":"x","title":"t","pages":[{"strokes":[]}]}]}"""
        assertEquals(0, json.decodeFromString(ExportFile.serializer(), old).notes[0].pages[0].beziers.size)
    }

    @Test fun bezierGradientSaveAndMove() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val base = jp.urushihara.handdraw.model.BezierPath(
            nodes = listOf(
                jp.urushihara.handdraw.model.BezierNode(100f, 100f),
                jp.urushihara.handdraw.model.BezierNode(300f, 100f),
                jp.urushihara.handdraw.model.BezierNode(300f, 300f),
            ), width = 0f, closed = true,
        )
        val g = base.defaultGradient(1, 2, 2)!!
        // 斜め：左上から右下へ
        assertEquals(100f, g.x1); assertEquals(100f, g.y1); assertEquals(300f, g.x2); assertEquals(300f, g.y2)
        val bz = base.copy(gradient = g.copy(x2 = 250f, y2 = 120f))
        val n = Note(title = "グラデ", pages = listOf(Page(beziers = listOf(bz))))
        val back = json.decodeFromString(ExportFile.serializer(), json.encodeToString(ExportFile.serializer(), ExportFile(notes = listOf(n))))
        assertEquals(bz, back.notes[0].pages[0].beziers[0])
        // 形ごと動かすと、点もグラデーションの印も一緒に動く
        val m = bz.translate(10f, 20f)
        assertEquals(110f, m.nodes[0].x); assertEquals(120f, m.nodes[0].y)
        assertEquals(260f, m.gradient!!.x2); assertEquals(140f, m.gradient!!.y2)
        // 前の版の曲線（gradient が無い）も読める
        val old = """{"notes":[{"id":"x","title":"t","pages":[{"beziers":[{"nodes":[{"x":1,"y":2}],"closed":true,"fill":5}]}]}]}"""
        val ob = json.decodeFromString(ExportFile.serializer(), old).notes[0].pages[0].beziers[0]
        assertEquals(null, ob.gradient); assertEquals(5, ob.fill)
    }

    @Test fun ocrLineAndSave() {
        // 縦長の行は縦書き
        val v = jp.urushihara.handdraw.recog.PhotoOcr.toLine("吾輩は猫", floatArrayOf(100f, 50f, 160f, 300f), null)!!
        assertTrue(v.vertical); assertEquals(60f, v.w); assertEquals(250f, v.h)
        // 横長の行は横書き。4つの角から幅・高さ・傾きを取る
        val h = jp.urushihara.handdraw.recog.PhotoOcr.toLine("春の訪れ", floatArrayOf(0f, 0f, 400f, 60f),
            floatArrayOf(10f, 10f, 390f, 10f, 390f, 60f, 10f, 60f))!!
        assertTrue(!h.vertical); assertEquals(380f, h.w); assertEquals(50f, h.h); assertEquals(0f, h.angle)
        // 1文字だけの行（ページ番号など）は横書き扱い
        assertTrue(!jp.urushihara.handdraw.recog.PhotoOcr.toLine("3", floatArrayOf(0f, 0f, 10f, 40f), null)!!.vertical)
        // 縦書きのページは右の列から読む
        val cols = listOf(v.copy(text = "左", x = 10f), v.copy(text = "右", x = 300f), v.copy(text = "中", x = 150f))
        assertEquals(listOf("右", "中", "左"), jp.urushihara.handdraw.recog.PhotoOcr.readingOrder(cols).map { it.text })
        // 保存して読み戻せる・前の版のページ（ocr なし）も読める
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val o = jp.urushihara.handdraw.model.OcrPage(image = "a.jpg", imgW = 1240, imgH = 1754, lines = listOf(v, h))
        val n = Note(title = "OCR", pages = listOf(Page(ocr = o)))
        val back = json.decodeFromString(ExportFile.serializer(), json.encodeToString(ExportFile.serializer(), ExportFile(notes = listOf(n))))
        assertEquals(o, back.notes[0].pages[0].ocr)
        assertEquals("吾輩は猫\n春の訪れ", o.fullText())
        val old = """{"notes":[{"id":"x","title":"t","pages":[{"strokes":[]}]}]}"""
        assertEquals(null, json.decodeFromString(ExportFile.serializer(), old).notes[0].pages[0].ocr)
        // 写真は紙の中に縦横比を保って入る
        val f = o.fit(1000f, 1414f)
        assertTrue(1240 * f[0] <= 1000.5f && 1754 * f[0] <= 1414.5f)
        // 写真の取り込み元は消しても良いように、使っている写真に入る
        assertTrue(jp.urushihara.handdraw.data.NoteRepository.usedImages(listOf(n)).contains("a.jpg"))
    }
}
