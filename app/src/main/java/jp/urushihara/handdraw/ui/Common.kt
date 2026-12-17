package jp.urushihara.handdraw.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.urushihara.handdraw.BuildConfig
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.model.Note
import jp.urushihara.handdraw.util.ErrorReporter
import jp.urushihara.handdraw.util.copyToClipboard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 「HandDraw by Urushihara v1.0.1」など */
val APP_TITLE: String get() = "HandDraw by Urushihara v${BuildConfig.VERSION_NAME}"

val Ink = Color(0xFF1C1C1C)
val Paper = Color(0xFFFFFFFF)
val Line = Color(0xFFDDDDDD)
val Accent = Color(0xFF1A73E8)

@Composable
fun HandDrawTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Ink, onPrimary = Paper,
            secondary = Color(0xFF555555),
            background = Paper, surface = Paper, onSurface = Ink, onBackground = Ink,
            surfaceVariant = Color(0xFFF3F3F1),
            secondaryContainer = Color(0xFFE6E6E3), onSecondaryContainer = Ink,
            primaryContainer = Color(0xFFE6E6E3), onPrimaryContainer = Ink,
        ),
        content = content,
    )
}

/** アプリ名の横に「by Urushihara」とバージョン */
@Composable
fun AppTitle(modifier: Modifier = Modifier, big: Boolean = true) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = if (big) 24.sp else 18.sp)) { append("HandDraw") }
            withStyle(SpanStyle(fontSize = if (big) 15.sp else 13.sp, color = Color(0xFF555555))) {
                append("  by Urushihara  v${BuildConfig.VERSION_NAME}")
            }
        },
        modifier = modifier,
    )
}

private val dateFmt = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN)
fun formatDate(t: Long): String = dateFmt.format(Date(t))

fun toast(ctx: android.content.Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

/** エラーの全文表示（一行の要約で済ませない）。「全文をコピー」付き */
@Composable
fun ErrorDialog() {
    val text = ErrorReporter.current.value ?: return
    val ctx = LocalContext.current
    Dialog(onDismissRequest = { ErrorReporter.clear() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(0.92f).fillMaxSize(0.85f)) {
            Column(Modifier.padding(20.dp)) {
                Text("エラーが起きました", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("「全文をコピー」を押して、そのまま Claude に貼り付けてください。", fontSize = 14.sp, color = Color(0xFF555555))
                Spacer(Modifier.padding(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        copyToClipboard(ctx, "HandDraw エラー", text)
                        toast(ctx, "エラーの全文をコピーしました")
                    }) { Text("全文をコピー") }
                    OutlinedButton(onClick = { ErrorReporter.clear() }) { Text("閉じる") }
                }
                Spacer(Modifier.padding(4.dp))
                HorizontalDivider()
                SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(
                        text, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** ノートを JSON ファイルとして書き出す（保存先は本人が選ぶ） */
@Composable
fun rememberJsonExporter(): (List<Note>, String) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<List<Note>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val notes = pending
        pending = null
        if (uri != null && notes != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)!!.use { it.write(NoteRepository.exportJson(notes).toByteArray()) }
                toast(ctx, "${notes.size} 冊のノートを書き出しました")
            } catch (t: Throwable) {
                ErrorReporter.report(t, "JSON の書き出しに失敗しました")
            }
        }
    }
    return { notes, name -> pending = notes; launcher.launch(name) }
}

/** JSON ファイルからノートを読み込む */
@Composable
fun rememberJsonImporter(): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                val n = NoteRepository.importJson(text)
                toast(ctx, "$n 冊のノートを読み込みました")
            } catch (t: Throwable) {
                ErrorReporter.report(t, "JSON の読み込みに失敗しました（HandDraw で書き出した JSON か確認してください）")
            }
        }
    }
    return { launcher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
}

@Composable
fun RowSpacer() = Spacer(Modifier.width(8.dp))
