package jp.urushihara.handdraw

import android.app.Application
import android.content.Intent
import jp.urushihara.handdraw.data.NoteRepository
import jp.urushihara.handdraw.util.ErrorReporter
import java.io.File
import kotlin.system.exitProcess

class HandDrawApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // エラー画面用の別プロセスでは何もしない
        if (processName().endsWith(":error")) return

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, t ->
            try {
                val text = ErrorReporter.format(t, "アプリが異常終了しました（スレッド: ${thread.name}）")
                File(filesDir, CRASH_FILE).writeText(text)
                NoteRepository.flush()
                startActivity(Intent(this, ErrorActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            } catch (_: Throwable) {
                previous?.uncaughtException(thread, t)
            }
            android.os.Process.killProcess(android.os.Process.myPid())
            exitProcess(10)
        }
        NoteRepository.init(this)
    }

    private fun processName(): String = try {
        File("/proc/self/cmdline").readText().trim { it <= ' ' || it == '\u0000' }
    } catch (_: Throwable) { "" }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
