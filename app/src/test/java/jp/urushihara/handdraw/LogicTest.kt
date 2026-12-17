package jp.urushihara.handdraw

import jp.urushihara.handdraw.ink.PalmFilter
import jp.urushihara.handdraw.model.ExportFile
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PenType
import jp.urushihara.handdraw.model.Stroke
import jp.urushihara.handdraw.recog.HandwritingRecognizer
import jp.urushihara.handdraw.util.Updater
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private fun stroke(x0: Float, y0: Float, x1: Float, y1: Float) =
        Stroke(PenType.FINE, 0, 2f, 0L, floatArrayOf(x0, x1), floatArrayOf(y0, y1), intArrayOf(0, 10))

    @Test fun versionIs1013() {
        assertEquals("1.0.13", BuildConfig.VERSION_NAME)
        assertEquals(14, BuildConfig.VERSION_CODE)
    }

    @Test fun palmSize() {
        val f = PalmFilter().apply { maxTouchMm = 15f; guardOn = false }
        assertEquals(PalmFilter.Verdict.OK, f.judgeDown(false, 6f, 10f, 10f, 1000f, 1600f))
        assertEquals(PalmFilter.Verdict.TOO_BIG, f.judgeDown(false, 25f, 10f, 10f, 1000f, 1600f))
        // 大きさを報告しない端末（0）は大きさで弾かない
        assertEquals(PalmFilter.Verdict.OK, f.judgeDown(false, 0f, 10f, 10f, 1000f, 1600f))
        // アクティブペンは常に OK
        assertEquals(PalmFilter.Verdict.OK, f.judgeDown(true, 25f, 10f, 10f, 1000f, 1600f))
        f.sizeCheck = false
        assertEquals(PalmFilter.Verdict.OK, f.judgeDown(false, 25f, 10f, 10f, 1000f, 1600f))
    }

    @Test fun palmGuardRightAndLeft() {
        val f = PalmFilter().apply { guardOn = true; rightHanded = true; guardWidth = 0.3f; guardHeight = 0.25f }
        assertArrayEquals(floatArrayOf(700f, 1200f, 1000f, 1600f), f.guardRect(1000f, 1600f), 0.01f)
        assertEquals(PalmFilter.Verdict.IN_GUARD, f.judgeDown(false, 6f, 900f, 1500f, 1000f, 1600f))
        assertEquals(PalmFilter.Verdict.OK, f.judgeDown(false, 6f, 100f, 1500f, 1000f, 1600f))
        f.rightHanded = false
        assertEquals(PalmFilter.Verdict.IN_GUARD, f.judgeDown(false, 6f, 100f, 1500f, 1000f, 1600f))
        assertEquals(PalmFilter.Verdict.OK, f.judgeDown(false, 6f, 900f, 1500f, 1000f, 1600f))
        f.guardOn = false
        assertNull(f.guardRect(1000f, 1600f))
    }

    @Test fun jsonRoundTrip() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val n = Note(title = "会議メモ", pages = listOf(
            Page(strokes = listOf(stroke(1f, 2f, 30f, 40f)), text = "こんにちは"),
            Page(),
        ))
        val text = json.encodeToString(ExportFile.serializer(), ExportFile(appVersion = "1.0.1", notes = listOf(n)))
        val back = json.decodeFromString(ExportFile.serializer(), text)
        assertEquals(1, back.notes.size)
        val b = back.notes[0]
        assertEquals(n.id, b.id); assertEquals("会議メモ", b.title); assertEquals(2, b.pages.size)
        assertEquals("こんにちは", b.pages[0].text)
        assertArrayEquals(floatArrayOf(1f, 30f), b.pages[0].strokes[0].xs, 0f)
    }

    @Test fun splitLines() {
        val a1 = stroke(0f, 100f, 20f, 130f); val a2 = stroke(30f, 100f, 50f, 128f)
        val b1 = stroke(0f, 200f, 20f, 230f)
        val lines = HandwritingRecognizer.splitLines(listOf(b1, a1, a2))
        assertEquals(2, lines.size)
        assertEquals(listOf(a1, a2), lines[0])
        assertEquals(listOf(b1), lines[1])
    }

    @Test fun splitLinesKeepsHorizontalStrokeInLine() {
        // 「大」：横棒（高さ 0）→ 縦の払い → 右払い。下にもう1行。
        val h = stroke(10f, 110f, 190f, 110f)
        val v = stroke(100f, 60f, 20f, 200f)
        val r = stroke(105f, 120f, 195f, 195f)
        val below = stroke(10f, 300f, 60f, 340f)
        val lines = HandwritingRecognizer.splitLines(listOf(h, v, r, below))
        assertEquals(2, lines.size)
        assertEquals(listOf(h, v, r), lines[0])
        assertEquals(listOf(below), lines[1])
    }

    @Test fun versionCompare() {
        assertTrue(Updater.isNewer("1.0.2", "1.0.1"))
        assertTrue(Updater.isNewer("1.0.10", "1.0.9"))
        assertTrue(Updater.isNewer("1.0.12", "1.0.11"))
        assertTrue(Updater.isNewer("1.0.13", "1.0.12"))
        assertTrue(Updater.isNewer("1.1", "1.0.1"))
        assertFalse(Updater.isNewer("1.0.1", "1.0.1"))
        assertFalse(Updater.isNewer("1.0", "1.0.1"))
    }
}
