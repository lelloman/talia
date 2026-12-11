package com.lelloman.talia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/** What a decrypted Talìa push asks the device to do. */
internal sealed interface PushAction {
    data class Show(
        val channel: String,
        val tag: String,
        val title: String,
        val text: String,
        val page: String,
        val run: String,
        val report: String,
    ) : PushAction
    /** A resolved or acknowledged incident withdraws its earlier notification. */
    data class Cancel(val tag: String) : PushAction
    data object Ignore : PushAction
}

/** Maps the engine's Web Push payload (see engine/src/notification_outbox.rs) to a notification. */
internal object PushPayload {
    fun parse(content: ByteArray): PushAction {
        val message = runCatching { JSONObject(String(content, Charsets.UTF_8)) }.getOrNull() ?: return PushAction.Ignore
        val payload = message.optJSONObject("payload") ?: return PushAction.Ignore
        fun flag(name: String) = payload.optBoolean(name, payload.optInt(name) == 1)
        return when (message.optString("type")) {
            "incident.state" -> {
                val key = payload.optString("key").ifEmpty { return PushAction.Ignore }
                val tag = "incident:$key"
                if (!flag("active") || flag("acknowledged")) PushAction.Cancel(tag)
                else PushAction.Show("incidents", tag, payload.optString("title").ifEmpty { "Talìa" },
                    payload.optString("summary"), "overview", "", "")
            }
            "report.completed" -> {
                val run = payload.optString("run_id").ifEmpty { return PushAction.Ignore }
                PushAction.Show("reports", "report:$run", payload.optString("title").ifEmpty { "Talìa" },
                    payload.optString("summary"), "reports", run, payload.optString("report_id"))
            }
            else -> PushAction.Ignore
        }
    }
}

/**
 * UnifiedPush state shared by the UI and the push service, including in the Paravoid payload
 * process. The service only records endpoints; the signed-in UI sends them to the engine,
 * because requests need the session and the homelab gateway route it owns.
 */
internal object TaliaNotifications {
    const val INSTANCE = "talia"
    data class State(
        /** The user asked for notifications on this device. */
        val wanted: Boolean = false,
        /** Endpoint and Web Push keys waiting to be sent to the engine. */
        val pending: JSONObject? = null,
        /** Engine subscription currently receiving notifications. */
        val subscription: String? = null,
        /** Engine subscription to withdraw (replaced or unregistered endpoint). */
        val stale: String? = null,
        val message: String? = null,
    )
    @Volatile private var vault: SessionVault? = null
    private val flow = MutableStateFlow(State())
    @Volatile private var loaded = false

    private fun vault(context: Context) = vault ?: SessionVault(context.applicationContext, "push_state").also { vault = it }
    @Synchronized fun state(context: Context): StateFlow<State> {
        if (!loaded) {
            val saved = vault(context).read() ?: JSONObject()
            flow.value = State(saved.optBoolean("wanted"), saved.optJSONObject("pending"),
                saved.optString("subscription").ifEmpty { null }, saved.optString("stale").ifEmpty { null },
                saved.optString("message").ifEmpty { null })
            loaded = true
        }
        return flow
    }
    @Synchronized fun update(context: Context, change: (State) -> State) {
        val next = change(state(context).value)
        vault(context).write(JSONObject().put("wanted", next.wanted).putOpt("pending", next.pending)
            .putOpt("subscription", next.subscription).putOpt("stale", next.stale).putOpt("message", next.message))
        flow.value = next
    }

    /** Prefers LelloStore, then the distributor already in use, then any installed one. */
    fun chooseDistributor(context: Context): String? {
        val installed = UnifiedPush.getDistributors(context)
        val saved = UnifiedPush.getSavedDistributor(context)
        return when {
            BuildConfig.STORE_PACKAGE in installed -> BuildConfig.STORE_PACKAGE
            saved != null && saved in installed -> saved
            else -> installed.firstOrNull()
        }
    }
    fun register(context: Context, vapid: String) {
        val distributor = chooseDistributor(context)
            ?: throw IllegalStateException("No UnifiedPush distributor installed")
        UnifiedPush.saveDistributor(context, distributor)
        update(context) { it.copy(wanted = true, message = "Waiting for LelloStore to register Talìa…") }
        UnifiedPush.register(context, INSTANCE, "Talìa notifications", vapid)
    }
    /** Stops delivery on this device; the returned subscription must still be withdrawn from the engine. */
    fun unregister(context: Context): String? {
        val current = state(context).value
        runCatching { UnifiedPush.unregister(context, INSTANCE) }
        update(context) { State() }
        return current.subscription ?: current.stale
    }

    fun channels(context: Context): NotificationManager {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("reports", "Reports", NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel("incidents", "Incidents", NotificationManager.IMPORTANCE_HIGH))
        return manager
    }
    fun present(context: Context, action: PushAction) {
        val manager = channels(context)
        when (action) {
            is PushAction.Cancel -> manager.cancel(action.tag, 0)
            is PushAction.Show -> {
                val intent = Intent(context, MainActivity::class.java).putExtra("notificationPage", action.page)
                    .putExtra("notificationRun", action.run).putExtra("notificationReport", action.report)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                val open = PendingIntent.getActivity(context, action.tag.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val notification = Notification.Builder(context, action.channel)
                    .setSmallIcon(R.drawable.ic_talia).setContentTitle(action.title)
                    .setContentText(action.text).setStyle(Notification.BigTextStyle().bigText(action.text))
                    .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE).build()
                // Receiving works without the notification permission; posting is then skipped.
                try { manager.notify(action.tag, 0, notification) } catch (ignored: SecurityException) {}
            }
            PushAction.Ignore -> {}
        }
    }
}

/** Receives decrypted UnifiedPush events from the connector. */
class TaliaPushService : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        if (instance != TaliaNotifications.INSTANCE) return
        val keys = endpoint.pubKeySet
        if (!TaliaNotifications.state(this).value.wanted || keys == null) {
            TaliaNotifications.update(this) { it.copy(message = if (keys == null) "LelloStore returned no encryption keys." else it.message) }
            return
        }
        val pending = JSONObject().put("endpoint", endpoint.url).put("p256dh", keys.pubKey).put("auth", keys.auth)
        TaliaNotifications.update(this) { it.copy(pending = pending, message = "Confirming notifications with Talìa…") }
    }
    override fun onMessage(message: PushMessage, instance: String) {
        val state = TaliaNotifications.state(this).value
        if (instance != TaliaNotifications.INSTANCE || !message.decrypted || !state.wanted || state.subscription == null) return
        TaliaNotifications.present(this, PushPayload.parse(message.content))
    }
    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        if (instance != TaliaNotifications.INSTANCE) return
        val text = when (reason) {
            FailedReason.ACTION_REQUIRED -> "LelloStore refused the registration. Check LelloStore's connection status and that Talìa's server key is approved."
            FailedReason.VAPID_REQUIRED -> "LelloStore requires a server key. Update Talìa's server."
            FailedReason.NETWORK -> "LelloStore could not reach its server. Try again later."
            FailedReason.INTERNAL_ERROR -> "LelloStore could not register Talìa. Sign in to LelloStore and enable Shared notifications."
        }
        TaliaNotifications.update(this) {
            // A transient failure keeps a working subscription; anything else turns notifications off.
            if (it.subscription != null && reason == FailedReason.NETWORK) it.copy(message = text)
            else TaliaNotifications.State(stale = it.subscription ?: it.stale, message = text)
        }
    }
    override fun onUnregistered(instance: String) {
        if (instance != TaliaNotifications.INSTANCE) return
        TaliaNotifications.update(this) {
            if (!it.wanted) it
            else TaliaNotifications.State(stale = it.subscription ?: it.stale, message = "LelloStore removed Talìa's notification registration.")
        }
    }
    override fun onTempUnavailable(instance: String) {
        if (instance != TaliaNotifications.INSTANCE) return
        TaliaNotifications.update(this) { it.copy(message = "LelloStore is temporarily unavailable.") }
    }
}
