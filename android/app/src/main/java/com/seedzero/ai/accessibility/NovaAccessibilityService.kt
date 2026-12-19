package com.seedzero.ai.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.lang.ref.WeakReference
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Opt-in, request-driven accessibility bridge. Accessibility events are deliberately ignored:
 * screen text is inspected only while a user-confirmed NOVA action is executing.
 */
class NovaAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        NovaAccessibilityBridge.attach(this)
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) {
        // No continuous observation, event logging, screenshot capture, or background automation.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        NovaAccessibilityBridge.detach(this)
        super.onDestroy()
    }

    internal fun inspectOnMain(expectedPackage: String?, textToClick: String?, waitForExternalWindow: Boolean): InspectResult {
        check(Looper.myLooper() == Looper.getMainLooper())
        val root = rootInActiveWindow ?: return InspectResult.Retry("No active accessibility window is available yet.")
        try {
            val activePackage = root.packageName?.toString().orEmpty()
            if (activePackage.isBlank()) return InspectResult.Retry("The active window has no readable app identity yet.")
            if (activePackage == packageName) {
                return if (waitForExternalWindow) InspectResult.Retry("Waiting for the external app to open.")
                else InspectResult.Failure("NOVA cannot read or click controls inside its own screen. Open the website in another app, then run a reviewed plan such as “open URL and then read current page”.")
            }
            if (expectedPackage != null && activePackage != expectedPackage) {
                return InspectResult.Retry("The foreground app changed. Expected $expectedPackage but found $activePackage.")
            }

            val requested = textToClick?.trim()?.replace(Regex("\\s+"), " ")
            if (requested != null) return clickExactVisibleLabel(root, activePackage, requested)
            return readVisibleText(root, activePackage)
        } finally {
            root.recycle()
        }
    }

    private fun readVisibleText(root: AccessibilityNodeInfo, activePackage: String): InspectResult {
        val text = LinkedHashSet<String>()
        var visited = 0
        var totalChars = 0
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (visited >= MAX_NODES || depth > MAX_DEPTH || totalChars >= MAX_SCREEN_CHARS) return
            visited++
            if (!node.isVisibleToUser || node.isPassword || node.isEditable) return
            val raw = node.text?.toString()?.take(MAX_NODE_CHARS)
                ?: node.contentDescription?.toString()?.take(MAX_NODE_CHARS)
            val clean = raw?.replace(Regex("[\\u0000-\\u001f\\u007f]+"), " ")?.replace(Regex("\\s+"), " ")?.trim()
            if (!clean.isNullOrBlank() && clean !in text && totalChars < MAX_SCREEN_CHARS) {
                val bounded = clean.take(MAX_SCREEN_CHARS - totalChars)
                if (bounded.isNotBlank()) {
                    text += bounded
                    totalChars += bounded.length
                }
            }
            for (index in 0 until node.childCount) {
                if (visited >= MAX_NODES || totalChars >= MAX_SCREEN_CHARS) break
                val child = try { node.getChild(index) } catch (_: Exception) { null } ?: continue
                try { visit(child, depth + 1) } finally { child.recycle() }
            }
        }
        visit(root, 0)
        val pageText = text.joinToString("\n").take(MAX_SCREEN_CHARS)
        if (pageText.isBlank()) return InspectResult.Failure("No readable, non-editable text was exposed by $activePackage. NOVA did not take a screenshot or inspect hidden page data.")
        return InspectResult.Screen(activePackage, pageText)
    }

    private fun clickExactVisibleLabel(root: AccessibilityNodeInfo, activePackage: String, requested: String): InspectResult {
        var visited = 0
        val matches = ArrayList<AccessibilityNodeInfo>(2)
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (visited >= MAX_NODES || depth > MAX_DEPTH || matches.size > 1) return
            visited++
            if (!node.isVisibleToUser || node.isPassword || node.isEditable) return
            val label = (node.text?.toString() ?: node.contentDescription?.toString())
                ?.replace(Regex("\\s+"), " ")?.trim()
            if (label != null && label.equals(requested, ignoreCase = true)) {
                // Keep a copy; every node returned by the framework is recycled by its owner.
                matches += AccessibilityNodeInfo.obtain(node)
            }
            for (index in 0 until node.childCount) {
                if (visited >= MAX_NODES || matches.size > 1) break
                val child = try { node.getChild(index) } catch (_: Exception) { null } ?: continue
                try { visit(child, depth + 1) } finally { child.recycle() }
            }
        }
        visit(root, 0)
        if (matches.size > 1) {
            matches.forEach { it.recycle() }
            return InspectResult.Failure("More than one visible control is labelled “$requested”. NOVA did not choose between them.")
        }
        val match = matches.singleOrNull()
            ?: return InspectResult.Failure("No exact visible label “$requested” was found in $activePackage. NOVA did not guess or click a similar item.")
        try {
            var candidate: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(match)
            var ancestorsVisited = 0
            while (candidate != null && ancestorsVisited++ <= MAX_ANCESTORS) {
                if (candidate.isClickable && candidate.isEnabled) {
                    val clicked = try { candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Exception) { false }
                    candidate.recycle()
                    return if (clicked) InspectResult.Clicked(activePackage, requested)
                    else InspectResult.Failure("Android rejected the click on “$requested”.")
                }
                val parent = try { candidate.parent } catch (_: Exception) { null }
                candidate.recycle()
                candidate = parent
            }
            candidate?.recycle()
            return InspectResult.Failure("“$requested” is visible, but it is not an enabled clickable control. NOVA did not perform a coordinate tap.")
        } finally {
            match.recycle()
        }
    }

    internal sealed interface InspectResult {
        data class Screen(val packageName: String, val text: String) : InspectResult
        data class Clicked(val packageName: String, val label: String) : InspectResult
        data class Failure(val message: String) : InspectResult
        data class Retry(val message: String) : InspectResult
    }

    companion object {
        private const val MAX_NODES = 500
        private const val MAX_DEPTH = 24
        private const val MAX_NODE_CHARS = 500
        private const val MAX_SCREEN_CHARS = 6_000
        private const val MAX_ANCESTORS = 12
    }
}

/** Consent, system enablement, and the short-lived service connection gate every request. */
object NovaAccessibilityBridge {
    private const val PREFS = "nova_accessibility_consent"
    private const val KEY_ACCEPTED = "user_accepted_screen_access"
    private const val WAIT_FOR_EXTERNAL_WINDOW_MS = 10_000L
    private const val SERVICE_CALL_TIMEOUT_MS = 2_000L

    @Volatile private var serviceRef: WeakReference<NovaAccessibilityService>? = null

    fun isConsentAccepted(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_ACCEPTED, false)

    fun setConsentAccepted(context: Context, accepted: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ACCEPTED, accepted).apply()
    }

    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val expected = ComponentName(context, NovaAccessibilityService::class.java)
        return enabled.split(':').any { flattened ->
            ComponentName.unflattenFromString(flattened)?.let { it == expected } == true
        }
    }

    fun activePackage(context: Context): String? {
        if (!isConsentAccepted(context) || !isServiceEnabled(context)) return null
        val service = serviceRef?.get() ?: return null
        val result = callOnMain(service) { service.activeWindowPackage() }
        return result?.takeIf(String::isNotBlank)
    }

    fun readVisibleScreen(
        context: Context,
        expectedPackage: String?,
        waitForExternalWindow: Boolean
    ): InspectResponse = inspect(context, expectedPackage, waitForExternalWindow, null)

    fun clickVisibleText(
        context: Context,
        expectedPackage: String?,
        waitForExternalWindow: Boolean,
        exactLabel: String
    ): InspectResponse = inspect(context, expectedPackage, waitForExternalWindow, exactLabel)

    private fun inspect(
        context: Context,
        expectedPackage: String?,
        waitForExternalWindow: Boolean,
        textToClick: String?
    ): InspectResponse {
        if (!isConsentAccepted(context)) return InspectResponse.Error("NOVA does not have your current accessibility consent. Review and accept the disclosure in Settings first.")
        if (!isServiceEnabled(context)) return InspectResponse.Error("NOVA's optional accessibility service is not enabled in Android Settings.")
        if (textToClick != null && (expectedPackage == null || waitForExternalWindow)) {
            return InspectResponse.Error("Cannot safely verify which app would receive this tap. No control was activated.")
        }
        val service = serviceRef?.get() ?: return InspectResponse.Error("Android has not connected NOVA's accessibility service yet. Check its status in NOVA Settings and try again.")
        val deadline = SystemClock.elapsedRealtime() + if (waitForExternalWindow) WAIT_FOR_EXTERNAL_WINDOW_MS else 0L
        var lastRetry = "The active screen is not ready."
        do {
            val result = callOnMain(service) {
                if (!isConsentAccepted(context) || !isServiceEnabled(context)) {
                    NovaAccessibilityService.InspectResult.Failure("Screen access was revoked. No action was performed.")
                } else service.inspectOnMain(expectedPackage, textToClick, waitForExternalWindow)
            }
                ?: return InspectResponse.Error("Android did not respond to the accessibility request in time.")
            when (result) {
                is NovaAccessibilityService.InspectResult.Screen -> return InspectResponse.Screen(result.packageName, result.text)
                is NovaAccessibilityService.InspectResult.Clicked -> return InspectResponse.Clicked(result.packageName, result.label)
                is NovaAccessibilityService.InspectResult.Failure -> return InspectResponse.Error(result.message)
                is NovaAccessibilityService.InspectResult.Retry -> {
                    lastRetry = result.message
                    if (!waitForExternalWindow || SystemClock.elapsedRealtime() >= deadline) break
                    SystemClock.sleep(150L)
                }
            }
        } while (SystemClock.elapsedRealtime() <= deadline)
        return InspectResponse.Error(if (waitForExternalWindow) "$lastRetry Timed out waiting for an external screen." else lastRetry)
    }

    private fun <T> callOnMain(service: NovaAccessibilityService, operation: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return try { operation() } catch (_: Exception) { null }
        val task = FutureTask { operation() }
        service.postToMain { task.run() }
        return try {
            task.get(SERVICE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            task.cancel(false)
            Thread.currentThread().interrupt()
            null
        } catch (_: Exception) {
            task.cancel(false)
            null
        }
    }

    internal fun attach(service: NovaAccessibilityService) { serviceRef = WeakReference(service) }
    internal fun detach(service: NovaAccessibilityService) {
        if (serviceRef?.get() === service) serviceRef = null
    }

    data class InspectResponse(
        val packageName: String? = null,
        val text: String? = null,
        val clickedLabel: String? = null,
        val error: String? = null
    ) {
        companion object {
            fun Screen(packageName: String, text: String) = InspectResponse(packageName = packageName, text = text)
            fun Clicked(packageName: String, label: String) = InspectResponse(packageName = packageName, clickedLabel = label)
            fun Error(message: String) = InspectResponse(error = message)
        }
    }
}

internal fun NovaAccessibilityService.activeWindowPackage(): String? = try {
    rootInActiveWindow?.let { root ->
        try { root.packageName?.toString() } finally { root.recycle() }
    }
} catch (_: Exception) { null }

internal fun NovaAccessibilityService.postToMain(block: () -> Unit) {
    Handler(Looper.getMainLooper()).post(block)
}
