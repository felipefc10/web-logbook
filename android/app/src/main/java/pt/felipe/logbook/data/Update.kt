package pt.felipe.logbook.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import pt.felipe.logbook.BuildConfig
import java.io.File
import java.util.concurrent.TimeUnit

/** A newer release on GitHub: its tag (v5.0.2-sync1) and the signed APK attached to it. */
data class Release(val tag: String, val apkUrl: String, val size: Long) {
    val name get() = tag.removePrefix("v")
}

/**
 * App updates from this fork's GitHub releases, like Compras' updates but with GitHub instead of Firebase App
 * Distribution: the CI attaches the signed APK to every release, the app asks GitHub for the latest one,
 * downloads it (kept alive by [UpdateService]) and hands it to Android's installer. Android only accepts it
 * over the installed app when it carries the same signature, so a changed file can't replace the app.
 * GitHub can also email each new release: Watch > Custom > Releases on the repository.
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/felipefc10/web-logbook/releases/latest"
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _available = MutableStateFlow<Release?>(null)
    /** A release newer than the installed app, once a check found one. */
    val available: StateFlow<Release?> = _available

    private val _installing = MutableStateFlow<Int?>(null)
    /** While an update downloads: the percentage done (0 until the size is known); null otherwise. */
    val installing: StateFlow<Int?> = _installing

    /** The installed version, as the release tag names it ("dev" for a local build). */
    val installed: String get() = BuildConfig.VERSION_NAME.removePrefix("v")

    /** Asks GitHub for the latest release; returns it when newer than the installed app, else null. */
    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(LATEST)
            .header("Accept", "application/vnd.github+json").header("User-Agent", "Logbook-Android").build()
        val body = http.newCall(req).execute().use { r ->
            check(r.isSuccessful) { "GitHub answered ${r.code}" }
            r.body!!.string()
        }
        parseRelease(Json.parseToJsonElement(body).jsonObject)?.takeIf { isNewer(it.tag, installed) }
    }.also { _available.value = it }

    /**
     * Downloads [r] and opens Android's installer with it. Runs for the whole app, with [UpdateService]
     * keeping it alive, so leaving the logbook doesn't restart it; a second tap while it runs does nothing.
     * [onError] gets why it failed.
     */
    fun start(ctx: Context, r: Release, onError: (String) -> Unit) {
        if (_installing.value != null) return
        val app = ctx.applicationContext
        _installing.value = 0
        runCatching { UpdateService.start(app) }
        scope.launch {
            runCatching {
                val apk = withContext(Dispatchers.IO) { download(app, r) }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", apk)
                app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { onError("Couldn't update (${it.message ?: it.javaClass.simpleName}). Try again.") }
            _installing.value = null
            runCatching { UpdateService.stop(app) }
        }
    }

    private fun download(ctx: Context, r: Release): File {
        val dir = File(ctx.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "Logbook-${r.tag}.apk")
        http.newCall(Request.Builder().url(r.apkUrl).header("User-Agent", "Logbook-Android").build()).execute().use { resp ->
            check(resp.isSuccessful) { "download answered ${resp.code}" }
            val body = resp.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: r.size
            var done = 0L
            var shown = -1
            body.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceAtMost(100) else 0
                        _installing.value = pct
                        if (pct >= shown + 5) { shown = pct; UpdateService.progress(ctx, pct) }
                    }
                }
            }
        }
        check(r.size <= 0 || out.length() == r.size) { "the download is incomplete" }
        return out
    }
}

/** The release's tag and its APK asset; null when it has no APK. */
internal fun parseRelease(o: JsonObject): Release? {
    val tag = o["tag_name"]?.jsonPrimitive?.content ?: return null
    val apk = o["assets"]?.jsonArray?.map { it.jsonObject }
        ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true } ?: return null
    val url = apk["browser_download_url"]?.jsonPrimitive?.content ?: return null
    return Release(tag, url, apk["size"]?.jsonPrimitive?.longOrNull ?: 0)
}

/**
 * Whether release [tag] is newer than [installed]: their numbers compared in order (5.0.2-sync1 < 5.0.2-sync2
 * < 5.0.3-sync1). A local build ("dev") counts as older than any release.
 */
internal fun isNewer(tag: String, installed: String): Boolean {
    fun nums(v: String) = Regex("\\d+").findAll(v).map { it.value.toLong() }.toList()
    val a = nums(tag)
    val b = nums(installed)
    if (a.isEmpty()) return false
    if (b.isEmpty()) return true
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}
