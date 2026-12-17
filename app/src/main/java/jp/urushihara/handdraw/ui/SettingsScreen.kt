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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.viewinterop.AndroidView
import jp.urushihara.handdraw.ink.TouchMeterView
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
                    Text("オフにすると、指はページの移動だけになり、端末がペンと認識するペン（アクティブペン）だけで書けます。静電式のペン（端末からは指と同じに見えるペン）を使う時はオンのままにしてください。",
                        fontSize = 12.sp, color = Color(0xFF777777))
                }
                Switch(checked = fingerDraws, onCheckedChange = { fingerDraws = it; prefs.fingerDraws = it })
            }
            PalmSettings(prefs)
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

            SectionTitle("AI ボタン（Claude）")
            Text("AI ボタンは、そのページの文章を含んだ質問文をコピーして、ブラウザで下の場所を開きます。貼り付けと送信はご自身で行います。アプリから AI を直接呼ぶことはありません。",
                fontSize = 12.sp, color = Color(0xFF777777))
            OutlinedTextField(
                value = museUrl,
                onValueChange = { museUrl = it; prefs.museUrl = it.trim().ifEmpty { Prefs.DEFAULT_MUSE_URL } },
                label = { Text("AI を開く URL（初期値は Claude）") },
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


/** 手のひら対策の設定（静電式ペンは指と区別できないので、大きさと場所で見分ける） */
@Composable
private fun PalmSettings(prefs: Prefs) {
    var sizeCheck by remember { mutableStateOf(prefs.palmSizeCheck) }
    var maxMm by remember { mutableFloatStateOf(prefs.palmMaxMm) }
    var measured by remember { mutableFloatStateOf(-1f) }
    var guardOn by remember { mutableStateOf(prefs.guardOn) }
    var right by remember { mutableStateOf(prefs.rightHanded) }
    var gw by remember { mutableIntStateOf(prefs.guardWidthPct) }
    var gh by remember { mutableIntStateOf(prefs.guardHeightPct) }

    SectionTitle("手のひら対策")
    Text("書いている途中に増えた2つ目以降のタッチ（手のひら・指）は、いつも無視します。" +
        "書き始めとほぼ同時に2本指を置いた時だけ、2本指の拡大・移動になります。",
        fontSize = 12.sp, color = Color(0xFF777777))

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("大きいタッチは描かない")
            Text("タッチを置いた瞬間の大きさが下の値より大きい時は、手のひらとみなして線を引きません。書き始めた線は、途中で接触が大きくなっても消しません。",
                fontSize = 12.sp, color = Color(0xFF777777))
        }
        Switch(checked = sizeCheck, onCheckedChange = { sizeCheck = it; prefs.palmSizeCheck = it })
    }
    Text("しきい値：${"%.0f".format(maxMm)} mm より大きいタッチは描かない", modifier = Modifier.padding(top = 6.dp))
    Slider(
        value = maxMm, onValueChange = { maxMm = Math.round(it).toFloat(); prefs.palmMaxMm = maxMm },
        valueRange = 4f..40f, steps = 35, enabled = sizeCheck,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (measured < 0f) "試し書き欄で測った大きさ：まだ測っていません"
            else if (measured == 0f) "試し書き欄で測った大きさ：この端末は大きさを報告しません（大きさでの判定は効きません）"
            else "試し書き欄で測った大きさ：${"%.1f".format(measured)} mm",
            fontSize = 13.sp, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { maxMm = Prefs.DEFAULT_PALM_MM; prefs.palmMaxMm = maxMm }) { Text("初期値（${Prefs.DEFAULT_PALM_MM.toInt()} mm）") }
    }
    Text("合わせ方：下の欄にペンを置いた時の大きさと、手のひらを置いた時の大きさを見て、その間にしきい値を合わせてください。ペンが赤くなる時はしきい値を上げます。",
        fontSize = 12.sp, color = Color(0xFF777777))
    AndroidView(
        factory = { c -> TouchMeterView(c).apply { onMeasured = { measured = it } } },
        update = { v -> v.maxMm = maxMm; v.sizeCheck = sizeCheck; v.invalidate() },
        modifier = Modifier.fillMaxWidth().height(180.dp).padding(top = 6.dp),
    )

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("手を置く範囲を使う")
            Text("書く手の側の下の隅を「描かない範囲」にします。ここで始まったタッチは線になりません（ノートの画面に点線で表示されます）。",
                fontSize = 12.sp, color = Color(0xFF777777))
        }
        Switch(checked = guardOn, onCheckedChange = { guardOn = it; prefs.guardOn = it })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = { right = true; prefs.rightHanded = true }) { Text((if (right) "● " else "○ ") + "右手で書く（右下に手を置く）") }
        TextButton(onClick = { right = false; prefs.rightHanded = false }) { Text((if (!right) "● " else "○ ") + "左手で書く（左下に手を置く）") }
    }
    Text("範囲の幅：画面の $gw %")
    Slider(value = gw.toFloat(), onValueChange = { gw = Math.round(it); prefs.guardWidthPct = gw },
        valueRange = 10f..70f, steps = 11, enabled = guardOn)
    Text("範囲の高さ：画面の $gh %")
    Slider(value = gh.toFloat(), onValueChange = { gh = Math.round(it); prefs.guardHeightPct = gh },
        valueRange = 10f..70f, steps = 11, enabled = guardOn)
}
