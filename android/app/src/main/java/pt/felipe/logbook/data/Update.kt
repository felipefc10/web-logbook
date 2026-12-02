package pt.felipe.logbook.data

import android.content.Context
import com.google.firebase.appdistribution.FirebaseAppDistribution
import com.google.firebase.appdistribution.FirebaseAppDistributionException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import pt.felipe.logbook.BuildConfig

/** A newer build waiting in Firebase App Distribution: its build number and version name. */
data class Release(val code: Long, val name: String)

/**
 * App updates through Firebase App Distribution, as in Compras: the CI sends every signed build there and only
 * the invited Google account can see it. The first install comes from Google's App Tester app, which Play
 * Protect trusts, instead of an APK from the browser, which it flags as possibly harmful. After that the app
 * asks "is there a newer build?" and installs it itself, with [UpdateService] keeping the download alive.
 */
object Updater {
    private val dist get() = FirebaseAppDistribution.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _available = MutableStateFlow<Release?>(null)
    /** A build newer than the installed app, once a check found one. */
    val available: StateFlow<Release?> = _available

    private val _installing = MutableStateFlow<Int?>(null)
    /** While an update downloads: the percentage done (0 until the size is known); null otherwise. */
    val installing: StateFlow<Int?> = _installing

    /** The installed version ("dev" for a local build). */
    val installed: String get() = BuildConfig.VERSION_NAME.removePrefix("v")

    /** True once this phone has signed in with the invited Google account (asked once, in the browser). */
    val signedIn: Boolean get() = runCatching { dist.isTesterSignedIn }.getOrDefault(false)

    /** The newest build when it is newer than the installed one, else null. Signs in first when [manual]. */
    suspend fun check(manual: Boolean = false): Release? {
        if (!signedIn) {
            if (!manual) return null
            dist.signInTester().await()
        }
        return dist.checkForNewRelease().await()?.let { Release(it.versionCode, it.displayVersion.removePrefix("v")) }
            .also { _available.value = it }
    }

    /**
     * Downloads the newest build and opens Android's installer with it. Runs for the whole app, with
     * [UpdateService] keeping it alive, so leaving the logbook doesn't restart it; a second tap while it runs
     * does nothing. [onError] gets why it failed (not called when you cancel the install).
     */
    fun start(ctx: Context, onError: (String) -> Unit) {
        if (_installing.value != null) return
        val app = ctx.applicationContext
        _installing.value = 0
        runCatching { UpdateService.start(app) }
        scope.launch {
            runCatching {
                if (!signedIn) dist.signInTester().await()
                var shown = -1
                dist.updateApp().addOnProgressListener { p ->
                    val total = p.apkFileTotalBytes
                    val pct = if (total > 0) (p.apkBytesDownloaded * 100 / total).toInt() else 0
                    _installing.value = pct
                    if (pct >= shown + 5) { shown = pct; UpdateService.progress(app, pct) }
                }.await()
            }.onFailure { e ->
                val code = (e as? FirebaseAppDistributionException)?.errorCode
                if (code != FirebaseAppDistributionException.Status.INSTALLATION_CANCELED)
                    onError("Couldn't update (${code?.name ?: e.javaClass.simpleName}). Try again.")
            }
            _installing.value = null
            runCatching { UpdateService.stop(app) }
        }
    }
}
