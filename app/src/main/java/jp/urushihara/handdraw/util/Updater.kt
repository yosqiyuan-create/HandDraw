package jp.urushihara.handdraw.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import jp.urushihara.handdraw.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 更新ボタン：GitHub のリリースにある最新版を確認し、新しければ APK を取ってきて上書きインストールへ案内する。
 * 署名が初版から同じなので、上書きしてもノートのデータは残る。
 */
object Updater {
    const val REPO = "yosqiyuan-create/HandDraw"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"

    /** GitHub にまだリリース（APK）が置かれていない */
    class NoReleaseException : Exception("GitHub にリリースがありません")

    class Release(val tag: String, val version: String, val apkUrl: String?, val notes: String, val pageUrl: String)

    suspend fun fetchLatest(): Release = withContext(Dispatchers.IO) {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "HandDraw-Android")
        conn.connectTimeout = 15000; conn.readTimeout = 20000
        try {
            val code = conn.responseCode
            if (code == 404) throw NoReleaseException()
            if (code != 200) {
                val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                throw IllegalStateException("GitHub から最新版の情報を取れませんでした（HTTP $code）\n$err")
            }
            val body = conn.inputStream.bufferedReader().readText()
            val o = Json.parseToJsonElement(body).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.content ?: throw IllegalStateException("tag_name がありません\n$body")
            val apk = o["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
                ?.get("browser_download_url")?.jsonPrimitive?.content
            Release(
                tag = tag,
                version = tag.trimStart('v', 'V'),
                apkUrl = apk,
                notes = o["body"]?.jsonPrimitive?.content.orEmpty(),
                pageUrl = o["html_url"]?.jsonPrimitive?.content ?: RELEASES_PAGE,
            )
        } finally {
            conn.disconnect()
        }
    }

    /** "1.10" > "1.9" のように数字ごとに比べる */
    fun isNewer(remote: String, local: String = BuildConfig.VERSION_NAME): Boolean {
        val a = remote.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val b = local.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    suspend fun download(ctx: Context, url: String, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "HandDraw-update.apk")
        var u = URL(url)
        var conn = u.openConnection() as HttpURLConnection
        var redirects = 0
        while (true) {
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "HandDraw-Android")
            conn.connectTimeout = 15000; conn.readTimeout = 30000
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location")
            if (code in 300..399 && loc != null && redirects < 6) {
                conn.disconnect()
                u = URL(u, loc); redirects++
                conn = u.openConnection() as HttpURLConnection
                continue
            }
            if (code != 200) throw IllegalStateException("APK のダウンロードに失敗しました（HTTP $code）\n$url")
            break
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) withContext(Dispatchers.Main) { onProgress(done.toFloat() / total) }
                }
            }
        }
        conn.disconnect()
        out
    }

    /** 提供元不明アプリのインストールが許可されているか */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
    }

    fun openInBrowser(ctx: Context, url: String) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
