package pt.felipe.logbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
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
import androidx.compose.foundation.systemGestureExclusion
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
import pt.felipe.logbook.data.Updater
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
    ),
)

// Sidebar widths on the unfolded screen (dp). Dragging the handle below the midpoint between the
// icon rail and the narrowest full sidebar snaps to icons only; dragging it nearly shut hides it.
private const val RAIL = 72f
private const val FULL_MIN = 180f
private const val HIDE_BELOW = 36f
internal const val HANDLE = 16f

/** The width the sidebar shows for a dragged width: the icon rail, or a full sidebar between the
 *  narrowest one and [max], the width that shows every title in full. */
internal fun sidebarWidth(raw: Float, max: Float): Float =
    if (raw < (RAIL + FULL_MIN) / 2) RAIL else raw.coerceIn(FULL_MIN, maxOf(max, FULL_MIN))

/** The width (dp) at which the sidebar's header and every menu title fit without being cut,
 *  from the real text sizes (so it follows the phone's font size). Paddings match [DrawerContent]
 *  and Material's NavigationDrawerItem (16 start, 24 icon, 12 gap, 12 + 24 badge, 24 end). */
@Composable
private fun sidebarMax(): Float {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val title = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val label = MaterialTheme.typography.labelLarge
    return remember(density, title, label) {
        fun w(text: String, style: TextStyle) = with(density) { measurer.measure(text, style).size.width.toDp().value }
        val header = 16 + 24 + 10 + w("Web Logbook", title) + 48 + 48 + 4
        val items = NAV.flatten().flatMap { item ->
            listOf(8 + 16 + 24 + 12 + w(item.title, label) + (if (item.children.isEmpty()) 0 else 12 + 24) + 24 + 8) +
                item.children.map { 24 + 16 + 24 + 12 + w(it.title, label) + 24 + 8 }
        }
        maxOf(header, items.max()) + 4
    }
}

/** Navigation plus the page's menu button, shown when there is no sidebar on screen (it opens one). */
class Nav(val controller: NavHostController, val onMenu: () -> Unit, val menuButton: Boolean) {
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
    LaunchedEffect(Unit) { runCatching { Updater.check() } } // offline or not signed in yet: Settings can check again
    // On the unfolded screen the sidebar is resized with the handle on its edge and hidden with the
    // button at its top; width and visibility are remembered.
    val prefs = LocalContext.current.getSharedPreferences("ui", 0)
    var shown by remember { mutableStateOf(prefs.getBoolean("sidebar_shown", true)) }
    val max = sidebarMax()
    var width by remember { mutableFloatStateOf(prefs.getFloat("sidebar_width", Float.MAX_VALUE)) } // default: widest
    var dragged by remember { mutableStateOf<Float?>(null) } // raw width while the handle is held
    fun show(on: Boolean) { shown = on; prefs.edit().putBoolean("sidebar_shown", on).apply() }
    val nav = remember(controller, wide, shown) {
        if (wide) Nav(controller, { show(true) }, menuButton = !shown)
        else Nav(controller, { scope.launch { drawer.open() } }, menuButton = true)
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
                }
                SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
                UpdateAlert()
            }
        }
    }

    val current = controller.currentBackStackEntryAsState().value?.destination?.route ?: "logbook"
    if (wide && shown) {
        val density = LocalDensity.current
        val w = sidebarWidth(dragged ?: width, max)
        Row {
            Surface(Modifier.fillMaxHeight().width(w.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Box(Modifier.systemBarsPadding()) {
                    if (w <= RAIL) IconRail(current, nav::go) { show(false) }
                    else DrawerContent(current, nav::go) { show(false) }
                }
            }
            ResizeHandle(
                // The handle moves with the finger, so the width follows the finger's place on screen
                // (the sidebar starts at the window's left edge), less half the handle.
                onDrag = { x -> dragged = with(density) { x.toDp().value } - HANDLE / 2 },
                onEnd = {
                    val raw = dragged ?: width
                    dragged = null
                    if (raw < HIDE_BELOW) show(false)
                    else { width = sidebarWidth(raw, max); prefs.edit().putFloat("sidebar_width", width).apply() }
                },
            )
            Box(Modifier.weight(1f)) { content() }
        }
    } else if (wide) {
        content()
    } else {
        ModalNavigationDrawer(drawerContent = {
            ModalDrawerSheet(Modifier.width(280.dp)) {
                DrawerContent(current, { route -> nav.go(route); scope.launch { drawer.close() } }, onHide = null)
            }
        }, drawerState = drawer) { content() }
    }
}

/** The alert when a newer version is out, once per version. "Later" keeps quiet until the next one;
 *  Settings > App still offers it. */
@Composable
private fun UpdateAlert() {
    val ctx = LocalContext.current
    val prefs = ctx.getSharedPreferences("ui", 0)
    val r = Updater.available.collectAsState().value ?: return
    var seen by remember { mutableStateOf(prefs.getLong("update_seen_code", 0)) }
    if (seen == r.code) return
    fun later() { prefs.edit().putLong("update_seen_code", r.code).apply(); seen = r.code }
    AlertDialog(
        onDismissRequest = ::later,
        title = { Text("A new version is out") },
        text = { Text("Logbook ${r.name} is ready to install. Your flights and settings stay as they are.") },
        confirmButton = { TextButton({ later(); Updater.start(ctx) { Toast.show(it) } }) { Text("Update") } },
        dismissButton = { TextButton(::later) { Text("Later") } },
    )
}

/** A side panel's edge: a line with a grip in the middle, dragged sideways to resize the panel
 *  (the sidebar, the Map page's filters). [onDrag] gets the finger's x in window pixels. */
@Composable
internal fun ResizeHandle(onDrag: (Float) -> Unit, onEnd: () -> Unit, description: String = "Resize menu") {
    var left by remember { mutableFloatStateOf(0f) }
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    Box(
        Modifier.fillMaxHeight().width(HANDLE.dp)
            .onGloballyPositioned { left = it.positionInWindow().x }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { end() }, onDragCancel = { end() }) { change, _ ->
                    change.consume()
                    drag(left + change.position.x)
                }
            }
            .semantics { contentDescription = description },
    ) {
        VerticalDivider(Modifier.align(Alignment.Center))
        // At the screen's left edge (sidebar and Map filters both closed) the system back gesture would
        // take the drag: keep the stretch around the grip for the handle. Android allows 200 dp per edge.
        androidx.compose.foundation.layout.Box(Modifier.align(Alignment.Center).size(HANDLE.dp, 160.dp).systemGestureExclusion())
        androidx.compose.foundation.layout.Box(
            Modifier.align(Alignment.Center).size(6.dp, 48.dp)
                .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp)),
        )
    }
}

/** The hide button at the top of the sidebar. */
@Composable
private fun HideButton(onHide: () -> Unit) =
    IconButton(onHide) { Icon(Icons.AutoMirrored.Outlined.MenuOpen, "Hide menu") }

@Composable
private fun Box(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) =
    androidx.compose.foundation.layout.Box(modifier, content = content)

/** The sidebar as icons only: every page, sub-pages included, with its name for TalkBack and on long press. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IconRail(current: String, onPick: (String) -> Unit, onHide: () -> Unit) {
    val conflicts = Store.sync.collectAsState().value.int("conflicts")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        HideButton(onHide)
        HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 12.dp))
        NAV.forEachIndexed { gi, group ->
            if (gi > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 12.dp))
            group.flatMap { it.children.ifEmpty { listOf(it) } }.forEach { item ->
                val selected = current == item.route || (item.route == "logbook" && current.startsWith("flight")) ||
                    (current.substringBefore('/') == item.route && item.children.isEmpty() && '/' !in item.route)
                TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(item.title) } }, rememberTooltipState()) {
                    IconButton({ onPick(item.route) },
                        colors = if (selected) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors()) {
                        BadgedBox({ if (item.route == "settings" && conflicts > 0) Badge { Text("$conflicts") } }) { Icon(item.icon, item.title) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerContent(current: String, onPick: (String) -> Unit, onHide: (() -> Unit)?) {
    val ctx = LocalContext.current
    val conflicts = Store.sync.collectAsState().value.int("conflicts")
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoStories, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text("Web Logbook", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val dark = ThemeMode.dark.value ?: androidx.compose.foundation.isSystemInDarkTheme()
            IconButton({ ThemeMode.toggle(ctx, dark) }) {
                Icon(if (dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode, "Theme")
            }
            onHide?.let { HideButton(it) }
        }
        var open by remember { mutableStateOf(setOf(current.substringBefore('/'))) }
        NAV.forEachIndexed { gi, group ->
            if (gi > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            group.forEach { item ->
                if (item.children.isEmpty()) {
                    NavigationDrawerItem(
                        label = { Text(item.title) },
                        icon = { Icon(item.icon, null) },
                        badge = if (item.route == "settings" && conflicts > 0) ({ Badge { Text("$conflicts") } }) else null,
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
                    else if (nav.menuButton) IconButton(nav.onMenu) { Icon(Icons.Outlined.Menu, "Menu") }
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

/** Syncing / synced / N pending / offline / conflicts, always visible like the web UI's version chip. */
@Composable
fun SyncChip() {
    val nav = LocalNav.current
    val s = Store.sync.collectAsState().value ?: return
    if (s.str("enabled") == "false") return
    val conflicts = s.int("conflicts")
    val pending = s.int("pending")
    val signedIn = s.str("signed_in") == "true"
    val syncing by Store.syncing.collectAsState()
    val err = s.str("last_error")
    val (label, color, icon) = when {
        !signedIn -> Triple("Sign in", MaterialTheme.colorScheme.secondary, Icons.Outlined.CloudOff)
        syncing > 0 -> Triple("Syncing…", MaterialTheme.colorScheme.secondary, Icons.Outlined.CloudSync)
        conflicts > 0 -> Triple("$conflicts conflict" + if (conflicts > 1) "s" else "", MaterialTheme.colorScheme.error, Icons.Outlined.Warning)
        err.isNotBlank() -> Triple(if (pending > 0) "$pending offline" else "Offline", Color(0xFFB26A00), Icons.Outlined.CloudOff)
        pending > 0 -> Triple("$pending pending", MaterialTheme.colorScheme.secondary, Icons.Outlined.CloudUpload)
        else -> Triple("Synced", Color(0xFF1F7A1F), Icons.Outlined.CloudDone)
    }
    AssistChip(
        onClick = { nav.go("settings") },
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
