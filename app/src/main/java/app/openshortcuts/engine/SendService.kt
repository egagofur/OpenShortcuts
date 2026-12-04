package app.openshortcuts.engine

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred

class SendService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }
    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.packageName?.toString() in CallWatcher.WHATSAPP
        ) lastWhatsAppScreen = event.className?.toString().orEmpty()
        val job = pending ?: return
        if (SystemClock.elapsedRealtime() > job.deadline) { pending = null; job.done.complete(false); return }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg !in CallWatcher.WHATSAPP || lockShowing()) return
        if (job.group != null && !job.picked) { pickGroup(root, pkg, job); return }
        val entry = root.findAccessibilityNodeInfosByViewId("$pkg:id/entry").firstOrNull()
            ?: find(root) { it.isEditable }
        if (entry?.text?.toString()?.trim() != job.text.trim()) return
        val send = root.findAccessibilityNodeInfosByViewId("$pkg:id/send").firstOrNull()
            ?: find(root) { n -> n.isClickable && n.contentDescription?.toString()?.trim()?.lowercase() in SEND_LABELS }
            ?: return
        if (send.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.i("SendService", "pressed Send")
            pending = null
            job.done.complete(true)
        }
    }

    /**
     * WhatsApp's "Send to…" screen: search the group's name, select the one row whose name matches
     * exactly (ignoring emoji and case), then press Send or leave it for the user.
     */
    private fun pickGroup(root: AccessibilityNodeInfo, pkg: String, job: Job) {
        val want = normalize(job.group!!)
        fun ids(id: String) = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
        val send = ids("send").firstOrNull()
        val recipients = ids("recipients").firstOrNull()?.text?.toString()
        if (send != null && recipients != null) {
            if (normalize(recipients) != want) { finish(job, false, "WhatsApp picked “$recipients” instead. Nothing was sent."); return }
            job.picked = true
            if (!job.auto) { finish(job, true); return }
            if (send.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { Log.i("SendService", "pressed Send to group"); finish(job, true) }
            return
        }
        val search = ids("search_src_text").firstOrNull()
        if (search == null) {
            ids("menuitem_search").firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            return
        }
        if (normalize(search.text?.toString().orEmpty()) != want) {
            search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, job.group)
            })
            job.searchedAt = SystemClock.elapsedRealtime()
            return
        }
        // Results filter as you type; let them settle before trusting the list.
        if (SystemClock.elapsedRealtime() - job.searchedAt < 600) { recheck(job); return }
        val rows = ids("contactpicker_row_name").filter { normalize(it.text?.toString().orEmpty()) == want }
        when {
            rows.isEmpty() -> recheck(job) // still loading; the deadline ends it
            rows.size > 1 -> finish(job, false, "More than one WhatsApp chat is called “${job.group}”. Pick it from the Groups list instead.")
            job.tapped -> recheck(job)
            else -> {
                val row = rows[0]
                var n: AccessibilityNodeInfo? = row
                while (n != null && !(n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK))) n = n.parent
                if (n == null) tap(row)
                job.tapped = true
                recheck(job)
            }
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** WhatsApp may go quiet after a change; look again shortly instead of waiting for its next event. */
    private fun recheck(job: Job) {
        handler.postDelayed({
            if (pending !== job || job.picked) return@postDelayed
            if (SystemClock.elapsedRealtime() > job.deadline) { finish(job, false); return@postDelayed }
            val root = rootInActiveWindow ?: return@postDelayed
            val pkg = root.packageName?.toString() ?: return@postDelayed
            if (pkg in CallWatcher.WHATSAPP) pickGroup(root, pkg, job)
        }, 700)
    }

    private fun tap(node: AccessibilityNodeInfo) {
        val r = android.graphics.Rect().also(node::getBoundsInScreen)
        val path = android.graphics.Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        dispatchGesture(
            android.accessibilityservice.GestureDescription.Builder()
                .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60)).build(),
            null, null,
        )
    }

    private fun finish(job: Job, ok: Boolean, why: String? = null) {
        if (pending === job) pending = null
        job.error = why
        job.done.complete(ok)
    }

    private fun find(node: AccessibilityNodeInfo, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (match(node)) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { c -> find(c, match)?.let { return it } }
        return null
    }

    class Job(
        val text: String, @Volatile var deadline: Long,
        /** Set when the chat must first be found by name on WhatsApp's "Send to…" screen. */
        val group: String? = null, val auto: Boolean = true,
        val done: CompletableDeferred<Boolean> = CompletableDeferred(),
    ) {
        @Volatile var picked = false
        @Volatile var tapped = false
        @Volatile var searchedAt = 0L
        @Volatile var error: String? = null
    }

    companion object {
        private val SEND_LABELS = setOf("send", "kirim", "enviar", "senden", "envoyer")
        @Volatile var instance: SendService? = null
            private set
        @Volatile private var pending: Job? = null

        fun expect(text: String, timeoutMs: Long = 15_000): Job =
            Job(text, SystemClock.elapsedRealtime() + timeoutMs).also { pending = it }

        /** WhatsApp's own app lock, or the phone's App Lock, is asking for a fingerprint or PIN. */
        fun lockShowing(): Boolean {
            val svc = instance ?: return false
            val root = runCatching { svc.rootInActiveWindow }.getOrNull()
            val active = root?.packageName?.toString()
            val locked = when {
                active in APP_LOCKS -> true
                // WhatsApp's app lock is the system fingerprint prompt ("Unlock to use WhatsApp"), a System UI
                // window whose content this service (limited to WhatsApp) can't read. Only asked while a send
                // waits for WhatsApp, so System UI in front then means that prompt (or the shade: waiting is harmless).
                active == "com.android.systemui" -> true
                else -> "Authentication" in lastWhatsAppScreen && (active == null || active in CallWatcher.WHATSAPP)
            }
            val state = "$active|$lastWhatsAppScreen|$locked"
            if (state != lastLockState) { lastLockState = state; Log.i("SendService", "lock check: active=$active last=$lastWhatsAppScreen locked=$locked") }
            return locked
        }
        @Volatile private var lastLockState = ""

        /** Phone makers' App Lock screens, shown over the locked app. */
        private val APP_LOCKS = setOf("com.oplus.safecenter", "com.coloros.safecenter", "com.miui.securitycenter",
            "com.samsung.android.applock", "com.huawei.systemmanager", "com.vivo.safecenter")
        @Volatile private var lastWhatsAppScreen = ""

        fun expectGroup(name: String, text: String, auto: Boolean, timeoutMs: Long = 20_000): Job =
            Job(text, SystemClock.elapsedRealtime() + timeoutMs, group = name, auto = auto).also { pending = it }

        /** Lowercase letters, digits and single spaces only, so "🦀 Team  A" equals "team a". */
        fun normalize(s: String): String =
            s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").trim().replace(Regex(" +"), " ")

        fun cancel() { pending?.done?.complete(false); pending = null }

        fun isEnabled(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, SendService::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        /**
         * Switched on in Settings but not connected. Android leaves a service like this after the app
         * is updated or killed ("crashed"), and won't reconnect it until the switch is turned off and on.
         */
        fun stuck(ctx: Context): Boolean = isEnabled(ctx) && instance == null
    }
}
