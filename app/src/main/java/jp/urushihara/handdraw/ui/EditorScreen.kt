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
import jp.urushihara.handdraw.model.Stroke
import jp.urushihara.handdraw.recog.HandwritingRecognizer
import jp.urushihara.handdraw.recog.LineResult
import jp.urushihara.handdraw.util.AiHelper
import jp.urushihara.handdraw.util.ErrorReporter
import jp.urushihara.handdraw.util.Exporter
import jp.urushihara.handdraw.util.Prefs
import jp.urushihara.handdraw.util.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun defaultColor(p: PenType): Int = if (p == PenType.HIGHLIGHTER) HIGHLIGHT_COLORS[0] else INK_COLORS[0]

/**
 * 書く画面。
 * ボタンは横スクロールの先に隠れないよう、画面の幅に合わせて折り返して並べる（8インチの縦向きでも全部見える）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    note: Note,
    startPage: Int,
    prefs: Prefs,
    onBack: () -> Unit,
    onPages: (Int) -> Unit,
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
    var showText by remember { mutableStateOf(page.text.isNotBlank()) }
    var imageCount by remember(page.id) { mutableIntStateOf(page.images.size) }

    var eraser by remember { mutableStateOf(false) }
    var shapeMode by remember { mutableStateOf(false) }
    var pen by remember { mutableStateOf(runCatching { PenType.valueOf(prefs.lastPen) }.getOrDefault(PenType.FINE)) }
    var styleTick by remember { mutableIntStateOf(0) }
    val color = remember(pen, styleTick) { prefs.penColor(pen.name, defaultColor(pen)) }
    val level = remember(pen, styleTick) { prefs.penLevel(pen.name).coerceIn(0, 3) }
    val recent = remember(styleTick) { prefs.recentColors }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Pair<List<LineResult>, String>?>(null) }
    var rangeMode by remember { mutableStateOf(false) }
    var rangeCount by remember { mutableIntStateOf(0) }
    var imageMode by remember { mutableStateOf(false) }
    var selectedImage by remember { mutableStateOf<String?>(null) }

    var pdfMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var paperMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmImageDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var colorPicker by remember { mutableStateOf(false) }
    var aiDialog by remember { mutableStateOf(false) }
    var pdfSaved by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    var pendingPdf by remember { mutableStateOf<List<Page>?>(null) }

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

    /** 「文章にする」：範囲を囲んでいればその範囲、そうでなければページ全体 */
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
            override fun onImageSelected(id: String?) {
                selectedImage = id
            }
        }
    }

    // ツールの状態をキャンバスへ反映
    view.tool = when {
        imageMode -> InkCanvasView.Tool.IMAGE
        rangeMode -> InkCanvasView.Tool.LASSO
        eraser -> InkCanvasView.Tool.ERASER
        else -> InkCanvasView.Tool.PEN
    }
    view.pen = pen
    view.color = color
    view.strokeWidth = pen.widths[level]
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
        imageMode = false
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

    fun setText(t: String) {
        pageText = t
        page.text = t
        NoteRepository.touch(note, page)
    }

    fun pickColor(c: Int) {
        prefs.setPenColor(pen.name, c)
        eraser = false
        styleTick++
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
                    ctx.contentResolver.openOutputStream(uri, "w")!!.use { Exporter.writePdf(it, pages) }
                }
                busy = null
                pdfSaved = Exporter.describeLocation(ctx, uri) to uri
            } catch (t: Throwable) {
                busy = null
                ErrorReporter.report(t, "PDF の保存に失敗しました")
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

    Column(Modifier.fillMaxSize()) {
        // ---------- 上の帯：文章にする・範囲・ページ・写真・PDF・AI（折り返して全部見せる） ----------
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "ノート一覧へ") }
            Button(
                onClick = { convertPressed() },
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) { Text(if (rangeMode) "範囲を文章にする" else "文章にする", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            ModeButton("範囲", selected = rangeMode) {
                if (rangeMode) endRange() else { imageMode = false; rangeMode = true; rangeCount = 0; view.clearSelection() }
            }
            ModeButton(if (showText) "文章を隠す" else "文章を見る", selected = showText) { showText = !showText }
            Text(
                note.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp).clickable { renaming = true }.padding(horizontal = 6.dp, vertical = 10.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                BarButton("◀", enabled = safeIndex > 0) { goTo(safeIndex - 1) }
                Text("${safeIndex + 1} / $pageCount", fontSize = 15.sp, modifier = Modifier.clickable { onPages(safeIndex) }.padding(horizontal = 4.dp))
                BarButton("▶", enabled = safeIndex < pageCount - 1) { goTo(safeIndex + 1) }
            }
            BarButton("＋ページ") { addPage() }
            BarButton("ページ一覧") { onPages(safeIndex) }
            BarButton("↶ 戻す", enabled = canUndo) { view.undo() }
            BarButton("↷ 進む", enabled = canRedo) { view.redo() }
            BarButton("写真") {
                try { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                catch (t: Throwable) { ErrorReporter.report(t, "写真を選ぶ画面を開けませんでした") }
            }
            if (imageCount > 0) BarButton("写真を動かす", selected = imageMode) {
                if (imageMode) { imageMode = false; view.selectedImageId = null; selectedImage = null }
                else { endRange(); imageMode = true }
            }
            Box {
                BarButton("PDF ▾") { pdfMenu = true }
                DropdownMenu(expanded = pdfMenu, onDismissRequest = { pdfMenu = false }) {
                    DropdownMenuItem(text = { Text("このページを PDF で保存") }, onClick = {
                        pdfMenu = false
                        savePdf(listOf(page), Exporter.safeName(note.title) + "_p${safeIndex + 1}")
                    })
                    DropdownMenuItem(text = { Text("ノート全体を PDF で保存") }, onClick = {
                        pdfMenu = false
                        savePdf(note.pages, Exporter.safeName(note.title))
                    })
                }
            }
            BarButton("AI") { aiDialog = true }
            Box {
                BarButton("その他 ▾") { moreMenu = true }
                DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                    DropdownMenuItem(text = { Text("このページを画像（PNG）で共有") }, onClick = {
                        moreMenu = false
                        try { Exporter.shareFile(ctx, Exporter.pagePng(ctx, note, safeIndex), "image/png", "${note.title} p.${safeIndex + 1}") }
                        catch (t: Throwable) { ErrorReporter.report(t, "PNG の書き出しに失敗しました") }
                    })
                    DropdownMenuItem(text = { Text("変換した文章をコピー") }, onClick = {
                        moreMenu = false
                        if (pageText.isBlank()) toast(ctx, "まだ文章にしていません") else { copyToClipboard(ctx, note.title, pageText); toast(ctx, "コピーしました") }
                    })
                    DropdownMenuItem(text = { Text("変換した文章を共有") }, onClick = {
                        moreMenu = false
                        if (pageText.isBlank()) toast(ctx, "まだ文章にしていません") else Exporter.shareText(ctx, pageText, note.title)
                    })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("ノートの名前を変える") }, onClick = { moreMenu = false; renaming = true })
                    DropdownMenuItem(text = { Text("このページを削除", color = Color(0xFFC62828)) }, onClick = { moreMenu = false; confirmDelete = true })
                }
            }
        }
        HorizontalDivider(color = Line)

        // ---------- 下の帯：ペン・図形・色・太さ・用紙（折り返して全部見せる） ----------
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PenType.entries.forEach { p ->
                ToolChip(p.label, selected = !eraser && pen == p) {
                    eraser = false; pen = p; prefs.lastPen = p.name
                }
            }
            ToolChip("消しゴム", selected = eraser) { eraser = true }
            ToolChip(if (shapeMode) "図形：直す" else "図形：そのまま", selected = shapeMode) {
                shapeMode = !shapeMode
                toast(ctx, if (shapeMode) "丸・四角・直線・矢印を描くと、綺麗な形に直します（「戻す」で元の線に戻せます）" else "図形を直さずに、描いたままにします")
            }
            if (!eraser) {
                val palette = (if (pen == PenType.HIGHLIGHTER) HIGHLIGHT_COLORS else INK_COLORS)
                val shown = (palette + recent + listOf(color)).distinct()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    shown.forEach { c ->
                        Box(
                            Modifier.size(32.dp).padding(2.dp)
                                .background(Color(c), CircleShape)
                                .border(if (c == color) 3.dp else 1.dp, if (c == color) Accent else Color(0xFF999999), CircleShape)
                                .clickable { pickColor(c) }
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    ToolChip("色", selected = false) { colorPicker = true }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    (0..3).forEach { lv ->
                        val dot = (6 + lv * 5).dp
                        Box(
                            Modifier.size(34.dp)
                                .border(if (lv == level) 2.dp else 0.dp, if (lv == level) Accent else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable { prefs.setPenLevel(pen.name, lv); styleTick++ },
                            contentAlignment = Alignment.Center,
                        ) { Box(Modifier.size(dot).background(Color(0xFF333333), CircleShape)) }
                    }
                }
            }
            Box {
                ToolChip("用紙：${paper.label} ▾", selected = false) { paperMenu = true }
                DropdownMenu(expanded = paperMenu, onDismissRequest = { paperMenu = false }) {
                    PaperType.entries.forEach { t ->
                        DropdownMenuItem(text = { Text((if (t == paper) "● " else "　") + t.label) }, onClick = {
                            page.paper = t; paper = t
                            NoteRepository.touch(note, page); view.refreshPaper()
                        })
                    }
                    HorizontalDivider()
                    Text("背景色", fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        PAPER_COLORS.forEach { c ->
                            Box(
                                Modifier.size(34.dp).padding(3.dp)
                                    .background(Color(c), RoundedCornerShape(6.dp))
                                    .border(if (c == bg) 3.dp else 1.dp, if (c == bg) Accent else Color(0xFF999999), RoundedCornerShape(6.dp))
                                    .clickable {
                                        page.bgColor = c; bg = c
                                        NoteRepository.touch(note, page); view.refreshPaper()
                                    }
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = Line)

        if (rangeMode) {
            Banner(
                if (rangeCount > 0) "囲んだ字を選びました。上の「範囲を文章にする」を押してください。囲み直すこともできます。"
                else "変換したい字を指（ペン）でぐるっと囲んでください。絵は囲まなければ変換されません。",
            ) { TextButton(onClick = { endRange() }) { Text("範囲をやめる") } }
        }
        if (imageMode) {
            Banner(
                if (selectedImage == null) "動かしたい写真をタッチしてください。"
                else "写真をなぞって動かせます。右下の青い丸をなぞると大きさが変わります。終わったら「完了」を押すと、写真の上に字を書けます。",
            ) {
                if (selectedImage != null) TextButton(onClick = { confirmImageDelete = true }) { Text("写真を外す", color = Color(0xFFC62828)) }
                TextButton(onClick = { imageMode = false; view.selectedImageId = null; selectedImage = null }) { Text("完了") }
            }
        }

        // ---------- キャンバスと文章（見比べ表示） ----------
        Layout(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            content = {
                AndroidView(factory = { view })
                if (showText) {
                    TextPanel(
                        text = pageText,
                        onChange = { setText(it) },
                        onCopy = { if (pageText.isNotBlank()) { copyToClipboard(ctx, note.title, pageText); toast(ctx, "コピーしました") } },
                        onShare = { if (pageText.isNotBlank()) Exporter.shareText(ctx, pageText, note.title) },
                        onClose = { showText = false },
                    )
                }
            },
        ) { measurables, c ->
            val w = c.maxWidth; val h = c.maxHeight
            if (measurables.size == 1) {
                val p = measurables[0].measure(Constraints.fixed(w, h))
                layout(w, h) { p.place(0, 0) }
            } else if (w > h) {
                val cw = (w * 0.55f).toInt()
                val a = measurables[0].measure(Constraints.fixed(cw, h))
                val b = measurables[1].measure(Constraints.fixed(w - cw, h))
                layout(w, h) { a.place(0, 0); b.place(cw, 0) }
            } else {
                val ch = (h * 0.62f).toInt()
                val a = measurables[0].measure(Constraints.fixed(w, ch))
                val b = measurables[1].measure(Constraints.fixed(w, h - ch))
                layout(w, h) { a.place(0, 0); b.place(0, ch) }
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

/**
 * AI に渡す質問文を作る画面。アプリから AI は呼ばない。
 * 質問文をコピーして、ブラウザで Claude を開くところまで。貼り付けと送信は本人が行う。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiDialog(noteTitle: String, pageNo: Int, text: String, url: String, onConvert: () -> Unit, onDismiss: () -> Unit) {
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
        title = { Text("AI に聞く（Claude）") },
        text = {
            Column {
                Text("変換した文章から質問文を作ります。下の文は直せます。「コピーして Claude を開く」を押した後、Claude の入力欄に貼り付けて送信してください。",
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
            TextButton(onClick = {
                try {
                    AiHelper.copyAndOpen(ctx, prompt, url)
                    toast(ctx, "質問文をコピーしました。Claude の入力欄に貼り付けて送信してください")
                    onDismiss()
                } catch (e: ActivityNotFoundException) {
                    ErrorReporter.report(e, "ブラウザを開けませんでした（質問文はコピー済みです）")
                } catch (t: Throwable) {
                    ErrorReporter.report(t, "AI ボタンの処理に失敗しました")
                }
            }) { Text("コピーして Claude を開く") }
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
    Column(Modifier.fillMaxSize().background(Color(0xFFF6F6F3)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("変換した文章", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onCopy) { Text("コピー") }
            TextButton(onClick = onShare) { Text("共有") }
            TextButton(onClick = onClose) { Text("閉じる") }
        }
        if (text.isBlank()) {
            Text("まだ文章にしていません。上の「文章にする」を押すと、ここに文章が出ます。",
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
private fun ToolChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (selected) Ink else Color.Transparent, RoundedCornerShape(18.dp))
            .border(1.dp, if (selected) Ink else Color(0xFFBBBBBB), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 15.sp, color = if (selected) Color.White else Ink)
    }
}
