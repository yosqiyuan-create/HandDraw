package jp.urushihara.handdraw.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.ink.InkRenderer
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.model.PAGE_H
import jp.urushihara.handdraw.model.PAGE_W
import jp.urushihara.handdraw.model.Page

/** ページ一覧：サムネイルで並べ、開く・追加・削除・並べ替え */
@Suppress("DEPRECATION")
@Composable
fun PagesScreen(note: Note, onBack: () -> Unit, onOpen: (Int) -> Unit) {
    @Suppress("UNUSED_VARIABLE") val rev = NoteRepository.revision
    var deleting by remember { mutableStateOf<Int?>(null) }

    fun setPages(list: List<Page>) { note.pages = list; NoteRepository.touch(note) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "戻る") }
            Column(Modifier.weight(1f)) {
                Text(note.title, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${note.pages.size} ページ　更新 ${formatDate(note.updatedAt)}", fontSize = 12.sp, color = Color(0xFF777777))
            }
            TextButton(onClick = {
                val last = note.pages.lastOrNull()
                setPages(note.pages + Page(paper = last?.paper ?: jp.urushihara.handdraw.model.PaperType.RULED, bgColor = last?.bgColor ?: 0xFFFFFFFF.toInt()))
            }) { Text("＋ ページを追加") }
        }
        HorizontalDivider(color = Line)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(note.pages, key = { _, p -> p.id }) { i, p ->
                PageThumb(
                    page = p, index = i, count = note.pages.size,
                    onClick = { onOpen(i) },
                    onMove = { d ->
                        val l = note.pages.toMutableList()
                        val j = (i + d).coerceIn(0, l.size - 1)
                        if (j != i) { val t = l.removeAt(i); l.add(j, t); setPages(l) }
                    },
                    onDelete = { deleting = i },
                )
            }
        }
    }

    deleting?.let { i ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("ページを削除") },
            text = { Text("${i + 1} ページ目を削除します。元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    val l = note.pages.toMutableList()
                    if (i in l.indices) l.removeAt(i)
                    if (l.isEmpty()) l.add(Page())
                    setPages(l); deleting = null
                }) { Text("削除する", color = Color(0xFFC62828)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("やめる") } },
        )
    }
}

@Composable
private fun PageThumb(page: Page, index: Int, count: Int, onClick: () -> Unit, onMove: (Int) -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val bmp = remember(page.id, page.updatedAt, page.strokes, page.paper, page.bgColor) {
        InkRenderer.renderBitmap(page, 300).asImageBitmap()
    }
    Column(Modifier.padding(8.dp)) {
        Image(
            bmp, contentDescription = "${index + 1} ページ",
            modifier = Modifier.fillMaxWidth().aspectRatio(PAGE_W / PAGE_H)
                .border(1.dp, Color(0xFFBBBBBB)).clickable(onClick = onClick),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}", Modifier.weight(1f).padding(start = 4.dp), fontSize = 15.sp)
            if (page.text.isNotBlank()) Text("文", fontSize = 12.sp, color = Color(0xFF1A73E8))
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "メニュー") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("開く") }, onClick = { menu = false; onClick() })
                    if (index > 0) DropdownMenuItem(text = { Text("先頭へ") }, onClick = { menu = false; onMove(-count) })
                    if (index > 0) DropdownMenuItem(text = { Text("前へ移動") }, onClick = { menu = false; onMove(-1) })
                    if (index < count - 1) DropdownMenuItem(text = { Text("後ろへ移動") }, onClick = { menu = false; onMove(1) })
                    if (index < count - 1) DropdownMenuItem(text = { Text("最後へ") }, onClick = { menu = false; onMove(count) })
                    DropdownMenuItem(text = { Text("削除", color = Color(0xFFC62828)) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}
