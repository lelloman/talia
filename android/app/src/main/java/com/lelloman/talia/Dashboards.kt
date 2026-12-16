package com.lelloman.talia

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import com.lelloman.lellodesign.*
import com.lelloman.talia.dashboard.compose.DashboardContent
import com.lelloman.talia.dashboard.compose.DashboardState
import kotlinx.coroutines.launch

/** Four outlined panels: the Dashboards destination in the Material Outlined style of the other icons. */
internal val DashboardIcon: ImageVector by lazy {
    ImageVector.Builder("Dashboard", 24.dp, 24.dp, 24f, 24f).path(stroke = SolidColor(androidx.compose.ui.graphics.Color.Black), strokeLineWidth = 2f,
        strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round) {
        listOf(4f to 4f, 14f to 4f, 4f to 14f, 14f to 14f).forEach { (x, y) ->
            moveTo(x, y); lineTo(x + 6f, y); lineTo(x + 6f, y + 6f); lineTo(x, y + 6f); close()
        }
    }.build()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardsScreen(connection: NativeConnection, modifier: Modifier, openSettings: () -> Unit) {
    if (!connection.signedIn) {
        LelloWorkspace(modifier.verticalScroll(rememberScrollState())) {
            LelloState(title = "Connect to see dashboards", description = "Sign in to your Talìa server to view the dashboards shared with you.",
                modifier = Modifier.fillMaxWidth(), icon = { StateIcon(DashboardIcon) },
                action = { LelloButton(openSettings) { Text("Connect your server") } })
        }
        return
    }
    val session = connection.dashboards
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("dashboards", android.content.Context.MODE_PRIVATE) }
    var selected by remember { mutableStateOf(preferences.getString("selected", null)) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun choose(id: String) {
        selected = id; preferences.edit().putString("selected", id).apply(); session.open(id)
    }
    suspend fun load(reopen: Boolean) {
        try {
            val catalog = session.refreshCatalog(); catalogError = null
            val target = selected?.takeIf { it in catalog.dashboards } ?: catalog.defaultDashboard?.takeIf { it in catalog.dashboards } ?: catalog.dashboards.firstOrNull()
            if (target == null) return
            if (reopen || target != selected || session.state is DashboardState.Failed) choose(target)
        } catch (error: Exception) {
            catalogError = when {
                error is ApiFailure && error.status in listOf(404, 405) -> "This server needs the dashboards update."
                error is ApiFailure && error.status == 401 -> "Your session expired. Sign in again."
                error is RemoteAccessFailure -> error.message
                else -> "Could not load dashboards. Check your connection and try again."
            }
        }
    }
    LaunchedEffect(Unit) { load(reopen = session.state !is DashboardState.Ready) }
    // Only the visible, started screen keeps the ViewModel and its subscriptions running.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) session.resume()
            if (event == Lifecycle.Event.ON_STOP) session.pause()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) session.resume()
        onDispose { lifecycle.removeObserver(observer); session.pause() }
    }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { scope.launch { refreshing = true; load(reopen = true); refreshing = false } }, modifier = modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gutter = pageGutter()
            LaunchedEffect(maxWidth) { session.resize((maxWidth - gutter * 2).value) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = gutter, vertical = if (wideLayout()) LelloDimensions.workspaceTop else 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                val catalog = session.catalog
                if (catalog != null && catalog.dashboards.size > 1) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        catalog.dashboards.forEach { id -> LelloFilterChip(selected = id == selected, onClick = { if (id != selected) choose(id) }, label = { Text(id) }) }
                    }
                }
                catalogError?.let { LelloAlert(it, Modifier.fillMaxWidth(), tone = LelloTone.Error) }
                session.connectionStatus.ifEmpty { null }?.let { LelloStatus(it, tone = if (it == "Disconnected") LelloTone.Error else LelloTone.Warning) }
                when (val state = session.state) {
                    is DashboardState.Loading -> if (catalog?.dashboards?.isEmpty() == true) {
                        LelloState(title = "No dashboards yet", description = "An admin can create a dashboard and share it with you. It will appear here.",
                            modifier = Modifier.fillMaxWidth(), illustration = { LelloIllustration(LelloIllustrationKind.Empty) })
                    } else if (catalogError == null) Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { LelloLoader("Loading dashboard…") }
                    is DashboardState.Failed -> LelloState("This dashboard can’t be shown", state.message, Modifier.fillMaxWidth(),
                        illustration = { LelloIllustration(LelloIllustrationKind.Error) },
                        action = { LelloOutlinedButton({ scope.launch { load(reopen = true) } }) { Text("Reload dashboard") } })
                    is DashboardState.Ready -> state.tree?.let { tree ->
                        DashboardContent(tree, onEvent = session::dispatch, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** Title for the app bar: the open dashboard, or the section name. */
internal fun dashboardTitle(connection: NativeConnection): String =
    (connection.takeIf { it.signedIn }?.dashboards?.state as? DashboardState.Ready)?.dashboardId ?: "Dashboards"
