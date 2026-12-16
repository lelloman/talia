package com.lelloman.talia

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.lelloman.lellodesign.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

internal class AlertModel(private val call: suspend (JSONObject) -> JSONObject) {
    var alerts by mutableStateOf<List<JSONObject>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var forbidden by mutableStateOf(false); private set
    /** True when [message] reports a failure, false when it confirms an acknowledgement. */
    var failed by mutableStateOf(false); private set
    private suspend fun rpc(op: String, args: JSONObject = JSONObject()): JSONObject {
        val result = call(JSONObject().put("op", op).put("args", args))
        check(!result.has("error")) { result.optString("error") }
        return result
    }
    private fun failure(e: Exception) {
        forbidden = e is ApiFailure && e.status == 403; failed = true
        message = when {
            forbidden -> "Alerts requires an administrator account."
            e is ApiFailure && e.status == 401 -> "Your session expired. Sign in again."
            e is ApiFailure && e.status in listOf(404, 405) -> "This server needs the alerts update."
            e is ApiFailure && e.status == 409 -> "This alert changed. Refresh and review it before acknowledging again."
            else -> "Could not confirm the latest alert state. Check your connection and refresh."
        }
    }
    private suspend fun load() {
        val list = rpc("snapshot").getJSONArray("alerts")
        alerts = (0 until list.length()).map { list.getJSONObject(it) }
            .sortedWith(compareByDescending<JSONObject> { it.getBoolean("active") }.thenByDescending { it.optLong("updated_at") })
        loaded = true; forbidden = false
    }
    suspend fun refresh() {
        if (busy) return
        busy = true
        try { load(); message = null; failed = false }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure(e) }
        finally { busy = false }
    }
    suspend fun acknowledge(alert: JSONObject) {
        if (busy) return
        busy = true
        try {
            rpc("acknowledge", JSONObject().put("key", alert.getString("key"))
                .put("occurrence", alert.getLong("occurrence")).put("expected", alert.getLong("revision"))
                .put("requestId", UUID.randomUUID().toString()))
            load()
            failed = false
            message = "Acknowledged. Reminders for this occurrence have stopped."
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure(e) }
        finally { busy = false }
    }
}

@Composable
internal fun AlertsScreen(connection: NativeConnection, modifier: Modifier = Modifier, settings: () -> Unit) {
    if (!connection.signedIn) {
        LelloWorkspace(modifier.verticalScroll(rememberScrollState())) {
            LelloState("Connect to view alerts", "Sign in to view alerts.", Modifier.fillMaxWidth(), icon = { StateIcon(Icons.Outlined.Notifications) },
                action = { LelloButton(settings) { Text("Open Settings") } })
        }
        return
    }
    val model = connection.alerts
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var showResolved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { model.refresh(); delay(30000) }
        }
    }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = pageGutter(), vertical = if (wideLayout()) LelloDimensions.workspaceTop else 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Muted("Acknowledge an alert to stop its reminders. It stays active until the condition recovers. New incidents can notify again.", Modifier.widthIn(max = 720.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LelloOutlinedButton({ scope.launch { model.refresh() } }, enabled = !model.busy) { Text("Refresh") }
                    LelloTextButton({ showResolved = !showResolved }) { Text(if (showResolved) "Hide resolved" else "Show resolved") }
                }
                model.message?.let { LelloAlert(it, Modifier.fillMaxWidth(), tone = if (model.failed) LelloTone.Warning else LelloTone.Success) }
            }
        }
        if (!model.loaded && model.message == null) item {
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) { LelloLoader("Loading alerts…") }
        }
        if (!model.forbidden) {
            val visible = model.alerts.filter { showResolved || it.getBoolean("active") }
            if (model.loaded && visible.isEmpty()) item {
                LelloState(if (showResolved) "No alerts" else "No active alerts", "New incidents will appear here.", Modifier.fillMaxWidth(),
                    illustration = { LelloIllustration(LelloIllustrationKind.Empty) })
            }
            items(visible, key = { it.getString("key") }) { alert ->
                val active = alert.getBoolean("active")
                val severity = alert.getString("severity")
                val acknowledgement = alert.optJSONObject("acknowledgement")
                LelloCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(alert.getString("key"), style = MaterialTheme.typography.titleMedium)
                        LelloStatus("${severity.replaceFirstChar { it.uppercase() }} · ${if (active) "Active" else "Resolved"}", tone = when {
                            !active -> LelloTone.Success
                            severity in listOf("critical", "error") -> LelloTone.Error
                            severity == "info" -> LelloTone.Info
                            else -> LelloTone.Warning
                        })
                    }
                    Text(alert.getString("message"), Modifier.widthIn(max = 720.dp))
                    if (acknowledgement != null) Text("Acknowledged by ${acknowledgement.optString("actor")}", style = LelloTextStyles.caption)
                    else if (active) LelloOutlinedButton({ scope.launch { model.acknowledge(alert) } }, enabled = !model.busy) { Text("Acknowledge") }
                }
            }
        }
    }
}
