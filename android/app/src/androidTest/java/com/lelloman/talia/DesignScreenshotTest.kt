package com.lelloman.talia

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lelloman.lellodesign.*
import com.lelloman.talia.dashboard.compose.DashboardContent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * Captures every screen of the real app shell with made-up data, for design reviews. Off by
 * default: pass the instrumentation argument `design` with a name for this window and appearance,
 * such as `phone-light`; a name ending in `dark` selects the dark appearance. Images go to
 * `design/` in the app's external cache directory.
 */
@RunWith(AndroidJUnit4::class)
class DesignScreenshotTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val application = instrumentation.targetContext.applicationContext as Application
    private val variant = InstrumentationRegistry.getArguments().getString("design").orEmpty()
    private val dark get() = variant.endsWith("dark")
    private val preferences = listOf("chats", "dashboards", "appearance", "gateway_session")

    private fun reset() {
        SessionVault(application).clear()
        preferences.forEach { application.getSharedPreferences(it, 0).edit().clear().commit() }
    }
    @Before fun prepare() {
        assumeTrue("Pass -e design <name> to capture", variant.isNotEmpty())
        reset()
    }
    @After fun cleanup() { if (variant.isNotEmpty()) reset() }

    private val day = 86_400_000L
    private val now = 1790578800000L

    private val dashboard = JSONObject(instrumentation.context.assets.open("dashboard-fixture.json").bufferedReader().use { it.readText() })

    /** Answers every native endpoint the app uses. Tests replace single operations through [override]. */
    private inner class Server {
        var override: suspend (path: String, op: String) -> JSONObject? = { _, _ -> null }
        val alerts = JSONArray("""[
          {"key":"infra-ServiceDown-simple-agents","severity":"critical","active":true,"occurrence":4,"revision":9,"updated_at":30,"message":"Simple Agents has not answered its health check for 12 minutes.","acknowledgement":null},
          {"key":"storage-data-volume","severity":"warning","active":true,"occurrence":2,"revision":5,"updated_at":20,"message":"/mnt/data has 6.2% free, below the 10% limit.","acknowledgement":{"actor":"Demo Admin"}},
          {"key":"backup-stale","severity":"warning","active":false,"occurrence":1,"revision":3,"updated_at":10,"message":"The nightly backup finished again after one missed run.","acknowledgement":null}]""")
        var sessions = JSONArray("""[
          {"id":"c1","title":"How is the disk on homelab?","running":true,"updated":$now},
          {"id":"c2","title":"Investigate report run infra-20261004-0900: what needs attention, and why?","running":false,"updated":${now - day}},
          {"id":"c3","title":"Why was the backup late?","running":false,"updated":${now - 3 * day}}]""")
        private fun step(id: String, status: String, error: String? = null) = JSONObject().put("id", id).put("status", status).put("error", error ?: JSONObject.NULL)
        private fun run(id: String) = JSONObject().put("id", id).put("report", "homelab-infrastructure").put("status", when (id) { "r1" -> "partial"; "r2" -> "running"; else -> "failed" })
            .put("severity", if (id == "r1") "warning" else JSONObject.NULL).put("period_start", now - day).put("created", now).put("send", id == "r1")
            .put("error", if (id == "r3") "The monitoring source did not answer in time." else JSONObject.NULL)
            .put("steps", JSONArray(listOf(step("service-health", "complete"),
                if (id == "r2") step("storage-capacity", "running") else step("storage-capacity", "complete"),
                when (id) { "r2" -> step("network-checks", "pending"); else -> step("network-checks", "failed", "No answer from vps-us within 30 seconds.") })))
            .put("deliveries", if (id == "r1") JSONArray("""[{"destination":"telegram-home","status":"sent","error":null}]""") else JSONArray())
            .apply { if (id == "r1") put("content", JSONObject("""{"subject":"Infrastructure report: warning","summary":"One service needs attention and one volume is almost full. Everything else is healthy.",
              "sections":[{"title":"Service checks","text":"Pezzottify and Home Assistant are reachable. Simple Agents stopped answering at 16:40."},
              {"title":"Storage","text":"/mnt/data has 6.2% free (248 GB of 4 TB). At the current rate it fills up in about three weeks."}]}""")) }
        private fun reports(op: String, args: JSONObject): JSONObject = when (op) {
            "list" -> JSONObject().put("definitions", JSONArray().apply {
                listOf("homelab-infrastructure" to "partial", "service-health" to "complete", "storage-capacity" to "failed", "daily-summary" to "running",
                    "network-checks-across-every-remote-site" to "complete", "weekly-review" to null).forEachIndexed { i, (name, status) ->
                    put(JSONObject().put("id", name).put("enabled", i % 2 == 0).put("scheduled", i % 2 == 0).put("steps", 8).put("available", true)
                        .apply { status?.let { put("latest", JSONObject().put("status", it).put("created", now - i * 3_600_000L)) } })
                }
            })
            "schedule_get" -> JSONObject("""{"id":"homelab-infrastructure","version":1,"enabled":true,"schedule":{"kind":"daily","time":"09:00","zone":"Europe/Rome","weekdays":[1,5]},"next_due":${now + day},"destinations":["telegram-home"]}""")
            "runs" -> JSONObject().put("runs", JSONArray().apply {
                listOf("r1" to "partial", "r2" to "running", "r3" to "failed", "r4" to "complete", "r5" to "complete", "r6" to "complete").forEachIndexed { i, (id, status) ->
                    put(JSONObject().put("id", id).put("status", status).put("created", now - i * day)) }
            }).put("next_before", "r6")
            else -> JSONObject().put("run", run(args.getString("id")))
        }
        private fun chats(op: String, args: JSONObject): JSONObject = when (op) {
            "list" -> JSONObject().put("sessions", sessions)
            "get" -> JSONObject().put("requests", if (args.getString("session") == "c3") JSONArray("""[
              {"id":4,"text":"Why was the backup late?","status":"error","error":"The report source did not answer.","steps":[]},
              {"id":5,"text":"Try the history instead.","status":"stopped","steps":[]}]""") else JSONArray().put(JSONObject()
                .put("id", 1).put("text", "How is the disk on homelab?").put("status", "done").put("steps", JSONArray())
                .put("answer", "# Disk check\n\nThe root filesystem is **41% free**; `/mnt/data` needs attention.\n\n## By volume\n\n| Mount | Free |\n|---|---|\n| / | 41.3% |\n| /mnt/data | 6.2% |\n\n- Check `du -sh /mnt/data/*`\n- Review [old backups](https://example.test)"))
                .put(JSONObject("""{"id":2,"text":"And since when is it filling up?","status":"running","steps":[{"label":"Checked the monitoring overview","done":true},{"label":"Read host-homelab history","done":false}]}""")))
            else -> JSONObject()
        }
        private fun wrap(value: Any) = JSONObject().put("value", value)
        private fun clients(op: String) = wrap(when (op) {
            "register" -> JSONObject().put("clientId", "c1").put("name", "Talìa Android")
            "openSlot", "selectionState" -> JSONObject().put("revision", 1)
            "delivery" -> JSONObject().put("assignment", JSONObject().put("dashboardId", "homelab").put("revision", 1)
                .put("params", JSONObject()).put("presentation", JSONObject())).put("package", dashboard.getJSONObject("package"))
            else -> JSONObject()
        })
        private fun engine(op: String, body: JSONObject) = wrap(when (op) {
            "run" -> JSONObject().put("status", "complete").put("actionId", body.getJSONObject("args").getString("actionId"))
            "read" -> dashboard.getJSONArray("values").getJSONObject(0)
            else -> JSONObject().put("revision", 1).put("values", dashboard.getJSONArray("values")).put("monitoringError", JSONObject.NULL)
        }).put("version", 1).put("epoch", body.getLong("epoch")).put("incarnation", "fixture")
        suspend fun handle(path: String, body: JSONObject?): JSONObject {
            val op = body?.optString("op").orEmpty()
            override(path, op)?.let { return it }
            val args = body?.optJSONObject("args") ?: JSONObject()
            return when (path) {
                "/native/session" -> JSONObject().put("name", "Demo Admin")
                "/native/overview" -> overview(false)
                "/native/reports" -> reports(op, args)
                "/native/chats" -> chats(op, args)
                "/native/alerts" -> JSONObject().put("alerts", alerts)
                "/native/dashboards" -> wrap(dashboard.getJSONObject("catalog"))
                "/native/clients" -> clients(op)
                "/native/engine" -> engine(op, body!!)
                "/native/exchange" -> JSONObject().put("pending", true)
                else -> JSONObject()
            }
        }
    }
    private fun overview(stale: Boolean) = System.currentTimeMillis().let { time -> JSONObject("""{
      "fetchedAt":$time,"sampledAt":$time,"stale":$stale,
      "services":[{"name":"Pezzottify","status":"up"},{"name":"Simple Agents","status":"down"},{"name":"Home Assistant","status":"up"},{"name":"Crumbles","status":"up"},{"name":"Report hub","status":"unknown"}],
      "reports":[{"id":"infra-20261004-0900","report":"infra","title":"Infrastructure report","status":"complete","created":$now,"summary":"One service needs attention. Simple Agents is unreachable; Pezzottify and Home Assistant are reachable. /mnt/data has 6.2% free."},
        {"id":"storage-20261003","report":"storage","title":"Storage capacity","status":"failed","created":${now - day},"summary":null}]}""") }

    private fun texts(node: AccessibilityNodeInfo?): List<String> = if (node == null) emptyList() else
        (if (node.isVisibleToUser) listOfNotNull(node.text?.toString(), node.contentDescription?.toString()) else emptyList()) +
            (0 until node.childCount).flatMap { texts(node.getChild(it)) }
    private fun find(node: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> = if (node == null) emptyList() else
        (if (predicate(node)) listOf(node) else emptyList()) + (0 until node.childCount).flatMap { find(node.getChild(it), predicate) }
    // Setting the service info again drops the accessibility cache, which otherwise keeps old text on wide windows.
    private val root get() = instrumentation.uiAutomation.run { serviceInfo = serviceInfo; rootInActiveWindow }
    private fun await(text: String) {
        val deadline = System.currentTimeMillis() + 20_000
        while (texts(root).none { it.contains(text) } && System.currentTimeMillis() < deadline) Thread.sleep(100)
        val seen = texts(root)
        assertTrue("missing '$text' in $seen", seen.any { it.contains(text) })
    }
    private fun click(text: String) {
        await(text)
        val clicked = (1..15).any {
            find(root) { (it.text?.toString() == text || it.contentDescription?.toString() == text) && it.isVisibleToUser }.any { found ->
                var target: AccessibilityNodeInfo? = found
                while (target != null && !target.isClickable) target = target.parent
                target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }.also { if (!it) Thread.sleep(200) }
        }
        assertTrue("could not click '$text'", clicked)
        Thread.sleep(400)
    }
    private fun navigate(label: String) {
        if (texts(root).none { it == label } || label in listOf("Alerts", "Automation", "Settings")) {
            if ("Open navigation" in texts(root)) { click("Open navigation"); Thread.sleep(300) }
        }
        click(label); Thread.sleep(600)
    }
    private fun toEnd() {
        repeat(8) {
            find(root) { it.isScrollable && it.isVisibleToUser }.lastOrNull()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            Thread.sleep(250)
        }
    }
    private fun shot(name: String) {
        instrumentation.waitForIdleSync(); Thread.sleep(900)
        val directory = File(instrumentation.targetContext.externalCacheDir, "design").apply { mkdirs() }
        instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
            File(directory, "$name-$variant.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    /** Starts the real MainActivity on a connection that talks to [server]. */
    private fun app(server: Server = Server(), session: JSONObject? = JSONObject().put("token", "n." + "a".repeat(43)), block: (ActivityScenario<MainActivity>) -> Unit) {
        session?.let { SessionVault(application).write(it.put("server", HomelabGateway.HOME)) }
        application.getSharedPreferences("appearance", 0).edit().putString("mode", if (dark) "Dark" else "Light").commit()
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, state: Bundle?) {
                if (activity !is MainActivity) return
                ViewModelProvider(activity.viewModelStore, object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        NativeConnection(application) { _, path, _, body -> server.handle(path, body) } as T
                })[NativeConnection::class.java]
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        application.registerActivityLifecycleCallbacks(callbacks)
        try { ActivityScenario.launch(MainActivity::class.java).use(block) }
        finally { application.unregisterActivityLifecycleCallbacks(callbacks) }
    }
    private fun answering(path: String, op: String? = null, reply: suspend () -> JSONObject) = Server().apply {
        override = { p, o -> if (p == path && (op == null || o == op)) reply() else null }
    }

    @Test fun signIn() {
        app(session = null) {
            await("Connect your server"); shot("overview-signed-out")
            navigate("Dashboards"); await("Connect to see dashboards"); shot("dashboards-signed-out")
            navigate("Reports"); await("Connect to view reports"); shot("reports-signed-out")
            navigate("Chats"); await("Connect to chat with"); shot("chats-signed-out")
            navigate("Alerts"); await("Sign in to view alerts"); shot("alerts-signed-out")
            navigate("Settings"); await("Sign in with LelloAuth"); shot("sign-in")
            click("Change server"); await("Hide server address"); shot("sign-in-server")
        }
        app(session = JSONObject().put("attempt", "a".repeat(43)).put("verifier", "v").put("expires", System.currentTimeMillis() + 600_000)) {
            navigate("Settings"); await("Finish signing in"); shot("sign-in-pending")
        }
    }
    @Test fun overviewScreens() {
        app { await("Pezzottify"); shot("overview"); toEnd(); shot("overview-end") }
        app(answering("/native/overview") { overview(true) }) { await("Status is out of date"); shot("overview-stale") }
        app(answering("/native/overview") { kotlinx.coroutines.awaitCancellation() }) { await("Loading your overview"); shot("overview-loading") }
        app(answering("/native/overview") { throw IOException("offline") }) { await("Could not connect"); shot("overview-error") }
    }
    @Test fun menu() {
        app {
            await("Pezzottify")
            if ("Open navigation" in texts(root)) click("Open navigation") else click("Collapse sidebar")
            shot("menu")
        }
    }
    @Test fun dashboards() {
        app {
            navigate("Dashboards"); await("Host metrics reachable"); await("Past 24 hours"); shot("dashboard")
            toEnd(); shot("dashboard-end")
        }
        app(answering("/native/clients", "delivery") { kotlinx.coroutines.awaitCancellation() }) { navigate("Dashboards"); await("vps-eu"); shot("dashboard-loading") }
        app(answering("/native/clients", "delivery") { throw IOException("offline") }) { navigate("Dashboards"); await("Reload dashboard"); shot("dashboard-error") }
        app(answering("/native/dashboards") { JSONObject("""{"value":{"dashboards":[],"defaultDashboard":""}}""") }) { navigate("Dashboards"); await("No dashboards yet"); shot("dashboards-empty") }
    }
    /** One node of every type in the dashboard language, in and outside cards. */
    @Test fun dashboardElements() {
        val tree = JSONObject("""{"id":"root","type":"Column","props":{"gap":"16dp"},"children":[
          {"id":"h","type":"Text","props":{"text":"Workshop","variant":"heading"}},
          {"id":"st","type":"Row","props":{"gap":"16dp"},"children":[
            {"id":"s1","type":"Status","props":{"text":"Reachable","tone":"success"}},{"id":"s2","type":"Status","props":{"text":"Getting warm","tone":"warning"}},
            {"id":"s3","type":"Status","props":{"text":"Stopped","tone":"error"}},{"id":"s4","type":"Status","props":{"text":"No data"}}]},
          {"id":"p","type":"Text","props":{"text":"Plain body text outside a card, as a dashboard author writes it."}},
          {"id":"c","type":"Text","props":{"text":"A caption below it","variant":"caption","tone":"muted"}},
          {"id":"g","type":"Grid","props":{"columns":2,"gap":"12dp"},"children":[
            {"id":"m1","type":"Column","props":{"surface":"card","padding":"16dp","gap":"4dp"},"children":[{"id":"m1t","type":"Text","props":{"text":"Temperature"}},{"id":"m1v","type":"Text","props":{"text":"21.4 °C","variant":"metric"}},{"id":"m1c","type":"Text","props":{"text":"last 5 min","variant":"caption","tone":"muted"}}]},
            {"id":"m2","type":"Column","props":{"surface":"card","padding":"16dp","gap":"4dp"},"children":[{"id":"m2t","type":"Text","props":{"text":"Humidity"}},{"id":"m2v","type":"Text","props":{"text":"71%","variant":"metric","tone":"warning"}},{"id":"m2s","type":"Status","props":{"text":"Above target","tone":"warning"}}]}]},
          {"id":"ch","type":"Column","props":{"surface":"card","padding":"20dp","gap":"8dp"},"children":[{"id":"cht","type":"Text","props":{"text":"Power"}},
            {"id":"chart","type":"Chart","props":{"values":[10,14,null,22,30,28,41,55,38],"label":"Past hour","height":"100dp"}}]},
          {"id":"seg","type":"SegmentedControl","props":{"label":"Range"},"children":[
            {"id":"d","type":"Button","props":{"text":"24h","selected":true,"onClick":{"action":"x"}}},{"id":"w","type":"Button","props":{"text":"7 days","selected":false,"onClick":{"action":"x"}}},{"id":"mo","type":"Button","props":{"text":"30 days","selected":false,"onClick":{"action":"x"}}}]},
          {"id":"ctl","type":"Column","props":{"surface":"card","padding":"20dp","gap":"12dp"},"children":[{"id":"ctlt","type":"Text","props":{"text":"Controls"}},
            {"id":"sl","type":"Slider","props":{"label":"Target","min":0,"max":100,"value":40,"onChange":{"action":"x"}}},
            {"id":"sw","type":"Switch","props":{"label":"Show details","value":true,"onChange":{"action":"x"}}},
            {"id":"me","type":"Meter","props":{"label":"Disk used","value":62}},{"id":"me2","type":"Meter","props":{"label":"Disk used","value":94,"tone":"error"}},
            {"id":"bts","type":"Row","props":{"gap":"8dp"},"children":[{"id":"b1","type":"Button","props":{"text":"Apply value","onClick":{"action":"x"}}},{"id":"b2","type":"Button","props":{"text":"Not now","enabled":false}}]}]}]}""")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    LelloTheme(product = "blue", dark = dark) {
                        LelloScaffold(productName = "Talìa", title = "workshop", destinations = emptyList(), selectedId = "", onNavigate = {}) { insets ->
                            LelloWorkspace(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).verticalScroll(rememberScrollState())) {
                                DashboardContent(tree, { _, _, _ -> }, Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
            await("Getting warm"); shot("dashboard-elements"); toEnd(); shot("dashboard-elements-end")
        }
    }
    @Test fun reports() {
        app {
            navigate("Reports"); await("6 of 6 reports"); shot("reports")
            click("Filter"); await("Never run"); shot("reports-filter"); click("Never run"); click("Apply"); await("1 of 6 reports"); shot("reports-filtered")
            click("Remove Status: Never run"); await("6 of 6 reports")
            scenarioSelect("homelab-infrastructure"); await("Next run"); shot("report-history")
            click("Edit schedule"); await("Schedule enabled"); shot("report-schedule"); toEnd(); shot("report-schedule-end")
        }
        app(session = run("r1")) { navigate("Reports"); await("Infrastructure report: warning"); shot("report-run"); toEnd(); shot("report-run-end") }
        app(session = run("r2")) { navigate("Reports"); await("storage-capacity"); shot("report-running") }
        app(session = run("r3")) { navigate("Reports"); await("The monitoring source"); shot("report-failed") }
        app(answering("/native/reports") { throw IOException("offline") }) { navigate("Reports"); await("Could not refresh Reports"); shot("reports-error") }
    }
    private fun run(id: String) = JSONObject().put("token", "n." + "a".repeat(43)).put("reportSelected", "homelab-infrastructure").put("reportRunSelected", id)
    private fun scenarioSelect(report: String) = click(report)

    @Test fun chats() {
        app {
            navigate("Chats"); await("Why was the backup late?"); shot("chats")
            click("How is the disk on homelab?"); await("Read host-homelab history"); await("41% free"); shot("chat")
            click("Chat actions"); await("Rename"); shot("chat-menu")
            click("Rename"); await("Chat title"); shot("chat-rename"); click("Cancel")
            click("Chat actions"); click("Delete"); await("Delete this chat?"); shot("chat-delete"); click("Cancel")
            click("Back to chats"); click("Why was the backup late?"); await("Stopped before an answer"); shot("chat-failed")
            click("Back to chats"); click("New chat"); await("Questions can cover"); shot("chat-new")
        }
        app(Server().apply { sessions = JSONArray() }) { navigate("Chats"); await("It never changes anything"); shot("chats-empty") }
    }
    @Test fun alerts() {
        app {
            navigate("Alerts"); await("Simple Agents has not"); shot("alerts")
            click("Show resolved"); await("Hide resolved"); shot("alerts-resolved")
        }
        app(answering("/native/alerts") { JSONObject("""{"alerts":[]}""") }) { navigate("Alerts"); await("No active alerts"); shot("alerts-empty") }
        app(answering("/native/alerts") { throw IOException("offline") }) { navigate("Alerts"); await("Could not confirm"); shot("alerts-error") }
    }
    @Test fun settingsAndAutomation() {
        app {
            await("Pezzottify"); navigate("Automation"); await("coming next"); shot("automation")
            navigate("Settings"); await("Signed in with LelloAuth"); shot("settings"); toEnd(); shot("settings-end")
        }
        app {
            navigate("Settings"); await("Signed in with LelloAuth"); click("Sign out"); await("You will need to sign in again"); shot("sign-out"); click("Cancel")
        }
    }
}
