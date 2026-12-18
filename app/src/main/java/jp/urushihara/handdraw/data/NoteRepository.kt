package jp.urushihara.handdraw.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import jp.urushihara.handdraw.BuildConfig
import jp.urushihara.handdraw.model.ExportFile
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PageImage
import jp.urushihara.handdraw.util.ErrorReporter
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class SearchHit(val note: Note, val pageIndex: Int, val snippet: String, val inTitle: Boolean)

/**
 * ノートの保存場所。1ノート = 1つの JSON ファイル（アプリ専用領域 files/notes/）。
 * 書いたら少し待ってから自動で保存する。アプリを上書き更新しても、このフォルダは消えない。
 */
object NoteRepository {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private lateinit var dir: File
    private val notes = LinkedHashMap<String, Note>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pending = HashSet<String>()
    private val flushRunnable = Runnable { flush() }

    /** 変更のたびに増える。画面の再描画のきっかけに使う */
    var revision by mutableLongStateOf(0L)
        private set

    fun init(ctx: Context) {
        ImageStore.init(ctx)
        dir = File(ctx.filesDir, "notes").apply { mkdirs() }
        notes.clear()
        dir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            try {
                val n = json.decodeFromString(Note.serializer(), f.readText())
                notes[n.id] = n
            } catch (t: Throwable) {
                // 壊れたファイルは消さずに別名で残す
                f.renameTo(File(f.path + ".broken-" + System.currentTimeMillis()))
                ErrorReporter.report(t, "ノートファイルの読み込みに失敗しました: ${f.name}\n（ファイルは .broken を付けて残してあります）")
            }
        }
        // ノートを消した後などに残った写真を片付ける（1日以上前のものだけ）
        try { ImageStore.cleanUp(usedImages(notes.values)) } catch (_: Throwable) {}
    }

    fun usedImages(list: Collection<Note>): Set<String> =
        list.flatMap { n -> n.pages.flatMap { p -> p.images.map { it.file } + listOfNotNull(p.trace?.file, p.ocr?.image) } }.toSet()

    fun all(): List<Note> = notes.values.sortedByDescending { it.updatedAt }

    fun get(id: String): Note? = notes[id]

    fun create(title: String): Note {
        val n = Note(title = title)
        notes[n.id] = n
        touch(n)
        return n
    }

    fun delete(id: String) {
        notes.remove(id)
        pending.remove(id)
        revision++
        io.execute { File(dir, "$id.json").delete() }
    }

    /** 変更を記録して、少し後に保存する */
    fun touch(note: Note, page: Page? = null) {
        val now = System.currentTimeMillis()
        note.updatedAt = now
        page?.updatedAt = now
        revision++
        pending.add(note.id)
        main.removeCallbacks(flushRunnable)
        main.postDelayed(flushRunnable, 600)
    }

    /** 保存待ちを今すぐ書き込む（画面を離れる時やアプリが裏に回る時） */
    fun flush() {
        main.removeCallbacks(flushRunnable)
        val targets = pending.mapNotNull { notes[it] }
        pending.clear()
        if (targets.isEmpty()) return
        // 書き込みは別スレッド。ストロークのリストは差し替え式なので、そのまま渡して良い
        val snapshot = targets.map { n ->
            Note(n.id, n.title, n.createdAt, n.updatedAt, n.pages.map { p ->
                Page(p.id, p.strokes, p.paper, p.bgColor, p.text, p.updatedAt,
                    p.images.map { PageImage(it.id, it.file, it.x, it.y, it.w, it.h) },
                    p.trace?.let { PageImage(it.id, it.file, it.x, it.y, it.w, it.h) }, p.traceAlpha, p.traceVisible, p.traceLocked, p.beziers, p.ocr)
            })
        }
        io.execute {
            for (n in snapshot) {
                try {
                    val tmp = File(dir, "${n.id}.json.tmp")
                    tmp.writeText(json.encodeToString(Note.serializer(), n))
                    val dst = File(dir, "${n.id}.json")
                    if (!tmp.renameTo(dst)) {
                        dst.delete(); tmp.renameTo(dst)
                    }
                } catch (t: Throwable) {
                    ErrorReporter.report(t, "ノートの保存に失敗しました: ${n.title}")
                }
            }
        }
    }

    // ---------- 検索 ----------

    fun search(query: String): List<SearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val words = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val hits = ArrayList<SearchHit>()
        for (n in all()) {
            if (words.all { n.title.contains(it, ignoreCase = true) }) {
                hits.add(SearchHit(n, 0, n.title, true))
            }
            n.pages.forEachIndexed { i, p ->
                if (p.text.isNotEmpty() && words.all { p.text.contains(it, ignoreCase = true) }) {
                    hits.add(SearchHit(n, i, snippet(p.text, words.first()), false))
                }
            }
        }
        return hits
    }

    private fun snippet(text: String, word: String): String {
        val flat = text.replace('\n', ' ')
        val i = flat.indexOf(word, ignoreCase = true).coerceAtLeast(0)
        val s = (i - 30).coerceAtLeast(0)
        val e = (i + word.length + 50).coerceAtMost(flat.length)
        return (if (s > 0) "…" else "") + flat.substring(s, e) + (if (e < flat.length) "…" else "")
    }

    // ---------- 書き出し・読み込み ----------

    fun exportJson(list: List<Note>): String {
        val imgs = LinkedHashMap<String, String>()
        for (name in usedImages(list)) ImageStore.toBase64(name)?.let { imgs[name] = it }
        return json.encodeToString(ExportFile.serializer(), ExportFile(appVersion = BuildConfig.VERSION_NAME, notes = list, images = imgs))
    }

    /**
     * JSON を読み込んでノートを追加する。同じ ID のノートが既にあれば、
     * 上書きせず「（読み込み）」付きの別ノートとして追加する。戻り値は追加した数。
     */
    fun importJson(text: String): Int {
        val ef: ExportFile? = try { json.decodeFromString(ExportFile.serializer(), text) } catch (e: Exception) { null }
        // 1冊だけの JSON にも対応
        val list: List<Note> = ef?.notes ?: listOf(json.decodeFromString(Note.serializer(), text))
        ef?.images?.forEach { (name, data) -> ImageStore.writeBase64(name, data) }
        for (src in list) {
            val n = if (notes.containsKey(src.id)) {
                Note(UUID.randomUUID().toString(), src.title + "（読み込み）", src.createdAt, src.updatedAt,
                    src.pages.map { Page(UUID.randomUUID().toString(), it.strokes, it.paper, it.bgColor, it.text, it.updatedAt, it.images,
                        it.trace, it.traceAlpha, it.traceVisible, it.traceLocked, it.beziers, it.ocr) })
            } else src
            if (n.pages.isEmpty()) n.pages = listOf(Page())
            notes[n.id] = n
            pending.add(n.id)
        }
        revision++
        flush()
        return list.size
    }
}
