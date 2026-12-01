package pt.felipe.logbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import pt.felipe.logbook.data.Store
import pt.felipe.logbook.engine.int
import pt.felipe.logbook.engine.long
import pt.felipe.logbook.engine.str
import pt.felipe.logbook.ui.screens.*

/** One-line messages (saved, deleted, errors), shown at the bottom like the web UI's snackbar. */
object Toast {
    val channel = Channel<String>(Channel.BUFFERED)
    fun show(msg: String) { channel.trySend(msg) }
}

/** Runs an engine call and reports failures as a toast. */
fun CoroutineScope.act(okMessage: String? = null, block: suspend () -> Unit) = launch {
    runCatching { block() }
        .onSuccess { okMessage?.let(Toast::show) }
        .onFailure { Toast.show(it.message ?: "Something went wrong") }
}

private data class NavItem(val route: String, val title: String, val icon: ImageVector, val children: List<NavItem> = emptyList())

private val NAV = listOf(
    listOf(
        NavItem("logbook", "Logbook", Icons.Outlined.AutoStories),
        NavItem("licensing", "Licensing", Icons.Outlined.ContactPage),
        NavItem("map", "Map", Icons.Outlined.Map),
        NavItem("aircrafts", "Aircrafts", Icons.Outlined.Flight),
        NavItem("airports", "Airports", Icons.Outlined.FlightTakeoff),
        NavItem("persons", "Persons", Icons.Outlined.Person),
        NavItem("attachments", "Attachments", Icons.Outlined.AttachFile),
    ),
    listOf(
        NavItem("stats", "Stats", Icons.Outlined.QueryStats, listOf(
            NavItem("stats/dashboard", "Dashboard", Icons.Outlined.GridView),
            NavItem("stats/by-year", "Year", Icons.Outlined.CalendarMonth),
            NavItem("stats/by-type", "Type", Icons.Outlined.Flight),
            NavItem("stats/by-category", "Category", Icons.Outlined.Category),
        )),
        NavItem("currency", "Currency", Icons.Outlined.SecurityUpdateGood),
    ),
    listOf(
        NavItem("export", "Export", Icons.Outlined.SaveAlt, listOf(
            NavItem("export/a4", "PDF A4", Icons.Outlined.PictureAsPdf),
            NavItem("export/a5", "PDF A5", Icons.Outlined.PictureAsPdf),
        )),
        NavItem("import", "Import", Icons.Outlined.FileUpload),
    ),
    listOf(
        NavItem("settings", "Settings", Icons.Outlined.Settings),
        NavItem("fields-and-layout", "Fields & Layout", Icons.Outlined.PictureInPicture),
        NavItem("sync", "Sync", Icons.Outlined.CloudSync),
    ),
)

/** Sidebar on the unfolded screen: icons and text, icons only, or hidden. */
enum class Sidebar { FULL, ICONS, HIDDEN }

/** Navigation plus the menu button: it opens the slide-out menu, or cycles the sidebar on a wide screen. */
class Nav(val controller: NavHostController, val onMenu: () -> Unit, val sidebar: Sidebar?) {
    fun go(route: String) = controller.navigate(route) { launchSingleTop = true }
    fun back() { if (!controller.popBackStack()) go("logbook") }
}

val LocalNav = compositionLocalOf<Nav> { error("no nav") }

@Composable
fun Shell() {
    val controller = rememberNavController()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val wide = LocalConfiguration.current.screenWidthDp >= 840 // the Fold's inner screen
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { Toast.channel.receiveAsFlow().collect { snack.showSnackbar(it) } }
    // On the unfolded screen the menu button cycles full -> icons -> hidden; the choice is remembered.
    val prefs = LocalContext.current.getSharedPreferences("ui", 0)
    var sidebar by remember { mutableStateOf(runCatching { Sidebar.valueOf(prefs.getString("sidebar", null)!!) }.getOrDefault(Sidebar.FULL)) }
    val nav = remember(controller, wide, sidebar) {
        if (wide) Nav(controller, {
            sidebar = Sidebar.entries[(sidebar.ordinal + 1) % Sidebar.entries.size]
            prefs.edit().putString("sidebar", sidebar.name).apply()
        }, sidebar)
        else Nav(controller, { scope.launch { drawer.open() } }, null)
    }

    val content: @Composable () -> Unit = {
        CompositionLocalProvider(LocalNav provides nav) {
            Box(Modifier.fillMaxSize()) {
                NavHost(controller, startDestination = "logbook") {
                    composable("logbook") { LogbookScreen() }
                    composable("flight/{id}") { FlightScreen(it.arguments?.getString("id") ?: "new") }
                    composable("licensing") { LicensingScreen() }
                    composable("license/{id}") { LicenseScreen(it.arguments?.getString("id") ?: "new") }
                    composable("map") { MapScreen() }
                    composable("aircrafts") { AircraftsScreen() }
                    composable("airports") { AirportsScreen() }
                    composable("persons") { PersonsScreen() }
                    composable("person/{id}") { PersonScreen(it.arguments?.getString("id") ?: "") }
                    composable("attachments") { AttachmentsScreen() }
                    composable("stats/dashboard") { StatsDashboardScreen() }
                    composable("stats/by-year") { StatsByYearScreen() }
                    composable("stats/by-type") { StatsByTypeScreen() }
                    composable("stats/by-category") { StatsByCategoryScreen() }
                    composable("currency") { CurrencyScreen() }
                    composable("export/a4") { ExportScreen("A4") }
                    composable("export/a5") { ExportScreen("A5") }
                    composable("import") { ImportScreen() }
                    composable("settings") { SettingsScreen() }
                    composable("fields-and-layout") { FieldsLayoutScreen() }
                    composable("sync") { SyncScreen() }
                }
                SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
            }
        }
    }

    val current = controller.currentBackStackEntryAsState().value?.destination?.route ?: "logbook"
    val sheet: @Composable () -> Unit = {
        DrawerContent(current) { route ->
            nav.go(route)
            scope.launch { drawer.close() }
        }
    }
    if (wide) when (sidebar) {
        Sidebar.FULL -> PermanentNavigationDrawer(drawerContent = { PermanentDrawerSheet(Modifier.width(220.dp)) { sheet() } }) { content() }
        Sidebar.ICONS -> Row {
            IconRail(current, nav::go)
            VerticalDivider()
            Box(Modifier.weight(1f)) { content() }
        }
        Sidebar.HIDDEN -> content()
    } else {
        ModalNavigationDrawer(drawerContent = { ModalDrawerSheet(Modifier.width(280.dp)) { sheet() } }, drawerState = drawer) { content() }
    }
}

@Composable
private fun Box(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) =
    androidx.compose.foundation.layout.Box(modifier, content = content)

/** The sidebar as icons only: every page, sub-pages included, with its name for TalkBack and on long press. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IconRail(current: String, onPick: (String) -> Unit) {
    val conflicts = Store.sync.collectAsState().value.int("conflicts")
    Column(Modifier.fillMaxHeight().systemBarsPadding().width(64.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        NAV.forEachIndexed { gi, group ->
            if (gi > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 12.dp))
            group.flatMap { it.children.ifEmpty { listOf(it) } }.forEach { item ->
                val selected = current == item.route || (item.route == "logbook" && current.startsWith("flight")) ||
                    (current.substringBefore('/') == item.route && item.children.isEmpty() && '/' !in item.route)
                TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(item.title) } }, rememberTooltipState()) {
                    IconButton({ onPick(item.route) },
                        colors = if (selected) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors()) {
                        BadgedBox({ if (item.route == "sync" && conflicts > 0) Badge { Text("$conflicts") } }) { Icon(item.icon, item.title) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerContent(current: String, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val conflicts = Store.sync.collectAsState().value.int("conflicts")
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoStories, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text("Web Logbook", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            val dark = ThemeMode.dark.value ?: androidx.compose.foundation.isSystemInDarkTheme()
            IconButton({ ThemeMode.toggle(ctx, dark) }) {
                Icon(if (dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode, "Theme")
            }
        }
        var open by remember { mutableStateOf(setOf(current.substringBefore('/'))) }
        NAV.forEachIndexed { gi, group ->
            if (gi > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            group.forEach { item ->
                if (item.children.isEmpty()) {
                    NavigationDrawerItem(
                        label = { Text(item.title) },
                        icon = { Icon(item.icon, null) },
                        badge = if (item.route == "sync" && conflicts > 0) ({ Badge { Text("$conflicts") } }) else null,
                        selected = current.startsWith(item.route) || (item.route == "logbook" && current.startsWith("flight")),
                        onClick = { onPick(item.route) },
                        modifier = Modifier.padding(horizontal = 8.dp).height(44.dp),
                    )
                } else {
                    val expanded = item.route in open
                    NavigationDrawerItem(
                        label = { Text(item.title) },
                        icon = { Icon(item.icon, null) },
                        badge = { Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null) },
                        selected = false,
                        onClick = { open = if (expanded) open - item.route else open + item.route },
                        modifier = Modifier.padding(horizontal = 8.dp).height(44.dp),
                    )
                    if (expanded) item.children.forEach { c ->
                        NavigationDrawerItem(
                            label = { Text(c.title) },
                            icon = { Icon(c.icon, null) },
                            selected = current == c.route,
                            onClick = { onPick(c.route) },
                            modifier = Modifier.padding(start = 24.dp, end = 8.dp).height(40.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Page frame: top bar with menu or back, title, actions and the sync chip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    back: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {},
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val nav = LocalNav.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    if (back) IconButton(nav::back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                    else IconButton(nav.onMenu) {
                        when (nav.sidebar) {
                            Sidebar.FULL -> Icon(Icons.AutoMirrored.Outlined.MenuOpen, "Show icons only")
                            Sidebar.ICONS -> Icon(Icons.AutoMirrored.Outlined.MenuOpen, "Hide menu")
                            else -> Icon(Icons.Outlined.Menu, "Menu")
                        }
                    }
                },
                actions = { actions(); SyncChip() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        floatingActionButton = fab,
    ) { pad ->
        val m = Modifier.fillMaxSize().padding(pad)
        if (scroll) Column(m.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        else Column(m, content = content)
    }
}

/** Synced / N pending / offline / conflicts, always visible like the web UI's version chip. */
@Composable
fun SyncChip() {
    val nav = LocalNav.current
    val s = Store.sync.collectAsState().value ?: return
    if (s.str("enabled") == "false") return
    val conflicts = s.int("conflicts")
    val pending = s.int("pending")
    val signedIn = s.str("signed_in") == "true"
    val err = s.str("last_error")
    val (label, color, icon) = when {
        !signedIn -> Triple("Sign in", MaterialTheme.colorScheme.secondary, Icons.Outlined.CloudOff)
        conflicts > 0 -> Triple("$conflicts conflict" + if (conflicts > 1) "s" else "", MaterialTheme.colorScheme.error, Icons.Outlined.Warning)
        err.isNotBlank() -> Triple(if (pending > 0) "$pending offline" else "Offline", Color(0xFFB26A00), Icons.Outlined.CloudOff)
        pending > 0 -> Triple("$pending pending", MaterialTheme.colorScheme.secondary, Icons.Outlined.CloudUpload)
        else -> Triple("Synced", Color(0xFF1F7A1F), Icons.Outlined.CloudDone)
    }
    AssistChip(
        onClick = { nav.go("sync") },
        label = { Text(label, color = color) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint = color) },
        modifier = Modifier.padding(end = 8.dp),
    )
}

/** Card with a title row, like the web UI's outlined cards. */
@Composable
fun Section(title: String, action: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                action()
            }
            content()
        }
    }
}

val Dense = PaddingValues(horizontal = 8.dp, vertical = 4.dp)

/** Last sync time for the sync page. */
fun syncAge(ms: Long): String {
    if (ms == 0L) return "never"
    val s = (System.currentTimeMillis() - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        else -> "${s / 86400} days ago"
    }
}
