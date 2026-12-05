package jp.urushihara.handdraw.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.urushihara.handdraw.recog.LineResult
import jp.urushihara.handdraw.util.copyToClipboard

/**
 * 認識結果の確認。行ごとに候補を並べ、本人が選ぶ（誤認識対策）。
 * 下の文章はそのまま直せる。
 */
@Composable
fun ConvertDialog(
    lines: List<LineResult>,
    rangeLabel: String,
    hasExisting: Boolean,
    onDismiss: () -> Unit,
    onApply: (text: String, append: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val choice = remember { mutableStateListOf(*Array(lines.size) { 0 }) }
    fun build() = lines.indices.joinToString("\n") { lines[it].candidates[choice[it]] }
    var text by remember { mutableStateOf(build()) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(0.94f).fillMaxSize(0.9f)) {
            Column(Modifier.padding(18.dp)) {
                Text("文章にする（$rangeLabel）", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("行ごとに候補を選べます（左ほど確からしい候補）。下の文章は直接直せます。",
                    fontSize = 13.sp, color = Color(0xFF666666))
                Spacer(Modifier.padding(4.dp))
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(lines) { i, line ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            Text("${i + 1}行", fontSize = 12.sp, color = Color(0xFF888888), modifier = Modifier.width(36.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(line.candidates) { k, c ->
                                    FilterChip(
                                        selected = choice[i] == k,
                                        onClick = { choice[i] = k; text = build() },
                                        label = { Text(c, fontSize = 16.sp) },
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = Line)
                    }
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text("変換した文章（編集できます）") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp).padding(top = 8.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { onApply(text, false) }) { Text(if (hasExisting) "置き換えて保存" else "保存") }
                    if (hasExisting) OutlinedButton(onClick = { onApply(text, true) }) { Text("今の文章の後ろに追加") }
                    TextButton(onClick = { copyToClipboard(ctx, "HandDraw", text); toast(ctx, "コピーしました") }) { Text("コピー") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("やめる") }
                }
            }
        }
    }
}
