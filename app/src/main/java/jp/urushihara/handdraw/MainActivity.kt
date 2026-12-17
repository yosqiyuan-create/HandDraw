package jp.urushihara.handdraw

import android.os.Bundle
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.model.PaperType
import jp.urushihara.handdraw.ui.EditorScreen
import jp.urushihara.handdraw.ui.ErrorDialog
import jp.urushihara.handdraw.ui.HandDrawTheme
import jp.urushihara.handdraw.ui.NoteListScreen
import jp.urushihara.handdraw.ui.PagesScreen
import jp.urushihara.handdraw.ui.SettingsScreen
import jp.urushihara.handdraw.util.ErrorReporter
import jp.urushihara.handdraw.util.Prefs
import java.io.File

private sealed interface Screen {
    data object List : Screen
    data class Settings(val noteId: String? = null, val page: Int = 0) : Screen
    data class Editor(val noteId: String, val page: Int) : Screen
    data class Pages(val noteId: String, val fromEditorPage: Int?) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 開く度に「手を置く範囲」は入った状態から始める（前回切ったままにしない）
        if (savedInstanceState == null) jp.urushihara.handdraw.util.Prefs.sessionGuardOn = true
        // 前回の異常終了の内容が残っていれば、全文を出す
        val crash = File(filesDir, HandDrawApp.CRASH_FILE)
        if (crash.exists()) {
            ErrorReporter.current.value = "前回、アプリが異常終了しました。\n\n" + crash.readText()
            crash.delete()
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.BLACK),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.WHITE, AndroidColor.BLACK),
        )
        setContent {
            HandDrawTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) { App() }
                    ErrorDialog()
                }
            }
        }
    }

    override fun onPause() {
        NoteRepository.flush()
        super.onPause()
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var screen by remember { mutableStateOf<Screen>(Screen.List) }

    BackHandler(enabled = screen != Screen.List) {
        val s = screen
        screen = when (s) {
            is Screen.Pages -> if (s.fromEditorPage != null) Screen.Editor(s.noteId, s.fromEditorPage) else Screen.List
            is Screen.Settings -> if (s.noteId != null) Screen.Editor(s.noteId, s.page) else Screen.List
            else -> Screen.List
        }
    }

    when (val s = screen) {
        Screen.List -> NoteListScreen(
            defaultPaper = runCatching { PaperType.valueOf(prefs.defaultPaper) }.getOrDefault(PaperType.RULED),
            onOpen = { n, p -> screen = Screen.Editor(n.id, p) },
            onPages = { n -> screen = Screen.Pages(n.id, null) },
            onSettings = { screen = Screen.Settings() },
        )
        is Screen.Settings -> SettingsScreen(prefs, onBack = {
            screen = if (s.noteId != null && NoteRepository.get(s.noteId) != null) Screen.Editor(s.noteId, s.page) else Screen.List
        })
        is Screen.Editor -> {
            val note = NoteRepository.get(s.noteId)
            if (note == null) { screen = Screen.List; return }
            key(s.noteId) {
                EditorScreen(
                    note = note, startPage = s.page, prefs = prefs,
                    onBack = { screen = Screen.List },
                    onPages = { i -> screen = Screen.Pages(note.id, i) },
                    onAppSettings = { i -> screen = Screen.Settings(note.id, i) },
                )
            }
        }
        is Screen.Pages -> {
            val note = NoteRepository.get(s.noteId)
            if (note == null) { screen = Screen.List; return }
            PagesScreen(
                note = note,
                onBack = { screen = if (s.fromEditorPage != null) Screen.Editor(note.id, s.fromEditorPage.coerceAtMost(note.pages.size - 1)) else Screen.List },
                onOpen = { i -> screen = Screen.Editor(note.id, i) },
            )
        }
    }
}
