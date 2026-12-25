package pt.felipe.logbook.data

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.felipe.logbook.engine.Api
import pt.felipe.logbook.engine.Engine
import pt.felipe.logbook.engine.bool
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.list
import pt.felipe.logbook.engine.long
import pt.felipe.logbook.engine.str

/**
 * Data shared by the screens, loaded from the engine like the web UI's cached
 * queries: the whole logbook, settings, custom fields and aircraft. Screens
 * call [refresh] after a change, the way the web UI invalidates its queries.
 */
object Store {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var appContext: Context

    val settings = MutableStateFlow(JsonObject(emptyMap()))
    val flights = MutableStateFlow<List<JsonObject>>(emptyList())
    val customFields = MutableStateFlow<List<JsonObject>>(emptyList())
    val aircrafts = MutableStateFlow<List<JsonObject>>(emptyList())
    val models = MutableStateFlow<List<JsonObject>>(emptyList())
    private val _sync = MutableStateFlow<JsonElement?>(null)
    val sync: StateFlow<JsonElement?> = _sync.asStateFlow()
    /** Syncs under way because the app was opened (two when it is left and reopened quickly).
     *  The minute rounds do not count. */
    val syncing = MutableStateFlow(0)
    val error = MutableStateFlow<String?>(null)
    val ready = MutableStateFlow(false)
    /** Bumped when the airport database is rebuilt, so maps look their airports up again. */
    val airportsVersion = MutableStateFlow(0)

    suspend fun api(): Api = Engine.ensure(appContext)

    private var polling: Job? = null

    fun start(ctx: Context) {
        appContext = ctx.applicationContext
        if (polling?.isActive == true) return // the activity was recreated, the process still polls
        polling = scope.launch {
            runCatching { api() }.onFailure { error.value = it.message; return@launch }
            refresh()
            ready.value = true
            while (true) {
                readSync()
                delay(4000)
            }
        }
    }

    /** Syncs now that the app is on screen, and shows what came in before the chip stops saying so. */
    suspend fun syncOnOpen() {
        syncing.update { it + 1 }
        runCatching { api().post("/api/sync/foreground", JsonPrimitive(true)) } // answers when the sync is done
        readSync()
        syncing.update { it - 1 }
    }

    private val syncLock = Mutex()
    private var applied = 0L

    /** While the app is open the sync chip stays current, and data that arrived from the cloud shows up
     *  without a manual refresh. Only rounds that changed local data reload the screens. */
    private suspend fun readSync() = syncLock.withLock {
        runCatching {
            val s = api().get("/api/sync/status")
            _sync.value = s
            val now = s.long("applied")
            if (now != applied) {
                refresh()
                applied = now
            }
        }
    }

    private val refreshLock = Mutex() // an older read must not land on top of a newer one

    suspend fun refresh() = refreshLock.withLock {
        runCatching {
            val a = api()
            settings.value = a.get("/api/settings/list") as? JsonObject ?: JsonObject(emptyMap())
            flights.value = a.get("/api/logbook/data").list.filterIsInstance<JsonObject>()
            customFields.value = a.get("/api/custom-fields/list").list.filterIsInstance<JsonObject>()
            aircrafts.value = a.get("/api/aircraft/list").list.filterIsInstance<JsonObject>()
            models.value = a.get("/api/aircraft/models-categories").list.filterIsInstance<JsonObject>()
        }.onFailure { error.value = it.message }
        scope.launch { matchAirportSource() } // a download: never hold the screens up for it
    }

    private val rebuilding = AtomicBoolean(false)

    /**
     * The airport database stays local to each instance, but its source setting syncs. The seed
     * database is built from upstream's default list, which still carries old Brazilian codes
     * (SIFC, SNEE, ...) that ANAC has since given to other airfields. When the synced source is
     * not the one this database was built from, download it again so the phone places every
     * airport where HA and the web do. A failure (offline) is retried on the next refresh.
     */
    private suspend fun matchAirportSource() {
        val s = settings.value
        if (s.isEmpty()) return
        val wanted = airportSource(s)
        if (airportPrefs().getString("built_from", SEED_SOURCE) == wanted || !rebuilding.compareAndSet(false, true)) return
        try {
            runCatching { api().post("/api/airport/update-db") }.onSuccess { builtFrom(wanted) }
        } finally { rebuilding.set(false) }
    }

    /** Call after the Airports page rebuilt the database itself. */
    suspend fun airportsRebuilt() = builtFrom(airportSource(settings.value))

    /** Records the source the database was just built from and has the maps and stats follow it. */
    private suspend fun builtFrom(source: String) {
        airportPrefs().edit().putString("built_from", source).apply()
        airportsVersion.value++
        refresh() // the engine worked the stored distances out again
    }

    private fun airportPrefs() = appContext.getSharedPreferences("airports", Context.MODE_PRIVATE)

    // build-engine.sh seeds from upstream's default list with the ICAO filter on; the engine reports an
    // empty source as that URL (models_defaults.go).
    private const val DEFAULT_SOURCE = "https://github.com/vsimakhin/Airports/raw/master/airports.json"
    private const val SEED_SOURCE = "$DEFAULT_SOURCE|false"
    private fun airportSource(s: JsonObject) = "${s.str("airports_db_source").ifBlank { DEFAULT_SOURCE }}|${s.bool("no_icao_filter")}"

    fun refreshAsync() = scope.launch { refresh() }

    // Settings shortcuts used everywhere.
    val timeFormat: Int get() = settings.value.int("time_fields_auto_format").let { if (it == 0) 2 else it } // unset = H:MM, as upstream
    val dateFormat: String get() = settings.value.str("date_fields_format").ifBlank { "DD/MM/YYYY" }
    val selfPic: String get() = settings.value.str("self_pic_label").ifBlank { "Self" }

    /** Field label: the owner's custom names when enabled, else upstream's defaults. */
    fun fieldName(id: String, section: String = "table"): String {
        val s = settings.value
        if (s.bool("enable_custom_names")) {
            s.str("standard_fields_headers.$id").takeIf { it.isNotBlank() }?.let { return it }
            return id
        }
        return (if (section == "flightRecord") DEFAULT_NAMES_RECORD else DEFAULT_NAMES_TABLE)[id] ?: id
    }

    fun fieldNameF(id: String) = fieldName(id, "flightRecord")

    private val DEFAULT_NAMES_TABLE = mapOf(
        "date" to "Date", "departure" to "Departure", "dep_place" to "Place", "dep_time" to "Time",
        "arrival" to "Arrival", "arr_place" to "Place", "arr_time" to "Time", "aircraft" to "Aircraft",
        "model" to "Type", "reg" to "Reg", "spt" to "Single Pilot", "se" to "SE", "me" to "ME", "mcc" to "MCC",
        "total" to "Total", "pic_name" to "PIC Name", "landings" to "Landings", "land_day" to "Day",
        "land_night" to "Night", "oct" to "Operational Condition Time", "night" to "Night", "ifr" to "IFR",
        "pft" to "Pilot Function Time", "pic" to "PIC", "cop" to "COP", "dual" to "Dual", "instr" to "Instr",
        "cc" to "XC Time", "fstd" to "FSTD Session", "sim_type" to "Type", "sim_time" to "Time",
        "remarks" to "Remarks", "tags" to "Tags",
    )
    private val DEFAULT_NAMES_RECORD = DEFAULT_NAMES_TABLE + mapOf(
        "reg" to "Registration", "se" to "Single Engine", "me" to "Multi Engine", "total" to "Total Time",
        "cop" to "Co Pilot", "instr" to "Instructor", "fstd" to "Simulator",
    )
}
