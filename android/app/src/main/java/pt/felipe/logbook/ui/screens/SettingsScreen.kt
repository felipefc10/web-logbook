package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.firebase.appdistribution.FirebaseAppDistributionException
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.launch
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.Updater
import pt.felipe.logbook.data.today
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*

private val PREVIOUS = listOf(
    "total_time" to "Total", "se_time" to "SE", "me_time" to "ME", "mcc_time" to "MCC", "night_time" to "Night",
    "ifr_time" to "IFR", "pic_time" to "PIC", "co_pilot_time" to "Co-pilot", "dual_time" to "Dual",
    "instructor_time" to "Instructor", "me_total_time" to "ME total", "cc_time" to "XC", "sim_time" to "Simulator",
)

/**
 * Upstream's Settings page. The login settings are left out on the phone: they
 * belong to each instance (sync keeps them local) and the app's engine only
 * answers this phone. Cloud sync sits at the top (it has no page of its own).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val stored by Store.settings.collectAsState()
    var s by remember(stored) { mutableStateOf(stored) }
    var signing by remember { mutableStateOf(false) }
    fun set(path: String, v: Any) { s = s.with(path, toJson(v)) }
    val tf = s.int("time_fields_auto_format").let { if (it == 0) 2 else it }
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    Page("Settings", actions = {
        IconButton({ scope.act("Settings saved") { Store.api().put("/api/settings/general", s); Store.refresh() } }) {
            Icon(Icons.Outlined.Save, "Save settings")
        }
    }) {
        SyncSettings()
        Section("Owner") {
            TextInput("Owner name", s.str("owner_name"), { set("owner_name", it) })
            TextInput("License number", s.str("license_number"), { set("license_number", it) })
            TextInput("Address", s.str("address"), { set("address", it) }, singleLine = false)
            TextInput("Signature text", s.str("signature_text"), { set("signature_text", it) }, singleLine = false)
        }
        Section("Logbook signature", action = { TextButton({ signing = true }) { Text("Sign") } }) {
            decodeDataUrl(s.str("signature_image"))?.let { Image(it, "Logbook signature", Modifier.height(90.dp)) }
                ?: Text("No signature yet", style = MaterialTheme.typography.bodySmall)
        }
        Section("Other") {
            TextInput("Self PIC label", s.str("self_pic_label"), { set("self_pic_label", it) }, placeholder = "Self")
            Select("Time fields format", tf.toString(), listOf("2" to "H:MM", "1" to "HH:MM", "3" to "FAA (decimal)"), { set("time_fields_auto_format", it.toInt()) })
            Select("Date fields format", s.str("date_fields_format").ifEmpty { "DD/MM/YYYY" },
                listOf("DD/MM/YYYY", "YYYY-MM-DD", "MM/DD/YYYY").map { it to it }, { set("date_fields_format", it) })
            Select("Logbook table totals view", s.int("logbook_totals_view").toString(),
                listOf("0" to "Standard", "1" to "Paper logbook"), { set("logbook_totals_view", it.toInt()) })
            SwitchRow("Show cross-country time (XC) in the logbook", s.bool("show_cc_time"), { set("show_cc_time", it) })
            if (s.bool("show_cc_time")) {
                SwitchRow("Also in the PDF export (adds a column before MCC)", s.bool("export_cc_time"), { set("export_cc_time", it) },
                    Modifier.padding(start = 24.dp))
            }
        }
        Section("Licenses expiration") {
            SwitchRow("Show warning", s.bool("licenses_expiration.show_warning"), { set("licenses_expiration.show_warning", it) })
            SwitchRow("Show expired", s.bool("licenses_expiration.show_expired"), { set("licenses_expiration.show_expired", it) })
            NumberInput("Warning period (days)", s.int("licenses_expiration.warning_period"), { set("licenses_expiration.warning_period", it) })
        }
        Section("Previous experience") {
            val cols = if (wide) 4 else 2
            (PREVIOUS.map { it to true } + listOf(("landings_day" to "Day landings") to false, ("landings_night" to "Night landings") to false))
                .chunked(cols).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (f, isTime) ->
                            val path = "previous_experience.${f.first}"
                            if (isTime) TimeInput(f.second, s.int(path), { set(path, it) }, Modifier.weight(1f), format = tf)
                            else NumberInput(f.second, s.int(path), { set(path, it) }, Modifier.weight(1f))
                        }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
        }
        Section("App") {
            val available by Updater.available.collectAsState()
            val installing by Updater.installing.collectAsState()
            var note by remember { mutableStateOf<String?>(null) }
            Text("Version ${Updater.installed}. New versions come through Firebase App Distribution, " +
                "for your Google account only (the first check asks you to sign in once).", style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({
                    note = "Checking…"
                    scope.launch {
                        note = runCatching { Updater.check(manual = true) }.fold(
                            { if (it == null) "You have the latest version." else null },
                            { e ->
                                val why = (e as? FirebaseAppDistributionException)?.errorCode?.name ?: e.message
                                "Couldn't check ($why). Sign in with the invited Google account and try again."
                            })
                    }
                }, enabled = installing == null) { Text("Check for updates") }
                available?.let { r ->
                    Button({ Updater.start(ctx) { Toast.show(it) } }, enabled = installing == null) {
                        Text(installing?.let { "Downloading $it%" } ?: "Update to ${r.name}")
                    }
                }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Section("Database") {
            Text("A copy of the whole logbook database, to keep or to open on a computer.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ scope.act { openFile(ctx, "web-logbook-${today()}.sql", Store.api().bytes("/api/db/download-db"), share = true) } }) {
                Text("Export database")
            }
        }
    }
    if (signing) SignatureDialog("Logbook signature", s.str("signature_image"), { sig ->
        signing = false
        s = s.with("signature_image", sig)
        scope.act("Signature saved") { Store.api().put("/api/settings/signature", s); Store.refresh() }
    }, { signing = false })
}
