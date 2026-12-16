package com.lelloman.talia

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lelloman.lellodesign.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun scheduleSummary(value: JSONObject): String {
    val schedule = value.optJSONObject("schedule") ?: return "No schedule"
    val timing = if (schedule.optString("kind") == "daily") {
        val days = schedule.optJSONArray("weekdays")
        val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val label = if (days == null || days.length() == 0) "Every day" else
            (0 until days.length()).joinToString(", ") { names.getOrElse(days.optInt(it) - 1) { "?" } }
        "$label at ${schedule.optString("time")} · ${schedule.optString("zone")}"
    } else "Every ${schedule.optLong("every_ms").toBigDecimal().divide(1000.toBigDecimal()).stripTrailingZeros().toPlainString()} seconds"
    return if (value.optBoolean("enabled")) timing else "Paused · $timing"
}

internal fun scheduleDraft(kind: String, time: String, zone: String, seconds: String, days: Set<Int>): JSONObject? {
    if (kind == "none") return null
    if (kind == "interval") {
        val amount = seconds.toBigDecimalOrNull() ?: error("Enter an interval in seconds.")
        require(amount >= 60.toBigDecimal() && amount <= 31_536_000.toBigDecimal()) { "Interval must be between 60 seconds and 365 days." }
        return JSONObject().put("kind", kind).put("every_ms", try { amount.multiply(1000.toBigDecimal()).longValueExact() } catch (_: ArithmeticException) { error("Use at most millisecond precision.") })
    }
    require(Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(time)) { "Use a time in HH:mm format." }
    require(zone in ZoneId.getAvailableZoneIds()) { "Choose an IANA timezone, for example Europe/Rome." }
    return JSONObject().put("kind", "daily").put("time", time).put("zone", zone)
        .put("weekdays", JSONArray(days.sorted()))
}

@Composable
internal fun ReportSchedulePanel(connection: NativeConnection) {
    val value = connection.reportSchedule
    var editing by rememberSaveable(connection.reportSelected) { mutableStateOf<String?>(null) }
    if (connection.pendingSchedule) {
        LelloAlert("A schedule save needs confirmation", Modifier.fillMaxWidth(), tone = LelloTone.Warning)
        LelloOutlinedButton(connection::retryReportSchedule, enabled = !connection.reportsBusy) { Text("Check schedule save") }
    }
    if (value == null) {
        connection.scheduleMessage?.let { Muted(it) }
        return
    }
    val toggle: @Composable (String) -> Unit = { label ->
        LelloOutlinedButton({ editing = if (editing == null) value.toString() else null }, enabled = !connection.reportsBusy && !connection.pendingSchedule) { Text(label) }
    }
    LelloSection("Schedule") {
        connection.scheduleMessage?.let { Muted(it) }
        LelloCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(scheduleSummary(value), style = MaterialTheme.typography.bodyLarge)
                if (!value.isNull("next_due")) {
                    val zone = value.optJSONObject("schedule")?.optString("zone")?.takeIf { it.isNotBlank() } ?: "UTC"
                    val next = DateTimeFormatter.ofPattern("EEE dd MMM yyyy HH:mm z")
                        .format(Instant.ofEpochMilli(value.getLong("next_due")).atZone(ZoneId.of(zone)))
                    Text("Next run: $next", style = LelloTextStyles.caption)
                } else Text("No scheduled run", style = LelloTextStyles.caption)
            }
            val snapshot = editing
            if (snapshot == null) toggle("Edit schedule")
            else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val original = JSONObject(snapshot)
                ScheduleEditor(original, !connection.reportsBusy && !connection.pendingSchedule, cancel = { toggle("Cancel schedule edit") }) { enabled, schedule ->
                    connection.saveReportSchedule(enabled, schedule, original.getLong("version")); editing = null
                }
            }
        }
    }
}

@Composable
private fun ScheduleEditor(value: JSONObject, editable: Boolean, cancel: @Composable () -> Unit, save: (Boolean, JSONObject?) -> Unit) {
    val initial = value.optJSONObject("schedule")
    var enabled by rememberSaveable { mutableStateOf(value.optBoolean("enabled")) }
    var kind by rememberSaveable { mutableStateOf(initial?.optString("kind") ?: "none") }
    var time by rememberSaveable { mutableStateOf(initial?.optString("time", "09:00") ?: "09:00") }
    var zone by rememberSaveable { mutableStateOf(initial?.optString("zone", "Europe/Rome") ?: "Europe/Rome") }
    var seconds by rememberSaveable { mutableStateOf((initial?.optLong("every_ms", 3600000) ?: 3600000).toBigDecimal().divide(1000.toBigDecimal()).stripTrailingZeros().toPlainString()) }
    var weekdays by rememberSaveable { mutableStateOf<List<Int>>(initial?.optJSONArray("weekdays")?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: emptyList()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val field = Modifier.widthIn(max = 480.dp).fillMaxWidth()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.toggleable(enabled, enabled = editable && kind != "none", role = Role.Checkbox, onValueChange = { enabled = it }).heightIn(min = LelloDimensions.controlHeightTouch),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(enabled, null, enabled = editable && kind != "none")
            Text("Schedule enabled")
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Repeat", style = LelloTextStyles.caption)
            LelloSegmentedControl(listOf(LelloSegmentedOption("none", "None"), LelloSegmentedOption("daily", "Daily"), LelloSegmentedOption("interval", "Interval")), kind,
                { kind = it; if (kind == "none") enabled = false }, label = "Repeat", enabled = editable)
        }
        if (kind == "daily") {
            LelloTextField(time, { time = it }, { Text("Time (HH:mm)") }, enabled = editable, modifier = field)
            LelloTextField(zone, { zone = it }, { Text("Timezone (IANA)") }, enabled = editable, modifier = field)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Weekdays · none selected means every day", style = LelloTextStyles.caption)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday").forEachIndexed { index, label ->
                        val day = index + 1
                        LelloFilterChip(day in weekdays, { weekdays = if (day in weekdays) weekdays - day else weekdays + day }, { Text(label.take(3)) },
                            Modifier.semantics { contentDescription = label }, enabled = editable,
                            leadingIcon = if (day in weekdays) ({ Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }) else null)
                    }
                }
            }
        } else if (kind == "interval") {
            LelloTextField(seconds, { seconds = it }, { Text("Interval in seconds") }, enabled = editable, modifier = field,
                supportingText = { Text("Elapsed interval; first run is one interval after enabling or changing it.") })
        }
        val destinations = value.optJSONArray("destinations")
        Muted(if (destinations == null || destinations.length() == 0) "No delivery destinations configured. Enabling a schedule requires one."
            else "Scheduled runs send results to: " + (0 until destinations.length()).joinToString { destinations.getString(it) })
        Muted("Pausing affects future runs. Runs already started continue.")
        error?.let { LelloAlert(it, Modifier.fillMaxWidth(), tone = LelloTone.Error) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LelloButton({
                try { val schedule = scheduleDraft(kind, time.trim(), zone.trim(), seconds.trim(), weekdays.toSet()); save(enabled && schedule != null, schedule) }
                catch (e: IllegalArgumentException) { error = e.message }
                catch (e: IllegalStateException) { error = e.message }
            }, enabled = editable) { Text("Save schedule") }
            cancel()
        }
    }
}
