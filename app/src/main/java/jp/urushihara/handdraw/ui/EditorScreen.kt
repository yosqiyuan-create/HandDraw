package jp.urushihara.handdraw.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import jp.urushihara.handdraw.BuildConfig
import jp.urushihara.handdraw.data.ImageStore
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.ink.InkCanvasView
import jp.urushihara.handdraw.ink.ShapeFixer
import jp.urushihara.handdraw.model.HIGHLIGHT_COLORS
import jp.urushihara.handdraw.model.INK_COLORS
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.PAGE_H
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.PAPER_COLORS
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PageImage
import jp.urushihara.handdraw.model.PaperType
import jp.urushihara.handdraw.model.PenType
import jp.urushihara.handdraw.model.OcrLine
import jp.urushihara.handdraw.model.OcrPage
import jp.urushihara.handdraw.recog.PhotoOcr
import jp.urushihara.handdraw.model.Stroke
import jp.urushihara.handdraw.recog.HandwritingRecognizer
import jp.urushihara.handdraw.recog.LineResult
import jp.urushihara.handdraw.util.AiHelper
import jp.urushihara.handdraw.util.ErrorReporter
import jp.urushihara.handdraw.util.Exporter
import jp.urushihara.handdraw.util.IllustrationHelper
import jp.urushihara.handdraw.util.Prefs
import jp.urushihara.handdraw.util.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ベジェ曲線のペン（色と太さを覚えるための名前） */
private const val BEZ_KEY = "BEZIER"
private val BEZ_WIDTHS = listOf(0.8f, 1.6f, 3f, 5f, 8f, 12f, 18f)
private fun beziersKey(v: InkCanvasView): Int = System.identityHashCode(v.beziers)

private fun defaultColor(p: PenType): Int = if (p == PenType.HIGHLIGHTER) HIGHLIGHT_COLORS[0] else INK_COLORS[0]

/**
 * 書く画面（v1.0.6）。
 * 紙だけを画面いっぱいに広げ、隅に小さなボタンを5つだけ置く（設定・消しゴム・色・戻す・文章にする）。
 * それ以外はすべて「設定」パネルの中。パネルは紙の上に重ねて出すので、開いても紙と線は消えない。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    note: Note,
    startPage: Int,
    prefs: Prefs,
    onBack: () -> Unit,
    onPages: (Int) -> Unit,
    onAppSettings: (Int) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var pageIndex by remember { mutableIntStateOf(startPage.coerceIn(0, note.pages.size - 1)) }
    var structureTick by remember { mutableIntStateOf(0) } // ページの追加・削除のたびに増やす
    val safeIndex = pageIndex.coerceIn(0, note.pages.size - 1)
    val page = note.pages[safeIndex]
    val pageCount = remember(structureTick, note.pages.size) { note.pages.size }

    var paper by remember(page.id) { mutableStateOf(page.paper) }
    var bg by remember(page.id) { mutableIntStateOf(page.bgColor) }
    var pageText by remember(page.id) { mutableStateOf(page.text) }
    var showText by remember { mutableStateOf(false) }
    var imageCount by remember(page.id) { mutableIntStateOf(page.images.size) }

    var eraser by remember { mutableStateOf(false) }
    var shapeMode by remember { mutableStateOf(prefs.shapeFix) }
    var pen by remember { mutableStateOf(runCatching { PenType.valueOf(prefs.lastPen) }.getOrDefault(PenType.FINE)) }
    var styleTick by remember { mutableIntStateOf(0) }
    var bezier by remember { mutableStateOf(prefs.lastPen == BEZ_KEY) } // ベジェ曲線のペン
    var bzTick by remember { mutableIntStateOf(0) }
    var fillPicker by remember { mutableStateOf(false) }
    var guardOn by remember { mutableStateOf(prefs.guardOn) } // 手を置く範囲（入り切りは上の欄のボタン）
    var gradPicker by remember { mutableIntStateOf(0) } // 1=始まりの色 2=終わりの色
    val penKey = if (bezier) BEZ_KEY else pen.name
    val color = remember(pen, bezier, styleTick) { prefs.penColor(penKey, if (bezier) INK_COLORS[0] else defaultColor(pen)) }
    val level = remember(pen, bezier, styleTick) { prefs.penLevel(penKey).coerceIn(0, if (bezier) BEZ_WIDTHS.size - 1 else 3) }
    val curWidth = if (bezier) BEZ_WIDTHS[level] else pen.widths[level]
    val recent = remember(styleTick) { prefs.recentColors }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }

    var panel by remember { mutableStateOf(false) } // 設定パネル
    var busy by remember { mutableStateOf<String?>(null) }
    // 写真の文字のページ（v1.0.13）
    var ocrView by remember(page.id) { mutableIntStateOf(page.ocr?.view ?: 0) }
    var ocrEdit by remember { mutableStateOf(false) }
    var ocrDone by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Pair<List<LineResult>, String>?>(null) }
    var rangeMode by remember { mutableStateOf(false) }
    var rangeCount by remember { mutableIntStateOf(0) }
    var imageMode by remember { mutableStateOf(false) }
    var traceAdjust by remember { mutableStateOf(false) } // 下絵の大きさ・位置を変えている
    var traceTick by remember { mutableIntStateOf(0) }     // 下絵を変えたら増やす
    var confirmTraceDelete by remember { mutableStateOf(false) }
    var askPdfTrace by remember { mutableStateOf<Pair<List<Page>, String>?>(null) }
    var askIllusTrace by remember { mutableStateOf(false) }
    var pdfWithTrace by remember { mutableStateOf(true) }
    var selectedImage by remember { mutableStateOf<String?>(null) }

    var confirmDelete by remember { mutableStateOf(false) }
    var confirmImageDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var colorPicker by remember { mutableStateOf(false) }
    var aiDialog by remember { mutableStateOf(false) }
    var aiShared by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // コピーした質問文と、Muse が共有先にあるか
    var pdfSaved by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    var pendingPdf by remember { mutableStateOf<List<Page>?>(null) }
    var illus by remember { mutableStateOf<Pair<IllustrationHelper.Saved, Boolean>?>(null) } // 保存した PNG と、Muse が共有先にあるか

    val currentPage by rememberUpdatedState(page)
    val view = remember { InkCanvasView(ctx) }

    fun runConvert(strokes: List<Stroke>, label: String) {
        val target = HandwritingRecognizer.textStrokes(strokes)
        if (target.isEmpty()) {
            toast(ctx, if (label == "ページ全体") "このページには変換する文字がありません" else "囲んだ中に文字がありません")
            return
        }
        scope.launch {
            try {
                busy = "準備しています…"
                if (!HandwritingRecognizer.isModelReady()) {
                    busy = "日本語の手書き認識モデルをダウンロードしています。\n（最初の1回だけ。約20MB。ネット接続が必要です。2回目からはネットなしで変換できます）"
                    HandwritingRecognizer.downloadModel()
                }
                busy = "文字を読み取っています…（端末の中で処理しています）"
                val lines = HandwritingRecognizer.recognize(target)
                busy = null
                if (lines.isEmpty()) toast(ctx, "文字として読み取れませんでした")
                else result = lines to label
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "文章への変換に失敗しました（最初の1回は認識モデルのダウンロードにネット接続が必要です）")
            }
        }
    }

    fun endRange() {
        rangeMode = false; rangeCount = 0
        view.clearSelection()
    }

    /** 「文章にする」：範囲モードの時は囲んだ範囲、それ以外はページ全体 */
    fun convertPressed() {
        if (rangeMode) {
            val sel = view.selectedStrokes
            if (sel.isEmpty()) toast(ctx, "先に、変換したい字を指でぐるっと囲んでください")
            else runConvert(sel, "選んだ範囲")
        } else {
            runConvert(view.strokes, "ページ全体")
        }
    }

    view.listener = remember {
        object : InkCanvasView.Listener {
            override fun onStrokesChanged(strokes: List<Stroke>) {
                NoteRepository.touch(note, currentPage)
            }
            override fun onHistoryChanged() {
                canUndo = view.canUndo; canRedo = view.canRedo
            }
            override fun onLassoFinished(selected: List<Stroke>) {
                rangeCount = HandwritingRecognizer.textStrokes(selected).size
                if (rangeCount == 0) toast(ctx, "囲んだ中に字がありません。もう一度囲んでください")
            }
            override fun onShapeFixed(kind: ShapeFixer.Kind) {
                toast(ctx, "${kind.label}に直しました（「戻す」で元の線に戻ります）")
            }
            override fun onImagesChanged() {
                NoteRepository.touch(note, currentPage)
            }
            override fun onBezierSelected() { bzTick++ }
            override fun onImageSelected(id: String?) {
                selectedImage = id
            }
        }
    }

    // ツールの状態をキャンバスへ反映
    view.tool = when {
        imageMode || traceAdjust -> InkCanvasView.Tool.IMAGE
        rangeMode -> InkCanvasView.Tool.LASSO
        eraser -> InkCanvasView.Tool.ERASER
        bezier -> InkCanvasView.Tool.BEZIER
        else -> InkCanvasView.Tool.PEN
    }
    view.traceMode = traceAdjust
    view.pen = pen
    view.color = color
    view.strokeWidth = curWidth
    view.fingerDraws = prefs.fingerDraws
    view.shapeMode = shapeMode && !eraser
    prefs.applyTo(view.palm)
    view.invalidate()

    LaunchedEffect(page.id) {
        view.setPage(page)
        view.selectedImageId = null
        selectedImage = null
        canUndo = false; canRedo = false
    }
    DisposableEffect(Unit) { onDispose { NoteRepository.flush() } }

    fun goTo(i: Int) {
        if (i !in note.pages.indices) return
        NoteRepository.flush()
        endRange()
        imageMode = false; traceAdjust = false
        pageIndex = i
    }

    fun addPage() {
        val l = note.pages.toMutableList()
        l.add(safeIndex + 1, Page(paper = page.paper, bgColor = page.bgColor))
        note.pages = l
        NoteRepository.touch(note)
        structureTick++
        goTo(safeIndex + 1)
    }

    fun setOcrView(v: Int) {
        val o = page.ocr ?: return
        page.ocr = o.copy(view = v)
        NoteRepository.touch(note, page)
        ocrView = v
        view.refreshPaper()
    }

    fun setText(t: String) {
        pageText = t
        page.text = t
        NoteRepository.touch(note, page)
    }

    fun pickColor(c: Int) {
        prefs.setPenColor(penKey, c)
        eraser = false
        styleTick++
        if (bezier) view.setBezierStyle(c, curWidth) // 選んでいる曲線の色も変える
    }

    fun setLevel(lv: Int) {
        prefs.setPenLevel(penKey, lv); styleTick++
        if (bezier) view.setBezierStyle(color, BEZ_WIDTHS[lv])
    }

    fun choosePen(p: PenType) {
        eraser = false; bezier = false; pen = p; prefs.lastPen = p.name
    }

    // ---------- 写真を選ぶ → アプリの中へコピーして貼る ----------
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = currentPage
        scope.launch {
            try {
                busy = "写真を取り込んでいます…"
                val im = withContext(Dispatchers.IO) { ImageStore.importFrom(ctx, uri) }
                var w = PAGE_W * 0.6f
                var h = w * im.height / im.width.coerceAtLeast(1)
                if (h > PAGE_H * 0.5f) { h = PAGE_H * 0.5f; w = h * im.width / im.height.coerceAtLeast(1) }
                val pi = PageImage(file = im.file, x = (PAGE_W - w) / 2f, y = (PAGE_H - h) / 2f, w = w, h = h)
                target.images = target.images + pi
                NoteRepository.touch(note, target)
                NoteRepository.flush()
                imageCount = target.images.size
                view.refreshImages()
                eraser = false; endRange()
                imageMode = true
                view.selectedImageId = pi.id
                selectedImage = pi.id
                busy = null
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "写真を貼れませんでした")
            }
        }
    }

    // ---------- 写真の文字を読み取る（v1.0.13）：写真はコピーして使い、元の写真は書き換えない ----------
    val ocrPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                busy = "写真の文字を読み取っています…（初めての時は読み取りの部品を取るので少し時間がかかります）"
                val im = withContext(Dispatchers.IO) { ImageStore.importFrom(ctx, uri) }
                val ocr = PhotoOcr.recognize(im.file)
                if (ocr.lines.isEmpty()) {
                    busy = null
                    ocrDone = "写真の中に文字が見つかりませんでした。明るく、まっすぐ写した写真でもう一度お試しください。"
                    return@launch
                }
                val dir = withContext(Dispatchers.IO) { PhotoOcr.saveFiles(ctx, note.title, ocr) }
                // 今のページの後ろに「文字のページ」を足す（紙は無地・白。元の写真と同じ様式で文字を並べる）
                val np = Page(paper = PaperType.PLAIN, bgColor = 0xFFFFFFFF.toInt(), text = ocr.fullText(), ocr = ocr)
                val l = note.pages.toMutableList()
                l.add(safeIndex + 1, np)
                note.pages = l
                NoteRepository.touch(note, np)
                NoteRepository.flush()
                structureTick++
                busy = null
                goTo(safeIndex + 1)
                ocrDone = "写真の文字を ${ocr.lines.size} 行読み取り、次のページに元の写真と同じ形で並べました。\n\n" +
                    "・左上の「元の写真を見る」「文字のページを見る」で切り替えて見比べられます。\n" +
                    "・設定の「文字を直す」で間違えた文字を直せます。「文字を全部コピー」でコピーできます。\n" +
                    "・選んだ元の写真は書き換えていません（アプリの中にコピーして使っています）。\n\n" +
                    "変換した文字の保存先（写真とは別のファイル）：\n" +
                    dir.absolutePath.replace("/storage/emulated/0/", "内部ストレージ/") + "/\n${ocr.id}.txt（文字）\n${ocr.id}.json（位置つき）"
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "写真の文字を読み取れませんでした（Google Play 開発者サービスが入っていない端末では動きません。初めての時は読み取りの部品を取るためにネット接続が必要です）")
            }
        }
    }

    // ---------- PDF：保存先とファイル名を選んでもらう ----------
    val pdfSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val pages = pendingPdf
        pendingPdf = null
        if (uri == null || pages == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                busy = "PDF を作っています…"
                NoteRepository.flush()
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri, "w")!!.use { Exporter.writePdf(it, pages, pdfWithTrace) }
                }
                busy = null
                pdfSaved = Exporter.describeLocation(ctx, uri) to uri
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "PDF の保存に失敗しました")
            }
        }
    }

    fun openShare(saved: IllustrationHelper.Saved) {
        try {
            ctx.startActivity(Intent.createChooser(IllustrationHelper.shareIntent(saved), "Muse を選んでください"))
        } catch (t: Throwable) {
            ErrorReporter.report(t, "共有画面を開けませんでした（PNG は保存済み、質問文はコピー済みです）")
        }
    }

    /** 「イラストにする」：今のページの絵を PNG に保存 → 質問文をコピー → 共有画面（Muse へ） */
    fun makeIllustration(withTrace: Boolean = false) {
        val target = currentPage
        val idx = safeIndex
        scope.launch {
            try {
                busy = "絵を PNG にしています…"
                NoteRepository.flush()
                val saved = withContext(Dispatchers.IO) { IllustrationHelper.savePng(ctx, note, note.pages.indexOf(target).takeIf { it >= 0 } ?: idx, withTrace) }
                copyToClipboard(ctx, "HandDraw 質問文", IllustrationHelper.PROMPT)
                busy = null
                val museFound = IllustrationHelper.museTargets(ctx, IllustrationHelper.shareIntent(saved)).isNotEmpty()
                illus = saved to museFound
                if (museFound) openShare(saved)
            } catch (e: IllustrationHelper.NothingToDrawException) {
                busy = null
                toast(ctx, e.message ?: "このページには絵がありません")
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "イラスト用の PNG を保存できませんでした")
            }
        }
    }

    /** イラスト：下絵が非表示なら入れない。表示中なら入れるかを聞く */
    fun askIllus() {
        if (page.trace != null && page.traceVisible) askIllusTrace = true else makeIllustration(false)
    }

    fun endTraceAdjust() {
        traceAdjust = false; view.selectedImageId = null; selectedImage = null
        NoteRepository.touch(note, page)
    }

    // ---------- 下絵の写真を選ぶ → アプリの中へコピー ----------
    val tracePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = currentPage
        scope.launch {
            try {
                busy = "下絵の写真を取り込んでいます…"
                val im = withContext(Dispatchers.IO) { ImageStore.importFrom(ctx, uri) }
                // 紙に収まる一番大きい大きさで、真ん中に
                var w = PAGE_W
                var h = w * im.height / im.width.coerceAtLeast(1)
                if (h > PAGE_H) { h = PAGE_H; w = h * im.width / im.height.coerceAtLeast(1) }
                target.trace = PageImage(file = im.file, x = (PAGE_W - w) / 2f, y = (PAGE_H - h) / 2f, w = w, h = h)
                target.traceVisible = true
                target.traceLocked = false
                NoteRepository.touch(note, target)
                NoteRepository.flush()
                traceTick++
                view.refreshImages()
                eraser = false; endRange(); imageMode = false
                traceAdjust = true
                view.selectedImageId = target.trace?.id
                selectedImage = target.trace?.id
                busy = null
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "下絵の写真を取り込めませんでした")
            }
        }
    }

    fun savePdf(pages: List<Page>, name: String) {
        pendingPdf = pages
        try { pdfSaver.launch("$name.pdf") } catch (t: Throwable) {
            pendingPdf = null
            ErrorReporter.report(t, "保存先を選ぶ画面を開けませんでした")
        }
    }

    /** PDF：表示中の下絵があるページを含む時は、入れるかを先に聞く */
    fun askPdf(pages: List<Page>, name: String) {
        if (pages.any { it.trace != null && it.traceVisible }) askPdfTrace = pages to name
        else { pdfWithTrace = false; savePdf(pages, name) }
    }


    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullH = maxHeight

        // ---------- 紙（画面いっぱい） ----------
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())

        // ---------- 左上の隅：←（保存して一覧へ）・ページ番号・アプリ名と版 ----------
        Column(Modifier.align(Alignment.TopStart).padding(start = 6.dp, top = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CornerButton("←", blocked = { view.isWriting }) { NoteRepository.flush(); onBack() }
                Text(
                    "${safeIndex + 1} / $pageCount", fontSize = 15.sp, color = Ink,
                    modifier = Modifier.padding(start = 8.dp)
                        .background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Text(
                "HandDraw by Urushihara v${BuildConfig.VERSION_NAME}",
                fontSize = 11.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 2.dp, start = 2.dp),
            )
            // 写真の文字のページだけ：元の写真と文字のページを切り替えて見比べる
            if (page.ocr != null) {
                Spacer(Modifier.height(4.dp))
                CornerButton(if (ocrView == 1) "文字のページを見る" else "元の写真を見る", selected = ocrView == 1, blocked = { view.isWriting }) {
                    setOcrView(if (ocrView == 1) 0 else 1)
                }
            }
        }

        // ---------- 右上の隅：ボタン6つ ----------
        Column(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 6.dp), horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val w = { view.isWriting }
                CornerButton("設定", selected = panel, blocked = w) { panel = !panel }
                CornerButton("消しゴム", selected = eraser, blocked = w) {
                    if (eraser) eraser = false else { eraser = true; endRange(); imageMode = false }
                }
                CornerButton("色", selected = false, dot = color, blocked = w) { colorPicker = true }
                CornerButton("↶ 戻す", enabled = canUndo, blocked = w) { view.undo() }
                // 手を置く範囲の入り切り（入＝青・その範囲は書けない／切＝白・点線と文字を消して書ける）
                CornerButton(if (guardOn) "手を置く範囲 入" else "手を置く範囲 切", selected = guardOn, blocked = w) {
                    guardOn = !guardOn
                    prefs.guardOn = guardOn
                    prefs.applyTo(view.palm)
                    view.invalidate()
                    toast(ctx, if (guardOn) "手を置く範囲を入れました（その範囲は書けません）" else "手を置く範囲を切りました（全面に書けます。手のひらで線が入る事があります）")
                }
                CornerButton(if (rangeMode) "範囲を文章にする" else "文章にする", selected = false, strong = true, blocked = w) { showText = false; convertPressed() }
            }
            // 範囲・写真の時だけ、ボタンの下に小さな案内を出す（紙は小さくしない）
            if (rangeMode) {
                Hint(
                    if (rangeCount > 0) "囲んだ字を選びました。「範囲を文章にする」を押してください。"
                    else "変換したい字を指でぐるっと囲んでください。",
                ) { TextButton(onClick = { endRange() }) { Text("範囲をやめる") } }
            }
            if (traceAdjust) {
                Hint(
                    if (selectedImage == null) "下絵の写真をタッチしてください。"
                    else "下絵をなぞって移動、右下の青い丸で大きさを変えます。",
                ) {
                    TextButton(onClick = {
                        page.traceLocked = true; traceTick++; endTraceAdjust()
                        toast(ctx, "下絵を固定しました。描いても動きません")
                    }) { Text("固定する") }
                    TextButton(onClick = { endTraceAdjust() }) { Text("完了") }
                }
            }
            if (imageMode) {
                Hint(
                    if (selectedImage == null) "動かしたい写真をタッチしてください。"
                    else "写真をなぞって移動、右下の青い丸で大きさを変えます。",
                ) {
                    if (selectedImage != null) TextButton(onClick = { confirmImageDelete = true }) { Text("外す", color = Color(0xFFC62828)) }
                    TextButton(onClick = { imageMode = false; view.selectedImageId = null; selectedImage = null }) { Text("完了") }
                }
            }
        }

        // ---------- 変換した文章（紙の上に重ねて出す。閉じれば紙に戻る） ----------
        if (showText && !panel) {
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = 64.dp, start = 12.dp, end = 12.dp)
                    .fillMaxWidth().height(fullH * 0.45f)
                    .border(2.dp, Accent, RoundedCornerShape(12.dp))
                    .background(Color(0xFFF6F6F3), RoundedCornerShape(12.dp))
            ) {
                TextPanel(
                    text = pageText,
                    onChange = { setText(it) },
                    onCopy = { if (pageText.isNotBlank()) { copyToClipboard(ctx, note.title, pageText); toast(ctx, "コピーしました") } },
                    onShare = { if (pageText.isNotBlank()) Exporter.shareText(ctx, pageText, note.title) },
                    onClose = { showText = false },
                )
            }
        }

        // ---------- 設定パネル（紙の下半分に重ねる。閉じれば紙と線はそのまま） ----------
        if (panel) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fullH * 0.56f)
                    .background(Color(0xFFFAFAF8))
                    .border(1.dp, Color(0xFFCCCCCC))
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("設定", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("${note.title}　${safeIndex + 1} / $pageCount ページ", fontSize = 13.sp, color = Color(0xFF666666),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 280.dp))
                    TextButton(onClick = { panel = false }) { Text("閉じる ✕", fontSize = 16.sp) }
                }
                HorizontalDivider(color = Line)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Section("ペン") {
                        PenType.entries.forEach { p -> ToolChip(p.label, selected = !eraser && !bezier && pen == p) { choosePen(p) } }
                        ToolChip("ベジェ", selected = !eraser && bezier) {
                            eraser = false; bezier = true; prefs.lastPen = BEZ_KEY; endRange(); imageMode = false; traceAdjust = false
                            panel = false
                            toast(ctx, "点を置くと曲線になります。引っ張ると曲がり具合が変わります。最後の点（赤）で終わる、最初の点（緑）で閉じる")
                        }
                        ToolChip("消しゴム", selected = eraser) { eraser = !eraser }
                    }
                    Section(if (bezier) "太さ（ベジェ曲線）" else "太さ") {
                        (if (bezier) BEZ_WIDTHS.indices else 0..3).forEach { lv ->
                            val dot = if (bezier) (2 + lv * 4).dp else (6 + lv * 5).dp
                            Box(
                                Modifier.size(44.dp)
                                    .border(if (lv == level) 2.dp else 1.dp, if (lv == level) Accent else Color(0xFFCCCCCC), RoundedCornerShape(8.dp))
                                    .clickable { setLevel(lv) },
                                contentAlignment = Alignment.Center,
                            ) { Box(Modifier.size(dot).background(Color(0xFF333333), CircleShape)) }
                        }
                    }
                    Section("色") {
                        val palette = (if (pen == PenType.HIGHLIGHTER) HIGHLIGHT_COLORS else INK_COLORS)
                        (palette + recent + listOf(color)).distinct().forEach { c ->
                            Box(
                                Modifier.size(40.dp).padding(3.dp)
                                    .background(Color(c), CircleShape)
                                    .border(if (c == color) 3.dp else 1.dp, if (c == color) Accent else Color(0xFF999999), CircleShape)
                                    .clickable { pickColor(c) }
                            )
                        }
                        ToolChip("カラーホイール", selected = false) { colorPicker = true }
                    }
                    if (bezier) Section("ベジェ曲線") {
                        val sel = remember(bzTick, beziersKey(view)) { view.selectedBezier }
                        val active = remember(bzTick) { view.bezierActive }
                        ToolChip("終わる", selected = false, enabled = active) { view.finishBezier() }
                        ToolChip("形を閉じる", selected = false, enabled = sel != null && !sel.closed && sel.nodes.size >= 2) {
                            if (!view.closeBezier()) toast(ctx, "点を2つ以上置いてください")
                        }
                        val nodeIdx = remember(bzTick) { view.selectedNodeIndex }
                        ToolChip("選んだ点を消す", selected = false, enabled = sel != null && nodeIdx >= 0) { view.deleteSelectedNode() }
                        ToolChip("選んだ曲線を消す", selected = false, enabled = sel != null) { view.deleteSelectedBezier() }
                        Column(Modifier.fillMaxWidth()) {
                            Text("点を置いて引っ張ると取っ手が出て、膨らみが決まります。最後の点（赤）をもう一度押す＝終わる。最初の点（緑）を押す＝閉じる。曲線の線を押すとその曲線を選べ、引っ張ると形ごと動きます。選んだ点は青で塗られます。太さ・線の色（上の「色」）は選んでいる曲線に入ります。消しゴムはベジェには効きません。",
                                fontSize = 13.sp, color = Color(0xFF666666))
                        }
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                when {
                                    sel == null -> "塗り：曲線の点を押して選ぶと、塗る色を選べます"
                                    !sel.closed -> "塗り：閉じた形だけ塗れます（最初の点を押すか「形を閉じる」）"
                                    else -> "塗り：選んでいる閉じた形の中の色"
                                }, fontSize = 13.sp, color = Color(0xFF666666),
                            )
                        }
                        if (sel != null && sel.closed) {
                            val lastFill = remember(styleTick) { prefs.bezFill }
                            val g1 = remember(styleTick) { prefs.gradC1 }
                            val g2 = remember(styleTick) { prefs.gradC2 }
                            ToolChip("塗らない", selected = sel.fill == null && sel.gradient == null) { view.setBezierFill(null) }
                            (listOf(lastFill) + INK_COLORS + recent).distinct().forEach { c ->
                                Box(
                                    Modifier.size(40.dp).padding(3.dp)
                                        .background(Color(c), RoundedCornerShape(6.dp))
                                        .border(if (c == sel.fill && sel.gradient == null) 3.dp else 1.dp, if (c == sel.fill && sel.gradient == null) Accent else Color(0xFF999999), RoundedCornerShape(6.dp))
                                        .clickable { prefs.bezFill = c; styleTick++; view.setBezierFill(c) }
                                )
                            }
                            ToolChip("塗る色（カラーホイール）", selected = false) { fillPicker = true }
                            Column(Modifier.fillMaxWidth()) {
                                Text("グラデーション：2色でぼかして塗ります。紙の上の ○（始まり）と □（終わり）を指で動かすと、向きと幅が変わります（斜めにもできます）。",
                                    fontSize = 13.sp, color = Color(0xFF666666))
                            }
                            val gr = sel.gradient
                            ToolChip("グラデーション 横", selected = false) { view.setBezierGradient(gr?.c1 ?: g1, gr?.c2 ?: g2, 0) }
                            ToolChip("縦", selected = false) { view.setBezierGradient(gr?.c1 ?: g1, gr?.c2 ?: g2, 1) }
                            ToolChip("斜め", selected = false) { view.setBezierGradient(gr?.c1 ?: g1, gr?.c2 ?: g2, 2) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(28.dp).background(Color(gr?.c1 ?: g1), CircleShape).border(1.dp, Color(0xFF999999), CircleShape))
                                ToolChip("始まりの色", selected = false) { gradPicker = 1 }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(28.dp).background(Color(gr?.c2 ?: g2), RoundedCornerShape(4.dp)).border(1.dp, Color(0xFF999999), RoundedCornerShape(4.dp)))
                                ToolChip("終わりの色", selected = false) { gradPicker = 2 }
                            }
                            ToolChip("色を入れ替え", selected = false, enabled = gr != null) { if (gr != null) view.setBezierGradient(gr.c2, gr.c1) }
                        }
                    }
                    Section("用紙") {
                        PaperType.entries.forEach { t ->
                            ToolChip(t.label, selected = t == paper) {
                                page.paper = t; paper = t
                                NoteRepository.touch(note, page); view.refreshPaper()
                            }
                        }
                        PAPER_COLORS.forEach { c ->
                            Box(
                                Modifier.size(40.dp).padding(3.dp)
                                    .background(Color(c), RoundedCornerShape(6.dp))
                                    .border(if (c == bg) 3.dp else 1.dp, if (c == bg) Accent else Color(0xFF999999), RoundedCornerShape(6.dp))
                                    .clickable {
                                        page.bgColor = c; bg = c
                                        NoteRepository.touch(note, page); view.refreshPaper()
                                    }
                            )
                        }
                    }
                    Section("図形") {
                        ToolChip("綺麗に直す", selected = shapeMode) { shapeMode = true; prefs.shapeFix = true }
                        ToolChip("描いたまま", selected = !shapeMode) { shapeMode = false; prefs.shapeFix = false }
                    }
                    Section("ページ") {
                        ToolChip("前のページ", selected = false, enabled = safeIndex > 0) { goTo(safeIndex - 1) }
                        Text("${safeIndex + 1} / $pageCount", fontSize = 16.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp))
                        ToolChip("次のページ", selected = false, enabled = safeIndex < pageCount - 1) { goTo(safeIndex + 1) }
                        ToolChip("＋ページ", selected = false) { addPage() }
                        ToolChip("ページ一覧", selected = false) { onPages(safeIndex) }
                        ToolChip("↶ 戻す", selected = false, enabled = canUndo) { view.undo() }
                        ToolChip("↷ 進む", selected = false, enabled = canRedo) { view.redo() }
                    }
                    Section("文章") {
                        ToolChip("範囲を選んで文章にする", selected = rangeMode) {
                            if (rangeMode) endRange() else {
                                imageMode = false; eraser = false; rangeMode = true; rangeCount = 0; view.clearSelection()
                                panel = false
                                toast(ctx, "変換したい字を囲んでから、右上の「範囲を文章にする」を押してください")
                            }
                        }
                        ToolChip(if (showText) "文章を隠す" else "文章を見る", selected = showText) { showText = !showText; if (showText) panel = false }
                        ToolChip("文章をコピー", selected = false) {
                            if (pageText.isBlank()) toast(ctx, "まだ文章にしていません") else { copyToClipboard(ctx, note.title, pageText); toast(ctx, "コピーしました") }
                        }
                        ToolChip("文章を共有", selected = false) {
                            if (pageText.isBlank()) toast(ctx, "まだ文章にしていません") else Exporter.shareText(ctx, pageText, note.title)
                        }
                    }
                    Section("写真の文字（OCR）") {
                        ToolChip("写真の文字を読み取る", selected = false) {
                            panel = false
                            try { ocrPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            catch (t: Throwable) { ErrorReporter.report(t, "写真を選ぶ画面を開けませんでした") }
                        }
                        if (page.ocr != null) {
                            ToolChip("文字のページ", selected = ocrView == 0) { setOcrView(0) }
                            ToolChip("元の写真", selected = ocrView == 1) { setOcrView(1) }
                            ToolChip("重ねて見比べる", selected = ocrView == 2) { setOcrView(2) }
                            ToolChip("文字を全部コピー", selected = false) {
                                copyToClipboard(ctx, "HandDraw", page.ocr?.fullText() ?: ""); toast(ctx, "文字を全部コピーしました")
                            }
                            ToolChip("文字を直す", selected = false) { ocrEdit = true }
                        } else Column(Modifier.fillMaxWidth()) {
                            Text("本や書類の写真を選ぶと、文字を読み取って、元の写真と同じ場所・同じ行・同じ縦書き／横書き・近い大きさで並べたページを次に作ります。",
                                fontSize = 13.sp, color = Color(0xFF666666))
                        }
                    }
                    Section("写真") {
                        ToolChip("写真を貼る", selected = false) {
                            panel = false
                            try { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            catch (t: Throwable) { ErrorReporter.report(t, "写真を選ぶ画面を開けませんでした") }
                        }
                        if (imageCount > 0) ToolChip("写真を動かす・外す", selected = imageMode) {
                            if (imageMode) { imageMode = false; view.selectedImageId = null; selectedImage = null }
                            else { endRange(); eraser = false; imageMode = true; panel = false }
                        }
                    }
                    Section("下絵の写真") {
                        val tr = remember(traceTick, page.id) { page.trace }
                        if (tr == null) {
                            ToolChip("下絵の写真を選ぶ", selected = false) {
                                panel = false
                                try { tracePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                                catch (t: Throwable) { ErrorReporter.report(t, "写真を選ぶ画面を開けませんでした") }
                            }
                        } else {
                            val visible = remember(traceTick, page.id) { page.traceVisible }
                            val locked = remember(traceTick, page.id) { page.traceLocked }
                            ToolChip("表示する", selected = visible) {
                                page.traceVisible = true; traceTick++; view.refreshImages(); NoteRepository.touch(note, page)
                            }
                            ToolChip("隠す", selected = !visible) {
                                page.traceVisible = false; traceTick++; view.refreshImages(); NoteRepository.touch(note, page)
                            }
                            ToolChip("大きさ・位置を変える", selected = traceAdjust, enabled = !locked) {
                                eraser = false; endRange(); imageMode = false
                                if (!page.traceVisible) { page.traceVisible = true; traceTick++ }
                                traceAdjust = true; panel = false
                                view.selectedImageId = page.trace?.id; selectedImage = page.trace?.id
                                view.refreshImages()
                            }
                            ToolChip(if (locked) "固定中（押すと外す）" else "固定する", selected = locked) {
                                page.traceLocked = !locked; traceTick++
                                if (page.traceLocked && traceAdjust) endTraceAdjust() else NoteRepository.touch(note, page)
                            }
                            ToolChip("取り替える", selected = false) {
                                panel = false
                                try { tracePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                                catch (t: Throwable) { ErrorReporter.report(t, "写真を選ぶ画面を開けませんでした") }
                            }
                            ToolChip("下絵を消す", selected = false) { confirmTraceDelete = true }
                            var alpha by remember(traceTick, page.id) { mutableStateOf(page.traceAlpha) }
                            Column(Modifier.fillMaxWidth()) {
                                Text("薄さ（右ほど濃い）：${(alpha * 100).toInt()}%", fontSize = 14.sp)
                                Slider(
                                    value = alpha, valueRange = 0.05f..0.9f,
                                    onValueChange = { alpha = it; page.traceAlpha = it; view.refreshImages() },
                                    onValueChangeFinished = { NoteRepository.touch(note, page) },
                                )
                            }
                        }
                    }
                    Section("PDF・書き出し") {
                        ToolChip("このページを PDF で保存", selected = false) {
                            askPdf(listOf(page), Exporter.safeName(note.title) + "_p${safeIndex + 1}")
                        }
                        ToolChip("ノート全体を PDF で保存", selected = false) {
                            askPdf(note.pages, Exporter.safeName(note.title))
                        }
                        ToolChip("このページを画像で共有", selected = false) {
                            try { Exporter.shareFile(ctx, Exporter.pagePng(ctx, note, safeIndex), "image/png", "${note.title} p.${safeIndex + 1}") }
                            catch (t: Throwable) { ErrorReporter.report(t, "PNG の書き出しに失敗しました") }
                        }
                    }
                    Section("AI") {
                        ToolChip("AI に聞く（Muse へ）", selected = false) { aiDialog = true }
                        ToolChip("イラストにする（Muse へ）", selected = false) { askIllus() }
                    }
                    Section("その他") {
                        ToolChip("ノートの名前を変える", selected = false) { renaming = true }
                        ToolChip("このページを削除", selected = false) { confirmDelete = true }
                        ToolChip("アプリの設定（手のひら・指・更新）", selected = false) { NoteRepository.flush(); onAppSettings(safeIndex) }
                        ToolChip("ノート一覧へ", selected = false) { NoteRepository.flush(); onBack() }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }

    // ---------- ダイアログ ----------
    busy?.let { msg ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("お待ちください") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(msg)
                }
            },
        )
    }
    result?.let { (lines, label) ->
        ConvertDialog(
            lines = lines, rangeLabel = label, hasExisting = pageText.isNotBlank(),
            onDismiss = { result = null; if (rangeMode) endRange() },
            onApply = { text, append ->
                setText(if (append && pageText.isNotBlank()) pageText.trimEnd() + "\n" + text else text)
                result = null
                if (rangeMode) endRange()
                showText = true
            },
        )
    }
    ocrDone?.let { msg ->
        AlertDialog(
            onDismissRequest = { ocrDone = null },
            title = { Text("写真の文字") },
            text = { Text(msg, fontSize = 14.sp) },
            confirmButton = { TextButton(onClick = { ocrDone = null }) { Text("閉じる") } },
        )
    }
    if (ocrEdit) page.ocr?.let { o ->
        OcrEditDialog(
            ocr = o,
            onCopy = { t -> copyToClipboard(ctx, "HandDraw", t); toast(ctx, "コピーしました") },
            onDismiss = { ocrEdit = false },
            onSave = { lines ->
                ocrEdit = false
                val no = o.copy(lines = lines)
                page.ocr = no
                setText(no.fullText())
                NoteRepository.flush()
                scope.launch(Dispatchers.IO) { try { PhotoOcr.saveFiles(ctx, note.title, no) } catch (t: Throwable) { ErrorReporter.report(t, "直した文字をファイルに保存できませんでした") } }
                view.refreshPaper()
                toast(ctx, "直した文字を保存しました")
            },
        )
    }
    if (fillPicker) {
        ColorPickerDialog(initial = view.selectedBezier?.fill ?: prefs.bezFill, onDismiss = { fillPicker = false }) { c ->
            fillPicker = false
            prefs.addRecentColor(c); prefs.bezFill = c; styleTick++
            if (!view.setBezierFill(c)) toast(ctx, "閉じた形を選んでから塗ってください")
        }
    }
    if (gradPicker != 0) {
        val which = gradPicker
        val g = view.selectedBezier?.gradient
        val init = if (which == 1) g?.c1 ?: prefs.gradC1 else g?.c2 ?: prefs.gradC2
        ColorPickerDialog(initial = init, onDismiss = { gradPicker = 0 }) { c ->
            gradPicker = 0
            prefs.addRecentColor(c)
            if (which == 1) prefs.gradC1 = c else prefs.gradC2 = c
            styleTick++
            val c1 = if (which == 1) c else g?.c1 ?: prefs.gradC1
            val c2 = if (which == 2) c else g?.c2 ?: prefs.gradC2
            if (!view.setBezierGradient(c1, c2)) toast(ctx, "閉じた形を選んでから塗ってください")
            bzTick++
        }
    }
    if (colorPicker) {
        ColorPickerDialog(initial = color, onDismiss = { colorPicker = false }) { c ->
            colorPicker = false
            prefs.addRecentColor(c)
            pickColor(c)
        }
    }
    if (aiDialog) {
        AiDialog(
            noteTitle = note.title, pageNo = safeIndex + 1, text = pageText, url = prefs.museUrl,
            onConvert = { aiDialog = false; runConvert(view.strokes, "ページ全体") },
            onDismiss = { aiDialog = false },
            onShare = { prompt ->
                aiDialog = false
                try {
                    // 変換した文章と質問文をコピー → 共有画面（Muse へ）。Muse を選ぶ所と送信は本人
                    copyToClipboard(ctx, "HandDraw 質問文", prompt)
                    val intent = AiHelper.shareIntent(prompt)
                    val museFound = IllustrationHelper.museTargets(ctx, intent).isNotEmpty()
                    aiShared = prompt to museFound
                    if (museFound) ctx.startActivity(Intent.createChooser(intent, "Muse を選んでください"))
                } catch (t: Throwable) {
                    ErrorReporter.report(t, "共有画面を開けませんでした（質問文はコピー済みです）")
                }
            },
        )
    }
    aiShared?.let { (prompt, museFound) ->
        AlertDialog(
            onDismissRequest = { aiShared = null },
            title = { Text("AI に聞く（Muse）") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("変換した文章と質問文をコピーしました。", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    if (museFound) {
                        Text("共有画面で「Muse」を選び、送信してください。文章が入っていない時は、入力欄に貼り付けてください。",
                            fontSize = 14.sp, color = Accent, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Text("Muse アプリが共有先に見つかりませんでした。Muse アプリを入れてから「共有画面を開く」を押すか、Muse を開いて入力欄に貼り付けてください（コピー済みです）。",
                            fontSize = 14.sp, color = Color(0xFFC62828), modifier = Modifier.padding(top = 8.dp))
                    }
                    Text("コピーした内容：", fontSize = 13.sp, color = Color(0xFF666666), modifier = Modifier.padding(top = 8.dp))
                    Text(prompt, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try { ctx.startActivity(Intent.createChooser(AiHelper.shareIntent(prompt), "Muse を選んでください")) }
                    catch (t: Throwable) { ErrorReporter.report(t, "共有画面を開けませんでした（質問文はコピー済みです）") }
                }) { Text("共有画面を開く") }
            },
            dismissButton = { TextButton(onClick = { aiShared = null }) { Text("閉じる") } },
        )
    }
    pdfSaved?.let { (where, uri) ->
        AlertDialog(
            onDismissRequest = { pdfSaved = null },
            title = { Text("PDF を保存しました") },
            text = { Text("保存した場所：\n$where") },
            confirmButton = {
                TextButton(onClick = {
                    pdfSaved = null
                    try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: ActivityNotFoundException) {
                        toast(ctx, "PDF を開くアプリが見つかりません")
                    }
                }) { Text("開く") }
            },
            dismissButton = { TextButton(onClick = { pdfSaved = null }) { Text("OK") } },
        )
    }
    illus?.let { (saved, museFound) ->
        AlertDialog(
            onDismissRequest = { illus = null },
            title = { Text("イラストにする") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("今のページの絵を PNG で保存しました。元のノートと絵はそのままです。", fontSize = 15.sp)
                    Text("保存した場所：", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                    Text(saved.where.substringBeforeLast('/') + "/", fontSize = 14.sp)
                    Text("ファイル名：", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    Text(saved.fileName, fontSize = 14.sp)
                    Text("次の質問文をコピーしました：", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                    Text("「${IllustrationHelper.PROMPT}」", fontSize = 14.sp)
                    if (museFound) {
                        Text("共有画面で「Muse」を選び、送信してください。質問文が入っていない時は、入力欄に貼り付けてください。",
                            fontSize = 14.sp, color = Accent, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Text("Muse アプリが共有先に見つかりませんでした。Muse アプリを入れてから「共有画面を開く」を押すか、Muse で上の PNG を選び、質問文を貼り付けてください。",
                            fontSize = 14.sp, color = Color(0xFFC62828), modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { openShare(saved) }) { Text("共有画面を開く") } },
            dismissButton = { TextButton(onClick = { illus = null }) { Text("閉じる") } },
        )
    }
    askPdfTrace?.let { (pages, name) ->
        AlertDialog(
            onDismissRequest = { askPdfTrace = null },
            title = { Text("下絵の写真") },
            text = { Text("表示している下絵の写真を PDF に入れますか？（隠している下絵は入れません）") },
            confirmButton = { TextButton(onClick = { askPdfTrace = null; pdfWithTrace = true; savePdf(pages, name) }) { Text("入れる") } },
            dismissButton = { TextButton(onClick = { askPdfTrace = null; pdfWithTrace = false; savePdf(pages, name) }) { Text("入れない") } },
        )
    }
    if (askIllusTrace) {
        AlertDialog(
            onDismissRequest = { askIllusTrace = false },
            title = { Text("下絵の写真") },
            text = { Text("下絵の写真を PNG に入れますか？\n入れない時は、自分で描いた絵（と貼った写真）だけになります。") },
            confirmButton = { TextButton(onClick = { askIllusTrace = false; makeIllustration(true) }) { Text("入れる") } },
            dismissButton = { TextButton(onClick = { askIllusTrace = false; makeIllustration(false) }) { Text("入れない") } },
        )
    }
    if (confirmTraceDelete) {
        AlertDialog(
            onDismissRequest = { confirmTraceDelete = false },
            title = { Text("下絵の写真を消す") },
            text = { Text("このページの下絵の写真を消します。手書きの線は消えません。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmTraceDelete = false
                    traceAdjust = false
                    page.trace = null; page.traceLocked = false; page.traceVisible = true
                    traceTick++
                    view.selectedImageId = null; selectedImage = null
                    view.refreshImages()
                    NoteRepository.touch(note, page)
                }) { Text("消す", color = Color(0xFFC62828)) }
            },
            dismissButton = { TextButton(onClick = { confirmTraceDelete = false }) { Text("やめる") } },
        )
    }
    if (confirmImageDelete) {
        AlertDialog(
            onDismissRequest = { confirmImageDelete = false },
            title = { Text("写真を外す") },
            text = { Text("選んでいる写真をこのページから外します。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmImageDelete = false
                    val id = selectedImage
                    page.images = page.images.filter { it.id != id }
                    imageCount = page.images.size
                    view.selectedImageId = null; selectedImage = null
                    if (imageCount == 0) imageMode = false
                    view.refreshImages()
                    NoteRepository.touch(note, page)
                }) { Text("外す", color = Color(0xFFC62828)) }
            },
            dismissButton = { TextButton(onClick = { confirmImageDelete = false }) { Text("やめる") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("ページを削除") },
            text = { Text("${safeIndex + 1} ページ目を削除します。元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val l = note.pages.toMutableList()
                    l.removeAt(safeIndex)
                    if (l.isEmpty()) l.add(Page(paper = page.paper, bgColor = page.bgColor))
                    note.pages = l
                    NoteRepository.touch(note)
                    structureTick++
                    pageIndex = safeIndex.coerceAtMost(l.size - 1)
                }) { Text("削除する", color = Color(0xFFC62828)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("やめる") } },
        )
    }
    if (renaming) {
        TitleDialog("ノートの名前", note.title, onDismiss = { renaming = false }) {
            note.title = it; NoteRepository.touch(note); renaming = false
        }
    }
}

/** 紙の隅に置く小さなボタン（指で押せる高さ 40dp は残す） */
@Composable
private fun CornerButton(
    label: String, selected: Boolean = false, enabled: Boolean = true, strong: Boolean = false, dot: Int? = null,
    blocked: () -> Boolean = { false },
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val bgc = when {
        selected -> Accent
        strong -> Accent
        else -> Color.White.copy(alpha = 0.93f)
    }
    val fg = when {
        selected || strong -> Color.White
        !enabled -> Color(0xFFBBBBBB)
        else -> Ink
    }
    Row(
        Modifier.height(40.dp)
            .background(bgc, shape)
            .border(1.dp, if (selected || strong) Accent else Color(0xFFBBBBBB), shape)
            // 線を書いている途中に触れても押した事にしない
            .clickable(enabled = enabled) { if (!blocked()) onClick() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(18.dp).background(Color(dot), CircleShape).border(1.dp, Color(0xFF999999), CircleShape))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, fontSize = 13.sp, color = fg, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
    }
}

/** 隅のボタンの下に出す小さな案内 */
@Composable
private fun Hint(text: String, actions: @Composable () -> Unit) {
    Row(
        Modifier.padding(top = 4.dp).widthIn(max = 460.dp)
            .background(Color(0xF2E8F0FE), RoundedCornerShape(10.dp))
            .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f, fill = false), fontSize = 13.sp)
        actions()
    }
}

/** 設定パネルの1行（見出し＋折り返すボタン） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(title, fontSize = 13.sp, color = Color(0xFF666666), fontWeight = FontWeight.Bold)
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }
}

/**
 * AI に渡す質問文を作る画面。アプリから AI は呼ばない。
 * 文章と質問文をコピーして、共有画面で Muse アプリへ渡すところまで。Muse を選ぶ所と送信は本人が行う。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiDialog(noteTitle: String, pageNo: Int, text: String, url: String, onConvert: () -> Unit, onDismiss: () -> Unit, onShare: (String) -> Unit) {
    val ctx = LocalContext.current
    if (text.isBlank()) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("AI に聞く") },
            text = { Text("このページはまだ文章にしていません。先に手書きを文章にすると、その文章から質問文を作れます。") },
            confirmButton = { TextButton(onClick = onConvert) { Text("ページ全体を文章にする") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
        )
        return
    }
    var kind by remember { mutableStateOf(AiHelper.Kind.SUMMARY) }
    var prompt by remember { mutableStateOf(AiHelper.buildPrompt(AiHelper.Kind.SUMMARY, noteTitle, pageNo, text)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI に聞く（Muse）") },
        text = {
            Column {
                Text("変換した文章から質問文を作ります。下の文は直せます。「コピーして Muse へ渡す」を押すと、文章と質問文をコピーして共有画面が開きます。Muse を選んで送信してください。",
                    fontSize = 13.sp, color = Color(0xFF666666))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    AiHelper.Kind.entries.forEach { k ->
                        FilterChip(selected = kind == k, onClick = {
                            kind = k; prompt = AiHelper.buildPrompt(k, noteTitle, pageNo, text)
                        }, label = { Text(k.label) })
                    }
                }
                OutlinedTextField(
                    value = prompt, onValueChange = { prompt = it },
                    label = { Text("質問文") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 320.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onShare(prompt) }) { Text("コピーして Muse へ渡す") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { copyToClipboard(ctx, "HandDraw 質問文", prompt); toast(ctx, "質問文をコピーしました") }) { Text("コピー") }
                TextButton(onClick = onDismiss) { Text("閉じる") }
            }
        },
    )
}

@Composable
private fun Banner(text: String, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFFE8F0FE)).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), fontSize = 14.sp)
        actions()
    }
}

@Composable
private fun TextPanel(text: String, onChange: (String) -> Unit, onCopy: () -> Unit, onShare: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("変換した文章", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onCopy) { Text("コピー") }
            TextButton(onClick = onShare) { Text("共有") }
            TextButton(onClick = onClose) { Text("閉じる") }
        }
        if (text.isBlank()) {
            Text("まだ文章にしていません。右上の「文章にする」を押すと、ここに文章が出ます。",
                fontSize = 13.sp, color = Color(0xFF777777), modifier = Modifier.padding(bottom = 6.dp))
        }
        OutlinedTextField(
            value = text, onValueChange = onChange,
            modifier = Modifier.fillMaxSize(),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
        )
    }
}

/** 押すとオン・オフが切り替わるボタン（オンの時は塗りつぶし） */
@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) { Text(label, fontSize = 15.sp) }
    } else {
        OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) { Text(label, fontSize = 15.sp) }
    }
}

@Composable
private fun BarButton(label: String, enabled: Boolean = true, strong: Boolean = false, selected: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.height(44.dp)) {
        Text(
            label, fontSize = 15.sp,
            fontWeight = if (strong || selected) FontWeight.Bold else FontWeight.Normal,
            color = when {
                !enabled -> Color(0xFFBBBBBB)
                strong || selected -> Accent
                else -> Ink
            },
        )
    }
}

@Composable
private fun ToolChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 40.dp)
            .background(if (selected) Ink else Color.Transparent, RoundedCornerShape(18.dp))
            .border(1.dp, if (selected) Ink else Color(0xFFBBBBBB), RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 15.sp, color = when { selected -> Color.White; !enabled -> Color(0xFFBBBBBB); else -> Ink })
    }
}


/** 読み取った文字を行ごとに直す（v1.0.13）。直した文字は保存し、位置・大きさ・縦横はそのまま */
@Composable
private fun OcrEditDialog(
    ocr: OcrPage,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (List<OcrLine>) -> Unit,
) {
    val texts = remember(ocr.id) { androidx.compose.runtime.mutableStateListOf(*ocr.lines.map { it.text }.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("文字を直す（${ocr.lines.size} 行）") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text("上から、読み取った順に並んでいます。（縦）は縦書きの行です。直した文字は、元の写真と同じ場所にそのまま出ます。",
                    fontSize = 12.sp, color = Color(0xFF666666))
                ocr.lines.forEachIndexed { i, l ->
                    OutlinedTextField(
                        value = texts[i], onValueChange = { texts[i] = it.replace("\n", "") },
                        label = { Text("${i + 1}" + if (l.vertical) "（縦）" else "") },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(ocr.lines.mapIndexed { i, l -> l.copy(text = texts[i]) }.filter { it.text.isNotBlank() }) }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onCopy(texts.filter { it.isNotBlank() }.joinToString("\n")) }) { Text("全部コピー") }
                TextButton(onClick = onDismiss) { Text("閉じる") }
            }
        },
    )
}
