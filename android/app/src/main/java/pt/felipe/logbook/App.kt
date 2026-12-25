package pt.felipe.logbook

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.engine.Engine
import pt.felipe.logbook.engine.int
import java.util.concurrent.TimeUnit

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        scope.launch { runCatching { Engine.ensure(this@App) } }

        val lifecycle = ProcessLifecycleOwner.get().lifecycle

        // Back online while the app is open: sync at once. In the background Android blocks the
        // network, so a sync then would only fail.
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    scope.launch { runCatching { Engine.api?.post("/api/sync/now") } }
                }
            }
        })

        // A few times a day, so the logbook is fairly current even when the app is opened offline.
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(SyncWorker.online).build())

        // On screen: sync at once, so the logbook and the sync status are current. Off screen:
        // the engine skips its minute rounds (fewer Firestore reads, no failures to show later).
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { Store.syncOnOpen() }
            }

            // Leaving the app with changes not yet in the cloud: a background job sends them as soon
            // as there is a connection, even if the app is never opened again.
            override fun onStop(owner: LifecycleOwner) {
                scope.launch {
                    runCatching { Engine.api?.post("/api/sync/foreground", JsonPrimitive(false)) }
                    val pending = runCatching { Engine.api?.get("/api/sync/status").int("pending") }.getOrNull() ?: 1
                    if (pending > 0) SyncWorker.schedule(this@App)
                }
            }
        })
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = runCatching {
        val api = Engine.ensure(applicationContext)
        api.post("/api/sync/now")
        if (api.get("/api/sync/status").int("pending") > 0) Result.retry() else Result.success()
    }.getOrElse { Result.retry() }

    companion object {
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(online)
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
