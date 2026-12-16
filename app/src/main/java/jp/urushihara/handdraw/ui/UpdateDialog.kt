package jp.urushihara.handdraw.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.unit.dp
import jp.urushihara.handdraw.BuildConfig
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.util.ErrorReporter
import jp.urushihara.handdraw.util.Updater
import kotlinx.coroutines.launch
import java.io.File

private sealed interface UpState {
    data object Checking : UpState
    data object UpToDate : UpState
    class Available(val r: Updater.Release) : UpState
    data object NoRelease : UpState
    data object Downloading : UpState
    class Ready(val file: File) : UpState
}

/** 「更新」ボタンの流れ：確認 → ダウンロード → 上書きインストールへ */
@Composable
fun UpdateDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpState>(UpState.Checking) }
    var progress by remember { mutableFloatStateOf(0f) }
    // 設定画面から戻った時に「許可済みか」を見直す
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val canInstall = remember(tick, state) { Updater.canInstall(ctx) }

    LaunchedEffect(Unit) {
        try {
            val r = Updater.fetchLatest()
            state = if (Updater.isNewer(r.version)) UpState.Available(r) else UpState.UpToDate
        } catch (_: Updater.NoReleaseException) {
            state = UpState.NoRelease
        } catch (t: Throwable) {
            onDismiss()
            ErrorReporter.report(t, "更新の確認に失敗しました（ネットにつながっているか確認してください）")
        }
    }

    fun startDownload(r: Updater.Release) {
        val url = r.apkUrl ?: run { Updater.openInBrowser(ctx, r.pageUrl); onDismiss(); return }
        state = UpState.Downloading
        scope.launch {
            try {
                NoteRepository.flush()
                val f = Updater.download(ctx, url) { progress = it }
                state = UpState.Ready(f)
            } catch (t: Throwable) {
                onDismiss()
                ErrorReporter.report(t, "新しい版の APK を取得できませんでした")
            }
        }
    }

    val s = state
    AlertDialog(
        onDismissRequest = { if (s !is UpState.Downloading) onDismiss() },
        title = { Text("更新") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when (s) {
                    UpState.Checking -> { Text("GitHub で最新版を確認しています…"); CircularProgressIndicator(Modifier.padding(top = 12.dp)) }
                    UpState.UpToDate -> Text("最新版です（v${BuildConfig.VERSION_NAME}）。")
                    UpState.NoRelease -> Text("GitHub には新しい版がまだ置かれていません（今は v${BuildConfig.VERSION_NAME}）。\n新しい版は ZIP に入っている HandDraw-v….apk をタブレットに送ってインストールしてください。上書きインストールなので、ノートはそのまま残ります。")
                    is UpState.Available -> {
                        Text("新しい版 v${s.r.version} があります（今は v${BuildConfig.VERSION_NAME}）。")
                        Text("上書きインストールしても、ノートはそのまま残ります。", Modifier.padding(top = 6.dp))
                        if (s.r.notes.isNotBlank()) {
                            Text(s.r.notes, Modifier.padding(top = 10.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState()))
                        }
                    }
                    UpState.Downloading -> {
                        Text("ダウンロードしています…")
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                    }
                    is UpState.Ready -> {
                        if (canInstall) {
                            Text("ダウンロードできました。「インストール」を押し、次の画面でも「インストール」（または「更新」）を押してください。")
                        } else {
                            Text("最初の1回だけ、このアプリに「提供元不明のアプリのインストール」を許可する必要があります。\n「許可の設定を開く」→「この提供元のアプリを許可」をオン → 戻って「インストール」を押してください。")
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (s) {
                is UpState.Available -> TextButton(onClick = { startDownload(s.r) }) { Text("ダウンロードして更新") }
                is UpState.Ready -> {
                    if (canInstall) TextButton(onClick = { Updater.install(ctx, s.file) }) { Text("インストール") }
                    else TextButton(onClick = { Updater.openInstallPermissionSettings(ctx) }) { Text("許可の設定を開く") }
                }
                UpState.UpToDate, UpState.NoRelease -> TextButton(onClick = onDismiss) { Text("OK") }
                else -> {}
            }
        },
        dismissButton = {
            when (s) {
                is UpState.Ready -> Column {
                    if (!canInstall) TextButton(onClick = { Updater.install(ctx, s.file) }) { Text("インストール") }
                    TextButton(onClick = onDismiss) { Text("閉じる") }
                }
                is UpState.Available -> TextButton(onClick = onDismiss) { Text("あとで") }
                UpState.Downloading, UpState.UpToDate, UpState.NoRelease -> {}
                else -> TextButton(onClick = onDismiss) { Text("閉じる") }
            }
        },
    )
}
