package com.lelloman.talia

import android.app.Application
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lelloman.lellodesign.*
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Signing out from Settings asks first; only its confirmation ends the session. */
@RunWith(AndroidJUnit4::class)
class SignOutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val application = instrumentation.targetContext.applicationContext as Application
    private val vault get() = SessionVault(application)
    private val explanation = "You will need to sign in again to see your services and reports."
    @Volatile private var logouts = 0
    @Volatile private var refresh: CompletableDeferred<Unit>? = null

    @Before fun seed() { vault.write(JSONObject().put("server", "https://talia.test").put("token", "n." + "a".repeat(43))) }
    @After fun cleanup() { vault.clear() }

    private fun nodes(node: AccessibilityNodeInfo? = instrumentation.uiAutomation.run { serviceInfo = serviceInfo; rootInActiveWindow }): List<AccessibilityNodeInfo> =
        if (node == null) emptyList() else listOf(node) + (0 until node.childCount).flatMap { nodes(node.getChild(it)) }
    private fun shown(text: String) = nodes().any { it.text?.toString() == text }
    private fun until(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (!condition()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < deadline)
            Thread.sleep(50)
        }
    }
    private fun click(text: String) = until("click '$text'") {
        var target = nodes().firstOrNull { it.text?.toString() == text }
        while (target != null && !target.isClickable) target = target.parent
        target?.isEnabled == true && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
    private fun settled() { instrumentation.waitForIdleSync(); Thread.sleep(300) }

    private fun panel(block: (NativeConnection) -> Unit) {
        lateinit var model: NativeConnection
        instrumentation.runOnMainSync {
            model = NativeConnection(application) { _, path, _, _ ->
                when (path) {
                    "/native/logout" -> { logouts++; JSONObject() }
                    "/native/session" -> { refresh?.await(); JSONObject().put("name", "Demo Admin") }
                    else -> JSONObject().put("services", JSONArray())
                }
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { LelloTheme(product = "blue", dark = false) { LelloWorkspace(Modifier.safeDrawingPadding()) { ConnectionPanel(model) {} } } }
            }
            block(model)
        }
    }

    @Test fun openingAndDismissingKeepTheSession() = panel { model ->
        click("Sign out"); until("dialog") { shown(explanation) }
        assertEquals(0, logouts)
        click("Cancel"); until("dialog closed") { !shown(explanation) }
        click("Sign out"); until("dialog") { shown(explanation) }
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        until("dialog closed by Back") { !shown(explanation) }
        settled()
        assertEquals(0, logouts)
        assertTrue(model.signedIn)
        assertNotNull(vault.read())
    }
    @Test fun confirmingSignsOutOnce() = panel { model ->
        click("Sign out"); until("dialog") { shown(explanation) }
        click("Sign out"); until("signed out") { !model.signedIn }
        until("sign-in form") { shown("Sign in with LelloAuth") }
        settled()
        assertFalse(shown(explanation))
        assertEquals(1, logouts)
        assertNull(vault.read())
    }
    @Test fun confirmingDuringABackgroundRefreshStillSignsOut() = panel { model ->
        click("Sign out"); until("dialog") { shown(explanation) }
        val pending = CompletableDeferred<Unit>().also { refresh = it }
        instrumentation.runOnMainSync { model.refresh() }
        until("refreshing") { model.busy }
        click("Sign out"); settled()
        assertEquals(0, logouts)
        assertTrue(shown(explanation))
        pending.complete(Unit)
        until("signed out") { !model.signedIn }
        assertEquals(1, logouts)
    }
}
