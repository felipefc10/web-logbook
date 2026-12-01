package pt.felipe.logbook.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import pt.felipe.logbook.BuildConfig
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.data.formatDate
import pt.felipe.logbook.engine.*
import pt.felipe.logbook.ui.*
import java.text.DateFormat
import java.util.Date

@Composable
fun SyncScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = Store.sync.collectAsState().value
    var conflicts by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var confirmOut by remember { mutableStateOf(false) }
    suspend fun loadConflicts() {
        conflicts = runCatching { Store.api().get("/api/sync/conflicts").list.filterIsInstance<JsonObject>() }.getOrDefault(emptyList())
    }
    LaunchedEffect(s.int("conflicts")) { loadConflicts() }

    Page("Sync", actions = {
        IconButton({ scope.act("Synced") { Store.api().post("/api/sync/now"); Store.refresh() } }) { Icon(Icons.Outlined.Sync, "Sync now") }
    }) {
        Section("Cloud sync") {
            if (s.str("signed_in") == "true") {
                Text("Signed in as ${s.str("email")}")
                Text("Last sync: ${syncAge(s.long("last_sync"))}", style = MaterialTheme.typography.bodySmall)
                Text("Waiting to upload: ${s.int("pending")}", style = MaterialTheme.typography.bodySmall)
                if (s.str("last_error").isNotBlank()) Text("Last problem: ${s.str("last_error")}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                s.arr("oversize").takeIf { it.isNotEmpty() }?.let {
                    Text("Too big for the cloud, kept on this phone only: ${it.size} record(s)", color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton({ confirmOut = true }) { Text("Sign out") }
            } else {
                Text("Flights are kept on this phone. Sign in with your Google account to copy them to the cloud and to Home Assistant.")
                Button({
                    scope.act("Signed in") {
                        val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
                        val result = CredentialManager.create(ctx).getCredential(ctx, GetCredentialRequest.Builder().addCredentialOption(option).build())
                        val token = GoogleIdTokenCredential.createFrom(result.credential.data).idToken
                        Store.api().post("/api/sync/signin", jsonOf("id_token" to token))
                    }
                }, enabled = BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotEmpty()) { Text("Sign in with Google") }
                if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isEmpty()) Text("Google sign-in is not set up in this build yet (no web client in google-services.json).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (conflicts.isNotEmpty()) Text("Conflicts", style = MaterialTheme.typography.titleLarge)
        conflicts.forEach { c -> ConflictCard(c) { keep ->
            scope.act("Conflict resolved") {
                Store.api().post("/api/sync/conflicts/${c.str("uuid")}", jsonOf("keep" to keep))
                Store.refresh(); loadConflicts()
            }
        } }
    }
    if (confirmOut) Confirm("Sign out", "Flights stay on this phone. Changes made while signed out go to the cloud after the next sign-in.",
        confirm = "Sign out", onConfirm = { scope.act("Signed out") { Store.api().post("/api/sync/signout") } }, onDismiss = { confirmOut = false })
}

/** The two versions side by side, with the fields that differ highlighted. */
@Composable
private fun ConflictCard(c: JsonObject, onKeep: (String) -> Unit) {
    val w = c.obj("winner")
    val l = c.obj("loser")
    val winnerDeleted = c["winner"] !is JsonObject
    val loserDeleted = c["loser"] !is JsonObject
    val keys = (w.keys + l.keys).filter { it !in setOf("track", "signature", "document") }.sorted()
    val differs = keys.filter { w[it]?.toString() != l[it]?.toString() }
    fun at(ms: Long) = if (ms <= 1) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))
    Section(describe(c)) {
        Text("Both ${c.str("winner_device")} and ${c.str("loser_device")} changed this before they synced. " +
            "The newer one (${c.str("winner_device")}) is in the logbook now.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Field", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text("${c.str("winner_device")} ${at(c.long("winner_changed"))}", Modifier.weight(1.3f), fontWeight = FontWeight.SemiBold)
            Text("${c.str("loser_device")} ${at(c.long("loser_changed"))}", Modifier.weight(1.3f), fontWeight = FontWeight.SemiBold)
        }
        if (winnerDeleted || loserDeleted) Text(if (winnerDeleted) "${c.str("winner_device")}: deleted" else "${c.str("loser_device")}: deleted",
            color = MaterialTheme.colorScheme.error)
        differs.forEach { k ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(show(w[k]), Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Text(show(l[k]), Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onKeep("winner") }, Modifier.weight(1f)) { Text("Keep ${c.str("winner_device")} version", maxLines = 1) }
            OutlinedButton({ onKeep("loser") }, Modifier.weight(1f)) { Text("Keep ${c.str("loser_device")} version", maxLines = 1) }
        }
    }
}

private fun show(e: JsonElement?): String = (e as? kotlinx.serialization.json.JsonPrimitive)?.content ?: e?.toString() ?: ""

private fun describe(c: JsonObject): String {
    val r = (c["winner"] as? JsonObject) ?: (c["loser"] as? JsonObject) ?: JsonObject(emptyMap())
    return when (c.str("table")) {
        "logbook" -> "Flight ${formatDate(r.str("date"), Store.dateFormat)} ${r.str("departure_place")}-${r.str("arrival_place")}"
        "settings2" -> "Settings"
        "aircrafts" -> "Aircraft ${c.str("key")}"
        else -> "${c.str("table")} ${c.str("key")}"
    }
}
