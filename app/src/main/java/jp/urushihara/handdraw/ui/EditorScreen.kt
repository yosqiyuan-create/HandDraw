package jp.urushihara.handdraw.ui

import androidx.compose.foundation.layout.PaddingValues

import androidx.compose.material3.OutlinedButton

import androidx.compose.material3.ButtonDefaults

import androidx.compose.material3.Button

import android.content.ActivityNotFoundException
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.ink.InkCanvasView
import jp.urushihara.handdraw.model.HIGHLIGHT_COLORS
import jp.urushihara.handdraw.model.INK_COLORS
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.PAPER_COLORS
import jp.urushihara.handdraw.model.Page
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
import kotlinx.coroutines.launch

private fun defaultColor(p: PenType): Int = if (p == PenType.HIGHLIGHTER) HIGHLIGHT_COLORS[0] else INK_COLORS[0]

@Suppress("DEPRECATION")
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
    var showText by remember { mutableStateOf(note.pages[startPage.coerceIn(0, note.pages.size - 1)].text.isNotBlank()) }

    var eraser by remember { mutableStateOf(false) }
    var pen by remember { mutableStateOf(runCatching { PenType.valueOf(prefs.lastPen) }.getOrDefault(PenType.FINE)) }
    var styleTick by remember { mutableIntStateOf(0) }
    val color = remember(pen, styleTick) { prefs.penColor(pen.name, defaultColor(pen)) }
    val level = remember(pen, styleTick) { prefs.penLevel(pen.name).coerceIn(0, 3) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Pair<List<LineResult>, String>?>(null) }
    var lassoMode by remember { mutableStateOf(false) }

    var convertMenu by remember { mutableStateOf(false) }
    var aiMenu by remember { mutableStateOf(false) }
    var aiNoText by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var paperMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    val currentPage by rememberUpdatedState(page)
    val view = remember { InkCanvasView(ctx) }

    fun runConvert(strokes: List<Stroke>, label: String) {
        val target = HandwritingRecognizer.textStrokes(strokes)
        if (target.isEmpty()) {
            toast(ctx, if (label == "ページ全体") "このページには変換する文字がありません" else "囲んだ中に文字がありません")
            view.clearSelection()
            return
        }
        scope.launch {
            try {
                busy = "準備しています…"
                if (!HandwritingRecognizer.isModelReady()) {
                    busy = "日本語の手書き認識モデルをダウンロードしています。\n（初回だけ。約20MB。ネット接続が必要です）"
                    HandwritingRecognizer.downloadModel()
                }
                busy = "文字を読み取っています…"
                val lines = HandwritingRecognizer.recognize(target)
                busy = null
                if (lines.isEmpty()) { toast(ctx, "文字として読み取れませんでした"); view.clearSelection() }
                else result = lines to label
            } catch (t: Throwable) {
                busy = null
                view.clearSelection()
                ErrorReporter.report(t, "文章への変換に失敗しました（初回は認識モデルのダウンロードにネット接続が必要です）")
            }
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
                lassoMode = false
                view.tool = InkCanvasView.Tool.PEN
                runConvert(selected, "選んだ範囲")
            }
        }
    }

    // ツールの状態をキャンバスへ反映
    view.tool = when {
        lassoMode -> InkCanvasView.Tool.LASSO
        eraser -> InkCanvasView.Tool.ERASER
        else -> InkCanvasView.Tool.PEN
    }
    view.pen = pen
    view.color = color
    view.strokeWidth = pen.widths[level]
    view.fingerDraws = prefs.fingerDraws
    prefs.applyTo(view.palm)
    view.invalidate()

    LaunchedEffect(page.id) {
        view.setPage(page)
        canUndo = false; canRedo = false
    }
    DisposableEffect(Unit) { onDispose { NoteRepository.flush() } }

    fun goTo(i: Int) {
        if (i !in note.pages.indices) return
        NoteRepository.flush()
        lassoMode = false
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

    fun openAi(kind: AiHelper.Kind) {
        try {
            val prompt = AiHelper.buildPrompt(kind, note.title, safeIndex + 1, pageText)
            AiHelper.copyAndOpen(ctx, prompt, prefs.museUrl)
            toast(ctx, "質問文をコピーしました。Muse に貼り付けて送信してください")
        } catch (e: ActivityNotFoundException) {
            ErrorReporter.report(e, "ブラウザを開けませんでした（質問文はコピー済みです）")
        } catch (t: Throwable) {
            ErrorReporter.report(t, "AI ボタンの処理に失敗しました")
        }
    }

    Column(Modifier.fillMaxSize()) {
        // ---------- 上の帯：戻る・ページ・変換・AI ----------
        // 「文章にする」は画面が狭くても隠れないよう、横スクロールの外（左端）に固定で置く
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "ノート一覧へ") }
            Button(
                onClick = { runConvert(view.strokes, "ページ全体") },
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) { Text("文章にする", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(
                onClick = { showText = !showText },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) { Text(if (showText) "文章を隠す" else "文章を見る", fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                note.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(170.dp).clickable { renaming = true },
            )
            BarButton("◀", enabled = safeIndex > 0) { goTo(safeIndex - 1) }
            Text("${safeIndex + 1} / $pageCount", fontSize = 15.sp, modifier = Modifier.clickable { onPages(safeIndex) }.padding(horizontal = 4.dp))
            BarButton("▶", enabled = safeIndex < pageCount - 1) { goTo(safeIndex + 1) }
            BarButton("＋ページ") { addPage() }
            BarButton("ページ一覧") { onPages(safeIndex) }
            Spacer(Modifier.width(8.dp))
            BarButton("↶ 戻す", enabled = canUndo) { view.undo() }
            BarButton("↷ 進む", enabled = canRedo) { view.redo() }
            Spacer(Modifier.width(8.dp))
            BarButton("範囲を選んで変換") { lassoMode = true }
            Box {
                BarButton("AI") { if (pageText.isBlank()) aiNoText = true else aiMenu = true }
                DropdownMenu(expanded = aiMenu, onDismissRequest = { aiMenu = false }) {
                    Text("質問文をコピーして Muse を開きます", fontSize = 12.sp, color = Color(0xFF777777), modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    AiHelper.Kind.entries.forEach { k ->
                        DropdownMenuItem(text = { Text(k.label) }, onClick = { aiMenu = false; openAi(k) })
                    }
                }
            }
            Box {
                BarButton("書き出し ▾") { moreMenu = true }
                DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                    DropdownMenuItem(text = { Text("このページを画像（PNG）で共有") }, onClick = {
                        moreMenu = false
                        try { Exporter.shareFile(ctx, Exporter.pagePng(ctx, note, safeIndex), "image/png", "${note.title} p.${safeIndex + 1}") }
                        catch (t: Throwable) { ErrorReporter.report(t, "PNG の書き出しに失敗しました") }
                    })
                    DropdownMenuItem(text = { Text("このページを PDF で共有") }, onClick = {
                        moreMenu = false
                        try { Exporter.shareFile(ctx, Exporter.pdf(ctx, note, listOf(page), Exporter.safeName(note.title) + "_p${safeIndex + 1}"), "application/pdf", note.title) }
                        catch (t: Throwable) { ErrorReporter.report(t, "PDF の書き出しに失敗しました") }
                    })
                    DropdownMenuItem(text = { Text("ノート全体を PDF で共有") }, onClick = {
                        moreMenu = false
                        try { Exporter.shareFile(ctx, Exporter.pdf(ctx, note, note.pages, Exporter.safeName(note.title)), "application/pdf", note.title) }
                        catch (t: Throwable) { ErrorReporter.report(t, "PDF の書き出しに失敗しました") }
                    })
                    HorizontalDivider()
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
        }
        HorizontalDivider(color = Line)

        // ---------- 下の帯：ペン・色・太さ・用紙 ----------
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PenType.entries.forEach { p ->
                ToolChip(p.label, selected = !eraser && pen == p) {
                    eraser = false; pen = p; prefs.lastPen = p.name
                }
            }
            ToolChip("消しゴム", selected = eraser) { eraser = true }
            Spacer(Modifier.width(10.dp))
            if (!eraser) {
                val palette = if (pen == PenType.HIGHLIGHTER) HIGHLIGHT_COLORS else INK_COLORS
                palette.forEach { c ->
                    Box(
                        Modifier.size(30.dp).padding(2.dp)
                            .background(Color(c), CircleShape)
                            .border(if (c == color) 3.dp else 1.dp, if (c == color) Accent else Color(0xFF999999), CircleShape)
                            .clickable { prefs.setPenColor(pen.name, c); styleTick++ }
                    )
                }
                Spacer(Modifier.width(10.dp))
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
            Spacer(Modifier.width(10.dp))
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

        if (lassoMode) {
            Row(
                Modifier.fillMaxWidth().background(Color(0xFFE8F0FE)).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("変換したい文字を指（ペン）でぐるっと囲んでください。絵は囲まなければ変換されません。", Modifier.weight(1f), fontSize = 14.sp)
                TextButton(onClick = { lassoMode = false; view.clearSelection() }) { Text("やめる") }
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
                val ch = (h * 0.6f).toInt()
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
            title = { Text("文章にする") },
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
            onDismiss = { result = null; view.clearSelection() },
            onApply = { text, append ->
                setText(if (append && pageText.isNotBlank()) pageText.trimEnd() + "\n" + text else text)
                result = null
                view.clearSelection()
                showText = true
            },
        )
    }
    if (aiNoText) {
        AlertDialog(
            onDismissRequest = { aiNoText = false },
            title = { Text("AI に聞く") },
            text = { Text("このページはまだ文章にしていません。先に手書きを文章にすると、その文章を含んだ質問文を作れます。") },
            confirmButton = { TextButton(onClick = { aiNoText = false; runConvert(view.strokes, "ページ全体") }) { Text("ページ全体を文章にする") } },
            dismissButton = { TextButton(onClick = { aiNoText = false }) { Text("やめる") } },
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
