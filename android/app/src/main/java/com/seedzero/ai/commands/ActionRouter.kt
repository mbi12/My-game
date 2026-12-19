package com.seedzero.ai.commands

import com.seedzero.ai.data.AssistantStore
import java.text.Normalizer
import java.util.Locale

sealed interface DeviceAction {
    data class Flashlight(val enabled: Boolean) : DeviceAction
    data class Volume(val percent: Int) : DeviceAction
    data class VolumeDelta(val percent: Int) : DeviceAction
    data class Brightness(val percent: Int) : DeviceAction
    data object AutomaticBrightness : DeviceAction
    data class OpenSettings(val section: String) : DeviceAction
    data object Camera : DeviceAction
    data object Calculator : DeviceAction
    data class MediaPlayback(val playing: Boolean) : DeviceAction
    data class Alarm(val hour: Int, val minute: Int) : DeviceAction
    data class Timer(val seconds: Int) : DeviceAction
    data class DoNotDisturb(val enabled: Boolean) : DeviceAction
    data class LaunchApp(val name: String) : DeviceAction
    data class LaunchPackage(val packageName: String) : DeviceAction
    data class Routine(val name: String, val steps: List<DeviceAction>) : DeviceAction
}

data class ActionPlan(
    val title: String,
    val explanation: String,
    val action: DeviceAction,
    val routineSteps: List<String> = emptyList()
)

data class ActionExecution(
    val message: String,
    val succeeded: Boolean,
    val needsPermission: String? = null,
    val needsSettings: String? = null,
    val appChoices: List<LaunchCandidate> = emptyList(),
    val routineNextIndex: Int? = null
)

/** Deterministic native-action router. The model never invents, authorizes, or executes actions. */
class ActionRouter(private val device: DeviceController, private val store: AssistantStore) {
    fun isValidRoutineStep(input: String): Boolean = DeviceCommandParser.parse(input) != null

    /** Device actions are deliberately checked before routines and before any neural inference. */
    fun prepareDeviceCommand(input: String): ActionPlan? {
        val actions = DeviceCommandParser.parseSequence(input) ?: return null
        if (actions.size == 1) return planFor(actions.single())
        val labels = actions.map(::describe)
        val routine = DeviceAction.Routine("one-time command", actions)
        return ActionPlan(
            "Review multiple device actions",
            "NOVA will perform these actions in order only after you confirm the complete sequence.",
            routine,
            labels
        )
    }

    fun needsClarification(input: String): Boolean = DeviceCommandParser.needsClarification(input)

    /** Saved routines are a separate route and always require the same explicit confirmation. */
    fun prepareRoutine(input: String): ActionPlan? {
        val text = TextNormalizer.commandForm(input)
        val routineName = Regex("(?i)^(?:run|start|execute)\\s+(?:the\\s+)?routine\\s+(.+?)$")
            .matchEntire(text)?.groupValues?.get(1)?.trim() ?: return null
        val routine = store.findRoutine(routineName) ?: return null
        val steps = routine.commands.mapNotNull { DeviceCommandParser.parse(it) }
        if (steps.size != routine.commands.size || steps.isEmpty()) return null
        return ActionPlan(
            "Run routine ${routine.name}",
            "Review these ${steps.size} saved step${if (steps.size == 1) "" else "s"}. NOVA will run them in order after you confirm.",
            DeviceAction.Routine(routine.name, steps),
            routine.commands
        )
    }

    fun prepare(input: String): ActionPlan? = prepareDeviceCommand(input) ?: prepareRoutine(input)

    private fun planFor(action: DeviceAction): ActionPlan = when (action) {
        is DeviceAction.Flashlight -> ActionPlan(
            if (action.enabled) "Turn flashlight on" else "Turn flashlight off",
            "This uses Android CameraManager to control the device torch. NOVA will check the reported torch state after you confirm.",
            action
        )
        is DeviceAction.Volume -> ActionPlan("Change media volume", "Set media volume to ${action.percent}%.", action)
        is DeviceAction.VolumeDelta -> ActionPlan("Change media volume", "Turn media volume ${if (action.percent >= 0) "up" else "down"} by ${kotlin.math.abs(action.percent)} percentage points.", action)
        is DeviceAction.Brightness -> ActionPlan("Change screen brightness", "Set screen brightness to ${action.percent}%. Android may ask you to grant the special system setting permission.", action)
        DeviceAction.AutomaticBrightness -> ActionPlan("Restore automatic brightness", "Restore Android's automatic screen brightness setting.", action)
        is DeviceAction.OpenSettings -> ActionPlan("Open Android settings", "Open the ${action.section} settings page. NOVA will not change protected Wi-Fi or Bluetooth settings itself.", action)
        DeviceAction.Camera -> ActionPlan("Open camera", "Open the camera app. NOVA will not take or store a photo.", action)
        DeviceAction.Calculator -> ActionPlan("Open calculator", "Open the calculator app.", action)
        is DeviceAction.MediaPlayback -> ActionPlan("Control media playback", "Send a native Android media ${if (action.playing) "play" else "pause"} key to the active media session. Android may ignore it when no player is active.", action)
        is DeviceAction.Alarm -> ActionPlan("Review alarm", "Open the Clock app with ${formatTime(action.hour, action.minute)} filled in. Confirm the alarm in Android Clock.", action)
        is DeviceAction.Timer -> ActionPlan("Review timer", "Open the Clock app with ${formatDuration(action.seconds)} filled in. Confirm the timer in Android Clock.", action)
        is DeviceAction.DoNotDisturb -> ActionPlan(if (action.enabled) "Enable Do Not Disturb" else "Disable Do Not Disturb", "Android may require separate notification-policy access in system settings.", action)
        is DeviceAction.LaunchApp -> ActionPlan("Open an app", "NOVA will look for “${action.name}” and ask you to choose if more than one app matches.", action)
        is DeviceAction.LaunchPackage -> ActionPlan("Open selected app", "Open the app you selected.", action)
        is DeviceAction.Routine -> ActionPlan("Run device actions", "Review and confirm every listed step.", action)
    }

    private fun describe(action: DeviceAction): String = when (action) {
        is DeviceAction.Flashlight -> if (action.enabled) "Turn flashlight on" else "Turn flashlight off"
        is DeviceAction.Volume -> "Set media volume to ${action.percent}%"
        is DeviceAction.VolumeDelta -> "Change media volume by ${action.percent}%"
        is DeviceAction.Brightness -> "Set brightness to ${action.percent}%"
        DeviceAction.AutomaticBrightness -> "Restore automatic brightness"
        is DeviceAction.OpenSettings -> "Open ${action.section} settings"
        DeviceAction.Camera -> "Open camera"
        DeviceAction.Calculator -> "Open calculator"
        is DeviceAction.MediaPlayback -> if (action.playing) "Resume media" else "Pause media"
        is DeviceAction.Alarm -> "Set alarm for ${formatTime(action.hour, action.minute)}"
        is DeviceAction.Timer -> "Set timer for ${formatDuration(action.seconds)}"
        is DeviceAction.DoNotDisturb -> if (action.enabled) "Enable Do Not Disturb" else "Disable Do Not Disturb"
        is DeviceAction.LaunchApp -> "Open ${action.name}"
        is DeviceAction.LaunchPackage -> "Open selected app"
        is DeviceAction.Routine -> "Run ${action.steps.size} actions"
    }

    /** Only call after the user taps the confirmation button in the UI. */
    fun execute(plan: ActionPlan, routineStartIndex: Int = 0): ActionExecution {
        val result = when (val action = plan.action) {
            is DeviceAction.Flashlight -> device.setFlashlight(action.enabled)
            is DeviceAction.Volume -> device.setVolume(action.percent)
            is DeviceAction.VolumeDelta -> device.changeVolume(action.percent)
            is DeviceAction.Brightness -> device.setBrightness(action.percent)
            DeviceAction.AutomaticBrightness -> device.restoreAutomaticBrightness()
            is DeviceAction.OpenSettings -> device.openSettings(action.section)
            DeviceAction.Camera -> device.openCamera()
            DeviceAction.Calculator -> device.openCalculator()
            is DeviceAction.MediaPlayback -> device.setMediaPlayback(action.playing)
            is DeviceAction.Alarm -> device.openAlarm(action.hour, action.minute)
            is DeviceAction.Timer -> device.openTimer(action.seconds)
            is DeviceAction.DoNotDisturb -> device.setDoNotDisturb(action.enabled)
            is DeviceAction.LaunchApp -> device.launchApp(action.name)
            is DeviceAction.LaunchPackage -> device.launchPackage(action.packageName)
            is DeviceAction.Routine -> return executeRoutine(action, routineStartIndex)
        }
        return fromDeviceResult(result)
    }

    fun chooseApp(packageName: String, plan: ActionPlan? = null, routineNextIndex: Int? = null): ActionExecution {
        val selected = fromDeviceResult(device.launchPackage(packageName))
        if (!selected.succeeded || plan?.action !is DeviceAction.Routine || routineNextIndex == null) return selected
        val next = execute(plan, routineNextIndex + 1)
        return next.copy(message = "${selected.message} ${next.message}")
    }

    private fun executeRoutine(action: DeviceAction.Routine, startIndex: Int): ActionExecution {
        val messages = ArrayList<String>()
        for (index in startIndex.coerceIn(0, action.steps.size) until action.steps.size) {
            val result = execute(ActionPlan("Routine step", "", action.steps[index]))
            messages += "${index + 1}. ${result.message}"
            if (!result.succeeded) {
                val status = if (result.needsPermission != null || result.needsSettings != null || result.appChoices.isNotEmpty()) "needs approval" else "stopped"
                val next = if (status == "needs approval") index else null
                if (action.name != "one-time command") store.logAction("Run routine ${action.name}", "routine", messages.joinToString(" "), status)
                return result.copy(
                    message = "${if (next != null) "Routine paused" else "Action sequence stopped"} at step ${index + 1} of ${action.steps.size}. ${messages.joinToString(" ")}",
                    routineNextIndex = next
                )
            }
        }
        val summary = "${if (action.name == "one-time command") "Actions" else "Routine ${action.name}"} completed${if (messages.isEmpty()) "" else ". ${messages.joinToString(" ")}"}"
        if (action.name != "one-time command") store.logAction("Run routine ${action.name}", "routine", summary, "completed")
        return ActionExecution(summary, true)
    }

    private fun fromDeviceResult(result: DeviceResult): ActionExecution = when (result) {
        is DeviceResult.Success -> ActionExecution(result.message, true)
        is DeviceResult.Failure -> ActionExecution(result.message, false)
        is DeviceResult.NeedsPermission -> ActionExecution(result.message, false, needsPermission = result.permission)
        is DeviceResult.NeedsSettings -> ActionExecution(result.message, false, needsSettings = result.action)
        is DeviceResult.ChooseApp -> ActionExecution("More than one app matches. Choose one:", false, appChoices = result.candidates)
    }

    private fun formatTime(hour: Int, minute: Int): String {
        val display = when {
            hour == 0 -> "12"
            hour > 12 -> (hour - 12).toString()
            else -> hour.toString()
        }
        return "$display:%02d %s".format(Locale.ROOT, minute, if (hour < 12) "AM" else "PM")
    }

    private fun formatDuration(seconds: Int): String = when {
        seconds % 3600 == 0 -> "${seconds / 3600} hour${if (seconds == 3600) "" else "s"}"
        seconds % 60 == 0 -> "${seconds / 60} minute${if (seconds == 60) "" else "s"}"
        else -> "$seconds second${if (seconds == 1) "" else "s"}"
    }
}

/** Conservative, normalized intent parser. Negative and hypothetical requests never execute. */
object DeviceCommandParser {
    private const val LIGHT = "(?:flashlight|flash|torch)"
    private const val OPTIONAL_DEVICE = "(?:the|my|a)?\\s*"

    fun parse(input: String): DeviceAction? = parseSingle(input)

    fun parseSequence(input: String): List<DeviceAction>? {
        if (TextNormalizer.isHypotheticalOrNegative(input)) return null
        parseSingle(input)?.let { return listOf(it) }
        val text = TextNormalizer.normalize(input)
        val parts = text.split(Regex("\\s+(?:and then|then|and)\\s+"))
        if (parts.size !in 2..4) return null
        val actions = parts.map { parseSingle(it) ?: return null }
        return actions
    }

    fun needsClarification(input: String): Boolean {
        if (TextNormalizer.isHypotheticalOrNegative(input)) return false
        val text = TextNormalizer.commandForm(input)
        val hasTarget = Regex("\\b(?:flashlight|flash|torch)\\b").containsMatchIn(text)
        val hasIntent = Regex("\\b(?:turn|switch|enable|disable|activate|deactivate|on|off)\\b").containsMatchIn(text)
        return hasTarget && hasIntent
    }

    /** Keep the user's app-name casing for the review text while matching commands normalized. */
    private fun originalAppName(input: String): String? {
        var text = Normalizer.normalize(input, Normalizer.Form.NFKC)
            .replace(Regex("[^\\p{L}\\p{N}%:]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        val prefixes = listOf("hey nova ", "hello nova ", "nova ", "please ", "can you ", "could you ", "would you ", "will you ")
        var changed: Boolean
        do {
            changed = false
            for (prefix in prefixes) {
                if (text.startsWith(prefix, ignoreCase = true)) {
                    text = text.drop(prefix.length).trim()
                    changed = true
                    break
                }
            }
        } while (changed)
        val suffixes = listOf(" for me", " please", " thanks", " thank you")
        do {
            changed = false
            for (suffix in suffixes) {
                if (text.endsWith(suffix, ignoreCase = true)) {
                    text = text.dropLast(suffix.length).trim()
                    changed = true
                    break
                }
            }
        } while (changed)
        val match = Regex("(?i)^(?:open|launch|start)\\s+(?:the\\s+)?(?:app\\s+)?(.{1,80})$").matchEntire(text) ?: return null
        return match.groupValues[1].trim().removePrefix("app ").trim().take(80).ifBlank { null }
    }

    private fun parseSingle(input: String): DeviceAction? {
        if (TextNormalizer.isHypotheticalOrNegative(input)) return null
        val text = TextNormalizer.commandForm(input)
        if (text.isBlank()) return null

        val lightPatterns = listOf(
            Regex("(?i)^(?:turn|switch|put|power)\\s+on\\s+$OPTIONAL_DEVICE$LIGHT$"),
            Regex("(?i)^(?:turn|switch|put|power)\\s+$OPTIONAL_DEVICE$LIGHT\\s+on$"),
            Regex("(?i)^(?:turn|switch|put|power)\\s+off\\s+$OPTIONAL_DEVICE$LIGHT$"),
            Regex("(?i)^(?:turn|switch|put|power)\\s+$OPTIONAL_DEVICE$LIGHT\\s+off$"),
            Regex("(?i)^(?:enable|activate)\\s+$OPTIONAL_DEVICE$LIGHT$"),
            Regex("(?i)^(?:disable|deactivate)\\s+$OPTIONAL_DEVICE$LIGHT$"),
            Regex("(?i)^$LIGHT\\s+(on|off)$")
        )
        for (pattern in lightPatterns) {
            val match = pattern.matchEntire(text) ?: continue
            val word = match.groupValues.lastOrNull().orEmpty()
            val enabled = when {
                word.equals("off", true) || text.endsWith(" off") || text.startsWith("turn off") || text.startsWith("switch off") || text.startsWith("disable") || text.startsWith("deactivate") -> false
                else -> true
            }
            return DeviceAction.Flashlight(enabled)
        }

        var match = Regex("(?i)^(?:set|change)\\s+(?:the\\s+)?(?:media\\s+)?volume\\s+(?:to\\s+)?(\\d{1,3})\\s*%$").matchEntire(text)
        if (match != null) return match.groupValues[1].toIntOrNull()?.takeIf { it in 0..100 }?.let { DeviceAction.Volume(it) }
        match = Regex("(?i)^(?:(?:turn\\s+)?(?:the\\s+)?volume\\s+)?(up|down)(?:\\s+by\\s+(\\d{1,3})\\s*%)?$").matchEntire(text)
        if (match != null) {
            val amount = (match.groupValues[2].toIntOrNull() ?: 10).coerceIn(1, 100)
            return DeviceAction.VolumeDelta(if (match.groupValues[1].equals("up", true)) amount else -amount)
        }

        match = Regex("(?i)^(?:set|change)\\s+(?:the\\s+)?(?:screen\\s+)?brightness\\s+(?:to\\s+)?(\\d{1,3})\\s*%$").matchEntire(text)
        if (match != null) return match.groupValues[1].toIntOrNull()?.takeIf { it in 5..100 }?.let { DeviceAction.Brightness(it) }
        if (Regex("(?i)^(?:restore|enable|turn\\s+on)\\s+(?:the\\s+)?automatic\\s+brightness$").matches(text)) return DeviceAction.AutomaticBrightness

        if (Regex("(?i)^(?:open|show)\\s+(?:the\\s+)?(?:camera|camera app)$").matches(text)) return DeviceAction.Camera
        if (Regex("(?i)^(?:open|show)\\s+(?:the\\s+)?calculator$").matches(text)) return DeviceAction.Calculator
        if (Regex("(?i)^(?:open|show)\\s+(?:wi\\s*fi|wireless)\\s+settings$").matches(text)) return DeviceAction.OpenSettings("wifi")
        if (Regex("(?i)^(?:open|show)\\s+bluetooth\\s+settings$").matches(text)) return DeviceAction.OpenSettings("bluetooth")
        if (Regex("(?i)^(?:open|show)\\s+notifications?\\s+settings$").matches(text)) return DeviceAction.OpenSettings("notifications")
        if (Regex("(?i)^(?:open|show)\\s+(?:battery|power)\\s+settings$").matches(text)) return DeviceAction.OpenSettings("battery")
        if (Regex("(?i)^(?:open|show)\\s+(?:android\\s+)?settings$").matches(text)) return DeviceAction.OpenSettings("general")

        match = Regex("(?i)^(?:enable|turn\\s+on)\\s+(?:do\\s+not\\s+disturb|dnd)$").matchEntire(text)
        if (match != null) return DeviceAction.DoNotDisturb(true)
        match = Regex("(?i)^(?:disable|turn\\s+off)\\s+(?:do\\s+not\\s+disturb|dnd)$").matchEntire(text)
        if (match != null) return DeviceAction.DoNotDisturb(false)

        match = Regex("(?i)^(?:pause|stop)\\s+(?:my\\s+)?(?:music|media|playback)$").matchEntire(text)
        if (match != null) return DeviceAction.MediaPlayback(false)
        match = Regex("(?i)^(?:play|resume|continue)\\s+(?:(?:my|the)\\s+)?(?:music|media|playback)$").matchEntire(text)
        if (match != null) return DeviceAction.MediaPlayback(true)
        match = Regex("(?i)^(?:pause|stop)\\s+music$|^play\\s+pause$").matchEntire(text)
        if (match != null) return DeviceAction.MediaPlayback(false)

        match = Regex("(?i)^(?:set|create)\\s+(?:an?\\s+)?alarm\\s+(?:for|at)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").matchEntire(text)
        if (match != null) {
            var hour = match.groupValues[1].toIntOrNull() ?: return null
            val minute = match.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
            val meridiem = match.groupValues[3].uppercase(Locale.ROOT)
            if (meridiem.isNotBlank()) {
                if (hour !in 1..12) return null
                hour = (hour % 12) + if (meridiem == "PM") 12 else 0
            }
            if (hour !in 0..23 || minute !in 0..59) return null
            return DeviceAction.Alarm(hour, minute)
        }

        match = Regex("(?i)^(?:set|start)\\s+(?:a\\s+)?timer\\s+(?:for\\s+)?(\\d{1,5})\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)$").matchEntire(text)
        if (match != null) {
            val amount = match.groupValues[1].toLongOrNull() ?: return null
            val unit = match.groupValues[2].lowercase(Locale.ROOT)
            val multiplier = when {
                unit.startsWith("h") -> 3_600L
                unit.startsWith("m") -> 60L
                else -> 1L
            }
            val seconds = amount * multiplier
            if (seconds !in 1..86_400) return null
            return DeviceAction.Timer(seconds.toInt())
        }

        match = Regex("(?i)^(?:open|launch|start)\\s+(?:the\\s+)?(?:app\\s+)?(.{1,80})$").matchEntire(text)
        if (match != null) {
            val app = match.groupValues[1].trim().removePrefix("app ").trim()
            val excluded = setOf("settings", "camera", "calculator", "wi fi", "wifi", "bluetooth", "timer", "alarm", "do not disturb", "flashlight", "flash", "torch", "routine")
            val normalizedApp = app.lowercase(Locale.ROOT)
            if (app.isNotBlank() && normalizedApp !in excluded && !normalizedApp.startsWith("routine ")) {
                val displayName = originalAppName(input)?.takeIf { TextNormalizer.normalize(it) == normalizedApp } ?: app
                return DeviceAction.LaunchApp(displayName)
            }
        }
        return null
    }
}
