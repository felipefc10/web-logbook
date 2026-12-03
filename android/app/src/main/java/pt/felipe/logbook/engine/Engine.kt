package pt.felipe.logbook.engine

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pt.felipe.logbook.BuildConfig
import java.io.File
import java.net.ServerSocket
import java.security.SecureRandom

/**
 * Runs the logbook engine (the same Go server as on Home Assistant) inside the app: it is a
 * shared library (libwebengine.so) whose server runs on its own thread, bound to 127.0.0.1.
 * The engine owns the database, the PDF export, night time, totals and the cloud sync; the
 * screens only talk to its API.
 */
object Engine {
    private const val TAG = "Engine"
    private val lock = Mutex()
    @Volatile var api: Api? = null
        private set

    init { System.loadLibrary("webengine") }

    /** Starts the server once per process: in [dir], with command line [args] separated by U+001F. */
    private external fun nativeStart(dir: String, args: String)

    val dir: (Context) -> File = { File(it.filesDir, "logbook").apply { mkdirs() } }

    /** Starts the engine if it is not running and returns its API once it answers. */
    suspend fun ensure(context: Context): Api = lock.withLock {
        api ?: withContext(Dispatchers.IO) { start(context.applicationContext) }
    }

    private suspend fun start(ctx: Context): Api {
        val dir = dir(ctx)
        val db = File(dir, "web-logbook.sql")
        if (!db.exists()) seed(ctx, db)

        // Firebase web keys are public identifiers; the engine gets them from
        // the build (google-services.json) rather than from the code.
        val syncConfig = File(dir, "sync.json")
        syncConfig.writeText(buildJsonObject {
            put("api_key", BuildConfig.FIREBASE_API_KEY)
            put("project_id", BuildConfig.FIREBASE_PROJECT_ID)
            put("device_name", "Phone")
        }.toString())

        val port = ServerSocket(0).use { it.localPort }
        val token = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val args = mutableListOf(
            // The canonical path (/data/data/…): SQLite resolves symlinks itself
            // and an app may not read the /data/user/0 link.
            "-dsn", db.canonicalPath,
            "-url", "127.0.0.1",
            "-port", port.toString(),
            "-local-token", token,
        )
        if (BuildConfig.FIREBASE_PROJECT_ID.isNotEmpty()) args += listOf("-sync-config", syncConfig.absolutePath)
        nativeStart(dir.canonicalPath, args.joinToString("\u001F"))

        val a = Api("http://127.0.0.1:$port", token)
        repeat(200) {
            if (runCatching { a.get("/api/version") }.isSuccess) {
                api = a
                return a
            }
            delay(150)
        }
        error("The logbook engine did not start")
    }

    /** First run: a database that already holds the airport list, so the app works offline from the start. */
    private fun seed(ctx: Context, db: File) {
        runCatching {
            ctx.assets.open("seed.sql").use { input -> db.outputStream().use { input.copyTo(it) } }
        }.onFailure { Log.w(TAG, "no seed database, the engine downloads the airports", it) }
    }
}
