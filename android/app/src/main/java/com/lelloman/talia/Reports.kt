package com.lelloman.talia

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.lelloman.lellodesign.*
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun reportTime(ms: Long): String = DateTimeFormatter.ofPattern("EEE dd MMM yyyy HH:mm z")
    .format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
internal fun reportActive(status: String) = status in listOf("queued", "running", "delivering")

@Composable
internal fun RunStatus(status: String) = LelloStatus(when (status) {
    "complete" -> "Run completed"
    "partial" -> "Completed with issues"
    "failed" -> "Run failed"
    "queued" -> "Queued"
    "running" -> "Running"
    "delivering" -> "Sending results"
    else -> status.replaceFirstChar { it.uppercase() }
}, tone = runTone(status))
private fun runTone(status: String) = when (status) {
    "complete" -> LelloTone.Success
    "failed" -> LelloTone.Error
    "partial" -> LelloTone.Warning
    "never" -> null
    else -> LelloTone.Info
}

/** Runs the open report. The header shows it on wide windows, the page on phones. */
@Composable
internal fun RunReportButton(connection: NativeConnection) {
    val definitions = connection.reportDefinitions
    val definition = (0 until (definitions?.length() ?: 0)).map { definitions!!.getJSONObject(it) }.find { it.getString("id") == connection.reportSelected }
    LelloButton(connection::runReport, enabled = !connection.reportsBusy && connection.pendingReport == null && definition?.optBoolean("available", true) != false) { Text("Run report") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportsScreen(connection: NativeConnection, modifier: Modifier = Modifier, investigate: ((String) -> Unit)? = null, setup: () -> Unit) {
    val refresh = { if (connection.signedIn && !connection.reportsBusy) connection.refreshReports() }
    val content: @Composable () -> Unit = {
        LelloWorkspace(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).semantics {
            if (connection.signedIn) customActions = listOf(CustomAccessibilityAction("Refresh reports") {
                refresh(); true
            })
        }) { Reports(connection, setup, investigate) }
    }
    if (connection.signedIn) {
        PullToRefreshBox(isRefreshing = connection.reportsBusy, onRefresh = refresh, modifier = modifier) { content() }
    } else {
        Box(modifier) { content() }
    }
}

@Composable
internal fun Reports(connection: NativeConnection, setup: () -> Unit, investigate: ((String) -> Unit)? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("newest") }
    var filter by rememberSaveable { mutableStateOf("all") }
    var schedule by rememberSaveable { mutableStateOf("all") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(connection, lifecycle, connection.signedIn, connection.reportSelected, connection.reportRunSelected) {
        if (connection.signedIn) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            connection.refreshReports()
            while (true) {
                delay(5000)
                if (connection.reportRunSelected.isNotEmpty() &&
                    (connection.reportDetail == null || reportActive(connection.reportDetail!!.optString("status")))) connection.refreshReports()
            }
        }
    }
    BackHandler(connection.signedIn && connection.reportSelected.isNotEmpty()) { connection.reportsBack() }
    if (!connection.signedIn) {
        LelloState("Connect to view reports", "Sign in to browse reports, run checks and read results.",
            modifier = Modifier.fillMaxWidth(), icon = { StateIcon(Icons.AutoMirrored.Outlined.List) }, action = { LelloButton(setup) { Text("Open Settings") } })
        return
    }
    connection.reportsMessage?.let { LelloAlert(it, tone = LelloTone.Warning) }
    if (connection.reportsForbidden) return
    connection.pendingReport?.takeIf { !connection.reportsBusy }?.let {
        LelloAlert("A run request needs confirmation", tone = LelloTone.Warning) { Text("The server may already have started $it. Check the request to recover its run without starting another.") }
        LelloOutlinedButton(connection::runReport, enabled = !connection.reportsBusy) { Text("Check run request") }
    }
    when {
        connection.reportRunSelected.isNotEmpty() -> connection.reportDetail?.let { ReportRunDetails(it, investigate) }
        connection.reportSelected.isNotEmpty() -> {
            ReportSchedulePanel(connection)
            LelloSection("Runs", meta = "Saved in Talìa · No Telegram or email sent") {
                if (!wideLayout()) RunReportButton(connection)
                LelloListControls(
                    sortOptions = reportSortOptions,
                    selectedSort = connection.reportSort,
                    onSortSelected = { connection.filterReportHistory(it, connection.reportFilter) },
                    filterGroups = listOf(historyFilterGroup),
                    selectedFilters = if (connection.reportFilter == "all") emptySet() else setOf(connection.reportFilter),
                    onFiltersApplied = { connection.filterReportHistory(connection.reportSort, it.firstOrNull() ?: "all") },
                    enabled = !connection.reportsBusy,
                )
                val runs = (0 until connection.reportHistory.length()).map { connection.reportHistory.getJSONObject(it) }
                if (runs.isEmpty()) {
                    if (connection.reportsBusy) ReportsLoading()
                    else if (connection.reportsMessage == null) Muted(if (connection.reportFilter == "all") "No runs yet." else "No runs match this filter.")
                } else LelloList(runs) { run ->
                    val status = run.getString("status")
                    LelloListItem(reportTime(run.getLong("created")), onClick = { connection.selectReportRun(run.getString("id")) },
                        status = { LelloStatus(compactStatus(status), tone = runTone(status)) }, identifier = run.getString("id"))
                }
                if (connection.reportsNext != null) LelloOutlinedButton(connection::moreReportRuns, enabled = !connection.reportsBusy) { Text("Load more runs") }
            }
        }
        else -> {
            val definitions = connection.reportDefinitions
            val reports = catalogReports(definitions, query, sort, filter, schedule)
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    LelloTextField(query, { query = it }, { Text("Search reports") }, modifier = Modifier.widthIn(max = if (wideLayout()) 320.dp else Dp.Unspecified).fillMaxWidth(),
                        suffix = { if (query.isNotEmpty()) LelloTextButton({ query = "" }) { Text("Clear") } })
                    LelloListControls(
                        sortOptions = reportSortOptions + LelloListOption("name", "Name A–Z"),
                        selectedSort = sort, onSortSelected = { sort = it },
                        filterGroups = catalogFilterGroups,
                        selectedFilters = buildSet {
                            if (filter != "all") add("status:$filter")
                            if (schedule != "all") add("schedule:$schedule")
                        },
                        onFiltersApplied = { criteria ->
                            filter = criteria.firstOrNull { it.startsWith("status:") }?.removePrefix("status:") ?: "all"
                            schedule = criteria.firstOrNull { it.startsWith("schedule:") }?.removePrefix("schedule:") ?: "all"
                        },
                        enabled = !connection.reportsBusy,
                        // The field keeps 8 dp above its outline for the label.
                        modifier = if (wideLayout()) Modifier.padding(top = 8.dp) else Modifier,
                    )
                }
                if (definitions == null && connection.reportsBusy) ReportsLoading()
                else {
                    Text("${reports.size} of ${definitions?.length() ?: 0} reports", style = LelloTextStyles.caption)
                    if (reports.isNotEmpty()) ReportCatalog(reports) { connection.selectReport(it) }
                    else if (!connection.reportsBusy && connection.reportsMessage == null)
                        Muted(if (definitions?.length() == 0) "No reports configured." else "No reports match your search or filter.")
                }
            }
        }
    }
}

@Composable
private fun ReportsLoading() = Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) { LelloLoader("Loading reports…") }

/** A two-line list on phones, a table beside the sidebar. */
@Composable
private fun ReportCatalog(reports: List<JSONObject>, open: (String) -> Unit) {
    val palette = LocalLelloPalette.current
    fun latest(report: JSONObject) = report.optJSONObject("latest")
    val status: @Composable (JSONObject) -> Unit = { report ->
        val value = latest(report)?.optString("status") ?: "never"
        if (!report.optBoolean("available")) LelloStatus("Needs configuration", tone = LelloTone.Warning) else LelloStatus(compactStatus(value), tone = runTone(value))
    }
    if (!wideLayout()) return LelloList(reports) { report ->
        LelloListItem(report.getString("id"), onClick = { open(report.getString("id")) }, status = { status(report) },
            end = if (!report.optBoolean("available")) null else latest(report)?.let { shortReportTime(it.getLong("created")) } ?: "${report.getInt("steps")} checks")
    }
    val columns = listOf(LelloTableColumn("Report", 2.4f), LelloTableColumn("Status", 1.2f), LelloTableColumn("Last run", 1f), LelloTableColumn("Checks", .6f, end = true))
    LelloTable(columns) {
        reports.forEachIndexed { index, report ->
            val id = report.getString("id")
            LelloTableRow(Modifier.clickable(role = Role.Button, onClickLabel = "Open $id") { open(id) }, divider = index < reports.lastIndex) {
                Text(id, Modifier.weight(columns[0].weight), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.weight(columns[1].weight)) { status(report) }
                Text(latest(report)?.let { shortReportTime(it.getLong("created")) } ?: "–", Modifier.weight(columns[2].weight), style = LelloTextStyles.timestamp, color = palette["text-muted"], maxLines = 1)
                Text(report.getInt("steps").toString(), Modifier.weight(columns[3].weight), style = LelloTextStyles.numeral)
            }
        }
    }
}

private val reportSortOptions = listOf(LelloListOption("newest", "Newest first"), LelloListOption("oldest", "Oldest first"))
private val historyFilterGroup = LelloFilterGroup("status", "Status", listOf(
    LelloListOption("active", "Running"), LelloListOption("complete", "Completed"),
    LelloListOption("issues", "With issues"), LelloListOption("failed", "Failed")), anyLabel = "All statuses")
private val catalogFilterGroups = listOf(
    LelloFilterGroup("status", "Status", listOf(LelloListOption("status:issues", "Needs attention"),
        LelloListOption("status:active", "Running"), LelloListOption("status:never", "Never run")), anyLabel = "All statuses"),
    LelloFilterGroup("schedule", "Schedule", listOf(LelloListOption("schedule:scheduled", "Scheduled"),
        LelloListOption("schedule:off", "Schedule off")), anyLabel = "Any schedule"),
)
private fun shortReportTime(ms: Long) = DateTimeFormatter.ofPattern("dd MMM · HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private fun compactStatus(status: String) = when (status) {
    "complete" -> "Completed"; "partial" -> "With issues"; "failed" -> "Failed"
    "queued" -> "Queued"; "running" -> "Running"; "delivering" -> "Sending"; "never" -> "Never run"; else -> status
}
internal fun catalogReports(data: org.json.JSONArray?, query: String, sort: String, filter: String, schedule: String = "all"): List<JSONObject> {
    val rows = (0 until (data?.length() ?: 0)).map { data!!.getJSONObject(it) }.filter { report ->
        val status = report.optJSONObject("latest")?.optString("status")
        val scheduled = report.optBoolean("enabled") && report.optBoolean("scheduled")
        val matchesSchedule = when (schedule) { "scheduled" -> scheduled; "off" -> !scheduled; else -> true }
        matchesSchedule && report.getString("id").contains(query.trim(), ignoreCase = true) && when (filter) {
            "issues" -> status in listOf("failed", "partial") || !report.optBoolean("available", true)
            "active" -> status != null && reportActive(status)
            "scheduled" -> report.optBoolean("enabled") && report.optBoolean("scheduled")
            "never" -> status == null
            else -> true
        }
    }
    return rows.sortedWith { a, b ->
        val at = a.optJSONObject("latest")?.optLong("created")
        val bt = b.optJSONObject("latest")?.optLong("created")
        val order = when {
            sort == "name" -> 0
            at == null && bt == null -> 0
            at == null -> 1
            bt == null -> -1
            sort == "oldest" -> at.compareTo(bt)
            else -> bt.compareTo(at)
        }
        if (order != 0) order else a.getString("id").compareTo(b.getString("id"), ignoreCase = true)
    }
}

@Composable
internal fun ReportRunDetails(run: JSONObject, investigate: ((String) -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RunStatus(run.getString("status"))
        if (investigate != null && !reportActive(run.getString("status"))) {
            LelloOutlinedButton({ investigate(run.getString("id")) }) { Text("Investigate") }
        }
        when (run.optString("severity")) {
            "warning" -> LelloAlert("Report findings: warning", Modifier.fillMaxWidth(), tone = LelloTone.Warning)
            "error" -> LelloAlert("Report findings: error", Modifier.fillMaxWidth(), tone = LelloTone.Error)
            "nominal" -> Muted("Report findings: nominal")
            "unknown" -> Muted("Report severity unavailable")
        }
        if (reportActive(run.getString("status"))) Muted("Progress refreshes automatically while this screen is open. You can leave and return later.")
        if (!run.isNull("error")) LelloAlert(run.getString("error"), Modifier.fillMaxWidth(), tone = LelloTone.Error)
    }
    run.optJSONObject("content")?.let { content ->
        LelloSection(content.getString("subject")) {
            SelectionContainer { Text(content.getString("summary"), Modifier.widthIn(max = 720.dp)) }
            val sections = content.getJSONArray("sections")
            for (i in 0 until sections.length()) {
                val section = sections.getJSONObject(i)
                LelloCard(Modifier.fillMaxWidth()) {
                    Text(section.getString("title"), style = MaterialTheme.typography.titleMedium)
                    SelectionContainer { Text(section.getString("text"), Modifier.widthIn(max = 720.dp)) }
                }
            }
        }
    }
    val steps = run.getJSONArray("steps").let { all -> (0 until all.length()).map { all.getJSONObject(it) } }
    val completed = steps.count { it.getString("status") !in listOf("pending", "running", "not_run") }
    LelloSection("Checks", meta = "$completed of ${steps.size} checks finished") {
        if (steps.isNotEmpty()) PanelRows(steps) { step ->
            val status = step.getString("status")
            NameAndStatus(step.getString("id")) {
                LelloStatus(status.replace("_", " ").replaceFirstChar { it.uppercase() }, tone = when (status) {
                    "complete" -> LelloTone.Success; "failed" -> LelloTone.Error; "running" -> LelloTone.Info; "partial" -> LelloTone.Warning; else -> null })
            }
            if (!step.isNull("error")) Muted(step.getString("error"))
        }
    }
    val deliveries = run.optJSONArray("deliveries")?.let { all -> (0 until all.length()).map { all.getJSONObject(it) } }.orEmpty()
    if (deliveries.isNotEmpty()) LelloSection("Delivery") {
        PanelRows(deliveries) { delivery ->
            val status = delivery.getString("status")
            NameAndStatus(delivery.getString("destination")) {
                LelloStatus(status.replaceFirstChar { it.uppercase() }, tone = if (!delivery.isNull("error")) LelloTone.Error else null)
            }
            if (!delivery.isNull("error")) Muted(delivery.getString("error"))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Start · ${reportTime(run.getLong("period_start"))}", style = LelloTextStyles.caption)
        Text("End · ${reportTime(run.getLong("created"))}", style = LelloTextStyles.caption)
        Text(if (run.optBoolean("send")) "Delivery requested by the original run" else "Saved in Talìa · No messages sent", style = LelloTextStyles.caption)
        SelectionContainer { Text("Run ID · ${run.getString("id")}", style = LelloTextStyles.caption) }
    }
}
