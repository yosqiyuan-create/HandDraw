package jp.urushihara.handdraw.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.model.PaperType
import jp.urushihara.handdraw.recog.HandwritingRecognizer
import jp.urushihara.handdraw.util.ErrorReporter
import jp.urushihara.handdraw.util.Prefs
import jp.urushihara.handdraw.util.Updater
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("DEPRECATION")
@Composable
fun SettingsScreen(prefs: Prefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var fingerDraws by remember { mutableStateOf(prefs.fingerDraws) }
    var museUrl by remember { mutableStateOf(prefs.museUrl) }
    var paper by remember { mutableStateOf(runCatching { PaperType.valueOf(prefs.defaultPaper) }.getOrDefault(PaperType.RULED)) }
    var showUpdate by remember { mutableStateOf(false) }
    var modelState by remember { mutableStateOf("確認中…") }
    var modelTick by remember { mutableIntStateOf(0) }
    val exporter = rememberJsonExporter()
    val importer = rememberJsonImporter()

    LaunchedEffect(modelTick) {
        modelState = try {
            if (HandwritingRecognizer.isModelReady()) "ダウンロード済み（ネットなしで変換できます）" else "まだダウンロードしていません（初回の変換時に自動で取得します）"
        } catch (t: Throwable) { "確認できませんでした: ${t.message}" }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "戻る") }
            Text("設定", fontSize = 20.sp)
        }
        HorizontalDivider(color = Line)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 8.dp)) {
            AppTitle()
            Text("手書きノート。手書きの文字は端末の中で文章に変換します（Google ML Kit）。", fontSize = 13.sp, color = Color(0xFF666666))

            SectionTitle("書き方")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("指で書く")
                    Text("オフにすると、指はページの移動だけになり、ペン（スタイラス）だけで書けます。2本指での拡大・移動はいつでも使えます。",
                        fontSize = 12.sp, color = Color(0xFF777777))
                }
                Switch(checked = fingerDraws, onCheckedChange = { fingerDraws = it; prefs.fingerDraws = it })
            }
            Text("新しいノートの用紙", modifier = Modifier.padding(top = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PaperType.entries.forEach { t ->
                    TextButton(onClick = { paper = t; prefs.defaultPaper = t.name }) {
                        Text((if (t == paper) "● " else "○ ") + t.label)
                    }
                }
            }

            SectionTitle("文字の変換")
            Text("日本語の認識モデル：$modelState", fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = {
                    modelState = "ダウンロード中…"
                    scope.launch {
                        try { HandwritingRecognizer.downloadModel() } catch (t: Throwable) { ErrorReporter.report(t, "認識モデルのダウンロードに失敗しました") }
                        modelTick++
                    }
                }) { Text("今ダウンロードする") }
            }

            SectionTitle("AI ボタン（Muse）")
            Text("AI ボタンは、そのページの文章を含んだ質問文をコピーして、ブラウザで下の場所を開きます。貼り付けと送信はご自身で行います。アプリから AI を直接呼ぶことはありません。",
                fontSize = 12.sp, color = Color(0xFF777777))
            OutlinedTextField(
                value = museUrl,
                onValueChange = { museUrl = it; prefs.museUrl = it.trim().ifEmpty { Prefs.DEFAULT_MUSE_URL } },
                label = { Text("Muse を開く URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            TextButton(onClick = { museUrl = Prefs.DEFAULT_MUSE_URL; prefs.museUrl = Prefs.DEFAULT_MUSE_URL }) { Text("初期値に戻す") }

            SectionTitle("バックアップ・移動（JSON）")
            Text("タブレット2台の間でノートを移す時や、バックアップに使います。読み込むと、今のノートに追加されます（上書きはしません）。",
                fontSize = 12.sp, color = Color(0xFF777777))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = {
                    NoteRepository.flush()
                    val name = "HandDraw_全ノート_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.JAPAN).format(Date()) + ".json"
                    exporter(NoteRepository.all(), name)
                }) { Text("全ノートを書き出す") }
                OutlinedButton(onClick = importer) { Text("JSON を読み込む") }
            }

            SectionTitle("更新")
            Text("GitHub のリリースにある最新版を確認します。上書きインストールなので、ノートは消えません。", fontSize = 12.sp, color = Color(0xFF777777))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = { showUpdate = true }) { Text("更新を確認") }
                TextButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Updater.REPO}")))
                }) { Text("説明書（README）を開く") }
            }

            SectionTitle("このアプリについて")
            AppTitle(big = false)
            Text("ノートの数：${NoteRepository.all().size} 冊", fontSize = 13.sp)
            Text("作者：Urushihara　／　無料・広告なし・課金なし", fontSize = 13.sp, modifier = Modifier.padding(bottom = 30.dp))
        }
    }
    if (showUpdate) UpdateDialog { showUpdate = false }
}
