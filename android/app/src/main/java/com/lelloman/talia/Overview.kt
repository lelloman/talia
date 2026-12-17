package com.lelloman.talia

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.lelloman.lellodesign.*
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun time(value: Long): String = DateTimeFormatter.ofPattern("EEE dd MMM · HH:mm z")
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))

@Composable
internal fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A titled group of settings on one panel, no wider than a focused task. */
@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) = LelloSettingsSection(title, Modifier.widthIn(max = 640.dp)) {
    LelloCard(Modifier.fillMaxWidth(), content)
}

/** Name at the start, status at the end; stacked when large text leaves no room for both. */
@Composable
internal fun NameAndStatus(name: String, status: @Composable () -> Unit) {
    val title = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
    if (tightLayout()) {
        Text(name, style = title)
        status()
    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), style = title)
        status()
    }
}

/** Asks first: signing in again needs the browser, and signing out also ends remote access. */
@Composable
private fun SignOutButton(connection: NativeConnection) {
    var asking by rememberSaveable { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    // The connection ignores a sign-out during its background refresh, so a confirmed one waits for it.
    LaunchedEffect(confirmed, connection.busy) {
        if (confirmed && !connection.busy) {
            confirmed = false; asking = false
            connection.signOut()
        }
    }
    LelloOutlinedButton({ asking = true }, enabled = !connection.busy) { Text("Sign out") }
    if (asking) LelloConfirmDialog("Sign out?", confirmLabel = "Sign out", dismissLabel = "Cancel",
        onConfirm = { confirmed = true }, onDismiss = { asking = false }, busy = confirmed) {
        Text("You will need to sign in again to see your services and reports.")
        if (connection.gateway.enrolled) Text("Access away from home will also be turned off.")
    }
}

@Composable
internal fun ConnectionPanel(connection: NativeConnection, openBrowser: (String) -> Unit) {
    var address by rememberSaveable(connection.server) { mutableStateOf(connection.server) }
    var editServer by rememberSaveable { mutableStateOf(connection.server != HomelabGateway.HOME) }
    SettingsGroup(if (connection.signedIn) "Account" else "Connect to Talìa") {
        if (connection.gateway.pending || connection.pending) {
            LelloAlert("Finish signing in", tone = LelloTone.Info, modifier = Modifier.fillMaxWidth()) {
                Text(if (connection.gateway.pending) "Authorize remote access in your browser. Talìa will continue when you return." else "Complete sign-in in your browser, then return to Talìa.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (connection.pending) LelloOutlinedButton(connection::refresh, enabled = !connection.busy) { Text("Check sign-in") }
                LelloTextButton(if (connection.gateway.pending) connection::cancelGateway else connection::cancelSignIn) { Text("Cancel") }
            }
        } else if (connection.signedIn) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LelloAvatar(connection.name)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(connection.name, style = MaterialTheme.typography.titleMedium)
                    Muted("Signed in with LelloAuth")
                }
            }
            SignOutButton(connection)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Muted("Your services and reports, together. Sign in on home Wi-Fi to get started.")
                if (editServer) {
                    LelloTextField(address, { address = it }, { Text("Server address") }, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                        enabled = !connection.busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (address == HomelabGateway.HOME) "Home server" else "Server", style = MaterialTheme.typography.titleMedium)
                        Muted(address)
                    }
                }
                LelloButton({ connection.signIn(address, openBrowser) }, enabled = !connection.busy, modifier = if (wideLayout()) Modifier else Modifier.fillMaxWidth()) {
                    Text("Sign in with LelloAuth")
                }
                LelloTextButton({ editServer = !editServer }, if (wideLayout()) Modifier.alignTextButton() else Modifier.align(Alignment.CenterHorizontally), enabled = !connection.busy) { Text(if (editServer) "Hide server address" else "Change server") }
            }
        }
        connection.message?.let { LelloAlert("Connection needs attention", tone = LelloTone.Warning, modifier = Modifier.fillMaxWidth()) { Text(it) } }
        // A signed-in app refreshes in the background; only the sign-in steps need visible progress.
        if (connection.busy && !connection.signedIn) LelloLoader("Connecting…")
    }
}

@Composable
internal fun ConnectionSettings(connection: NativeConnection, openBrowser: (String) -> Unit) {
    if (!connection.signedIn && !connection.gateway.enrolled) return
    SettingsGroup("Connection") {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (connection.server == HomelabGateway.HOME) "Home server" else "Server", style = MaterialTheme.typography.titleMedium)
            SelectionContainer { Muted(connection.server) }
        }
        if (connection.server == HomelabGateway.HOME) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Access away from home", style = MaterialTheme.typography.titleMedium)
                LelloStatus(if (connection.gateway.enrolled) "Enabled · ${connection.gateway.route}" else "Set up once on home Wi-Fi",
                    tone = if (connection.gateway.enrolled) LelloTone.Success else null)
            }
            Muted("Talìa switches automatically between your home network and a secure connection when you’re away.")
            if (!connection.gateway.pending) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LelloOutlinedButton({ connection.enableRemote(openBrowser) }, enabled = !connection.busy) {
                    Text(if (connection.gateway.enrolled) "Renew authorization" else "Enable remote access")
                }
                if (connection.gateway.enrolled) LelloTextButton(connection::disableRemote, enabled = !connection.busy) { Text("Disable remote access") }
            }
        }
    }
}

@Composable
internal fun Overview(connection: NativeConnection, openSettings: () -> Unit) {
    if (!connection.signedIn) {
        LelloState(
            title = if (connection.pending || connection.gateway.pending) "You’re almost connected" else "Your home, at a glance",
            description = if (connection.pending || connection.gateway.pending) "Finish signing in to see your services and recent reports." else "Keep an eye on your services and catch up on reports from wherever you are.",
            modifier = Modifier.fillMaxWidth(),
            icon = { androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.ic_talia), null, Modifier.size(80.dp)) },
            action = { LelloButton(openSettings) { Text(if (connection.pending || connection.gateway.pending) "Continue setup" else "Connect your server") } },
        )
        connection.message?.let { LelloAlert("Sign-in required", modifier = Modifier.fillMaxWidth(), tone = LelloTone.Warning) { Text(it) } }
        return
    }
    OverviewContent(connection.overview, connection.busy, connection.message, connection.forbidden,
        if (connection.server == HomelabGateway.HOME) connection.gateway.route else "Direct connection", connection::refresh)
}

@Composable
internal fun OverviewContent(data: JSONObject?, busy: Boolean, message: String?, forbidden: Boolean, route: String, refresh: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Home at a glance", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            // The app refreshes every 30 seconds: progress replaces this line, so nothing below it moves.
            Text(if (data == null) route else "$route · " + if (busy) "Refreshing…" else "Updated ${time(data.getLong("fetchedAt"))}", style = LelloTextStyles.caption)
        }
        LelloOutlinedButton(refresh, enabled = !busy) {
            Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Refresh")
        }
    }
    if (message != null) LelloAlert(if (forbidden) "Administrator access required" else "Couldn’t refresh", modifier = Modifier.fillMaxWidth(), tone = LelloTone.Warning) {
        Text(message)
        if (data != null) Text("Showing the last successful response.")
    }
    if (data == null) {
        if (busy) Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) { LelloLoader("Loading your overview") }
        else if (!forbidden) LelloState("No overview yet", "Refresh when you’re connected to load your home’s latest status.", Modifier.fillMaxWidth(),
            illustration = { LelloIllustration(if (message == null) LelloIllustrationKind.Empty else LelloIllustrationKind.Error) })
        return
    }
    val services = data.getJSONArray("services")
    val entries = (0 until services.length()).map { services.getJSONObject(it) }
    val stale = data.optBoolean("stale") || data.isNull("sampledAt") || System.currentTimeMillis() - data.optLong("sampledAt") > 120_000
    val up = entries.count { it.optString("status") == "up" }
    val down = entries.count { it.optString("status") == "down" }
    val unknown = entries.size - up - down
    LelloCard(Modifier.fillMaxWidth()) {
        LelloStatus(when { stale -> "Status is out of date"; entries.isEmpty() -> "No service data"; down > 0 -> "Services need attention"; unknown > 0 -> "Some status is unknown"; else -> "All monitored services reachable" },
            tone = if (stale || entries.isEmpty()) LelloTone.Warning else if (down > 0) LelloTone.Error else if (unknown > 0) LelloTone.Warning else LelloTone.Success)
        val counts = listOf(up to "Reachable", down to "Unreachable", unknown to "Unknown")
        val figure = MaterialTheme.typography.titleLarge.copy(fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = (-0.02).em, fontFeatureSettings = "tnum")
        if (tightLayout()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                counts.forEach { (count, label) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(count.toString(), style = figure)
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            counts.forEachIndexed { index, (count, label) ->
                if (index > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = LelloTextStyles.caption)
                    Text(count.toString(), style = figure)
                }
            }
        }
        Text(if (stale) "Last recorded samples. Refresh to check for newer data." else "Based on Prometheus metrics collection.", style = LelloTextStyles.caption)
    }
    LelloSection("Services", meta = "Reachability shows whether metrics can be collected, not a full application health check.") {
        if (entries.isEmpty()) Muted("No services are reporting metrics yet.")
        else PanelRows(entries) { service ->
            val status = service.optString("status")
            val label = (if (stale) "Last seen: " else "") + when (status) { "up" -> "Reachable"; "down" -> "Unreachable"; else -> "Unknown" }
            val tone = if (stale || status !in listOf("up", "down")) LelloTone.Warning else if (status == "up") LelloTone.Success else LelloTone.Error
            NameAndStatus(service.getString("name")) { LelloStatus(label, tone = tone) }
        }
    }
    LelloSection("Recent reports") {
        val reports = data.getJSONArray("reports")
        if (reports.length() == 0) LelloState("No reports yet", "Completed runs will appear here.", modifier = Modifier.fillMaxWidth(),
            illustration = { LelloIllustration(LelloIllustrationKind.Empty) })
        for (index in 0 until reports.length()) {
            val report = reports.getJSONObject(index)
            key(report.getString("id")) { ReportSummary(report) }
        }
    }
}

@Composable
private fun ReportSummary(report: JSONObject) {
    var expanded by rememberSaveable(report.getString("id")) { mutableStateOf(false) }
    val status = report.getString("status")
    val tone = when (status) { "complete", "succeeded" -> LelloTone.Success; "failed" -> LelloTone.Error; "running", "pending" -> LelloTone.Info; else -> LelloTone.Warning }
    LelloCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (report.isNull("title")) report.getString("report") else report.getString("title"), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LelloStatus(when (status) { "complete", "succeeded" -> "Run completed"; "failed" -> "Run failed"; else -> status.replaceFirstChar { it.uppercase() } }, tone = tone)
                Text(time(report.getLong("created")), style = LelloTextStyles.timestamp, color = LocalLelloPalette.current["text-muted"])
            }
        }
        if (!report.isNull("summary")) Text(report.getString("summary"), Modifier.widthIn(max = 720.dp), style = MaterialTheme.typography.bodyLarge,
            maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
        if (expanded) SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Run ID", style = LelloTextStyles.caption)
                Text(report.getString("id"), style = LelloTextStyles.identifier, color = LocalLelloPalette.current["text-muted"])
            }
        }
        LelloTextButton({ expanded = !expanded }, Modifier.alignTextButton()) { Text(if (expanded) "Show less" else "View details") }
    }
}
