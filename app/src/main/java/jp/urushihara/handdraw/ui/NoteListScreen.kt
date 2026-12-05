package jp.urushihara.handdraw.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.data.SearchHit
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.Page
import jp.urushihara.handdraw.model.PaperType
import jp.urushihara.handdraw.util.Exporter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** ノート一覧：シンプルなリスト（タイトルと更新日）。上に検索。 */
@Composable
fun NoteListScreen(
    defaultPaper: PaperType,
    onOpen: (Note, Int) -> Unit,
    onPages: (Note) -> Unit,
    onSettings: () -> Unit,
) {
    @Suppress("UNUSED_VARIABLE") val rev = NoteRepository.revision
    var query by rememberSaveable { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Note?>(null) }
    var deleting by remember { mutableStateOf<Note?>(null) }
    val exporter = rememberJsonExporter()
    val importer = rememberJsonImporter()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AppTitle(Modifier.weight(1f))
            TextButton(onClick = { showUpdate = true }) { Text("更新") }
            TextButton(onClick = onSettings) { Text("設定") }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true,
            placeholder = { Text("書いた言葉でノートとページを探す") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "検索") },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "消す") } },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { showNew = true }) { Text("＋ 新しいノート") }
            OutlinedButton(onClick = importer) { Text("JSON を読み込む") }
        }
        HorizontalDivider(color = Line)

        if (query.isNotBlank()) {
            val hits = NoteRepository.search(query)
            if (hits.isEmpty()) {
                Text("見つかりませんでした。\n※ 検索できるのは「文章にする」で変換した文字とノート名です。",
                    Modifier.padding(20.dp), color = Color(0xFF666666))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(hits, key = { it.note.id + "/" + it.pageIndex + "/" + it.inTitle }) { h ->
                    SearchRow(h, query) { onOpen(h.note, h.pageIndex) }
                    HorizontalDivider(color = Line)
                }
            }
        } else {
            val notes = NoteRepository.all()
            if (notes.isEmpty()) {
                Text("ノートはまだありません。「＋ 新しいノート」から始めましょう。", Modifier.padding(20.dp), color = Color(0xFF666666))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(notes, key = { it.id }) { n ->
                    NoteRow(
                        n,
                        onClick = {
                            val last = n.pages.indices.maxByOrNull { n.pages[it].updatedAt } ?: 0
                            onOpen(n, last)
                        },
                        onPages = { onPages(n) },
                        onRename = { renaming = n },
                        onExport = { exporter(listOf(n), Exporter.safeName(n.title) + ".json") },
                        onDelete = { deleting = n },
                    )
                    HorizontalDivider(color = Line)
                }
            }
        }
    }

    if (showNew) {
        val def = remember { "ノート " + SimpleDateFormat("yyyy/MM/dd", Locale.JAPAN).format(Date()) }
        TitleDialog("新しいノート", def, onDismiss = { showNew = false }) { title ->
            showNew = false
            val n = NoteRepository.create(title)
            n.pages = listOf(Page(paper = defaultPaper))
            onOpen(n, 0)
        }
    }
    renaming?.let { n ->
        TitleDialog("ノートの名前", n.title, onDismiss = { renaming = null }) { t ->
            n.title = t; NoteRepository.touch(n); renaming = null
        }
    }
    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("ノートを削除") },
            text = { Text("「${n.title}」（${n.pages.size} ページ）を削除します。元に戻せません。") },
            confirmButton = { TextButton(onClick = { NoteRepository.delete(n.id); deleting = null }) { Text("削除する", color = Color(0xFFC62828)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("やめる") } },
        )
    }
    if (showUpdate) UpdateDialog { showUpdate = false }
}

@Composable
private fun NoteRow(n: Note, onClick: () -> Unit, onPages: () -> Unit, onRename: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(n.title, fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${formatDate(n.updatedAt)}　${n.pages.size} ページ", fontSize = 13.sp, color = Color(0xFF777777))
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "メニュー") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("ページ一覧") }, onClick = { menu = false; onPages() })
                DropdownMenuItem(text = { Text("名前を変える") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("JSON で書き出す") }, onClick = { menu = false; onExport() })
                DropdownMenuItem(text = { Text("削除", color = Color(0xFFC62828)) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun SearchRow(h: SearchHit, query: String, onClick: () -> Unit) {
    val word = query.trim().split(Regex("\\s+")).first()
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(
            if (h.inTitle) h.note.title else "${h.note.title}　p.${h.pageIndex + 1}",
            fontSize = 17.sp, fontWeight = FontWeight.Medium,
        )
        if (!h.inTitle) Text(highlight(h.snippet, word), fontSize = 14.sp, color = Color(0xFF444444), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("更新 ${formatDate(h.note.pages.getOrNull(h.pageIndex)?.updatedAt ?: h.note.updatedAt)}", fontSize = 12.sp, color = Color(0xFF888888))
    }
}

private fun highlight(text: String, word: String) = buildAnnotatedString {
    var i = 0
    while (true) {
        val j = if (word.isEmpty()) -1 else text.indexOf(word, i, ignoreCase = true)
        if (j < 0) { append(text.substring(i)); break }
        append(text.substring(i, j))
        withStyle(SpanStyle(background = Color(0xFFFFF176), fontWeight = FontWeight.Bold)) { append(text.substring(j, j + word.length)) }
        i = j + word.length
    }
}

@Composable
fun TitleDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onOk(text.trim().ifEmpty { initial }) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}
