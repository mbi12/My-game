package com.seedzero.ai.commands

import com.seedzero.ai.data.AssistantStore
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

/** Conservative deterministic parser: the model never invents, authorizes, or directly executes actions. */
class ActionRouter(private val device: DeviceController, private val store: AssistantStore) {
    fun isValidRoutineStep(input: String): Boolean = DeviceCommandParser.parse(input) != null

    fun prepare(input: String): ActionPlan? {
        val text = input.trim().take(500)
        if (text.isBlank()) return null

        val routineName = Regex("(?i)^(?:please\\s+)?(?:run|start|execute)\\s+(?:the\\s+)?routine\\s+(.+?)\\s*[.!?]?$")
            .matchEntire(text)?.groupValues?.get(1)?.trim()
        if (routineName != null) {
            val routine = store.findRoutine(routineName) ?: return null
            val steps = routine.commands.mapNotNull { DeviceCommandParser.parse(it) }
            if (steps.size != routine.commands.size || steps.isEmpty()) return null
            return ActionPlan("Run routine ${routine.name}", "Review these ${steps.size} saved step${if (steps.size == 1) "" else "s"}. NOVA will run them in order after you confirm.", DeviceAction.Routine(routine.name, steps), routine.commands)
        }

        val action = DeviceCommandParser.parse(text) ?: return null
        return when (action) {
            is DeviceAction.Flashlight -> ActionPlan(if (action.enabled) "Turn flashlight on" else "Turn flashlight off", "This controls the device flashlight.", action)
            is DeviceAction.Volume -> ActionPlan("Change media volume", "Set media volume to ${action.percent}%.", action)
            is DeviceAction.VolumeDelta -> ActionPlan("Change media volume", "Turn media volume ${if (action.percent >= 0) "up" else "down"} by ${kotlin.math.abs(action.percent)} percentage points.", action)
            is DeviceAction.Brightness -> ActionPlan("Change screen brightness", "Set screen brightness to ${action.percent}%. Android may ask you to grant the special system setting permission.", action)
            DeviceAction.AutomaticBrightness -> ActionPlan("Restore automatic brightness", "Restore Android's automatic screen brightness setting.", action)
            is DeviceAction.OpenSettings -> ActionPlan("Open Android settings", "Open the ${action.section} settings page. NOVA will not change protected Wi-Fi or Bluetooth settings itself.", action)
            DeviceAction.Camera -> ActionPlan("Open camera", "Open the camera app. NOVA will not take or store a photo.", action)
            DeviceAction.Calculator -> ActionPlan("Open calculator", "Open the calculator app.", action)
            is DeviceAction.Alarm -> ActionPlan("Review alarm", "Open the Clock app with ${formatTime(action.hour, action.minute)} filled in. Confirm the alarm in Android Clock.", action)
            is DeviceAction.Timer -> ActionPlan("Review timer", "Open the Clock app with ${formatDuration(action.seconds)} filled in. Confirm the timer in Android Clock.", action)
            is DeviceAction.DoNotDisturb -> ActionPlan(if (action.enabled) "Enable Do Not Disturb" else "Disable Do Not Disturb", "Android may require separate notification-policy access in system settings.", action)
            is DeviceAction.LaunchApp -> ActionPlan("Open an app", "NOVA will look for “${action.name}” and ask you to choose if more than one app matches.", action)
            is DeviceAction.LaunchPackage -> ActionPlan("Open selected app", "Open the app you selected.", action)
            is DeviceAction.Routine -> error("Routine plans are created above.")
        }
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
                store.logAction("Run routine ${action.name}", "routine", messages.joinToString(" "), status)
                return result.copy(
                    message = "Routine ${if (next != null) "paused" else "stopped"} at step ${index + 1} of ${action.steps.size}. ${messages.joinToString(" ")}",
                    routineNextIndex = next
                )
            }
        }
        val summary = "Routine ${action.name} completed${if (messages.isEmpty()) "" else ". ${messages.joinToString(" ")}"}"
        store.logAction("Run routine ${action.name}", "routine", summary, "completed")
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

/** Strict, pure command parser; unknown or explanatory requests are never treated as actions. */
object DeviceCommandParser {
    fun parse(input: String): DeviceAction? {
        val text = input.trim().removeSuffix(".").removeSuffix("!").removeSuffix("?").trim()
        var match = Regex("(?i)^(?:please\\s+)?(?:turn|switch)\\s+(on|off)\\s+(?:the\\s+)?(?:flashlight|torch)$").matchEntire(text)
        if (match != null) return DeviceAction.Flashlight(match.groupValues[1].equals("on", true))

        match = Regex("(?i)^(?:please\\s+)?(?:set|change)\\s+(?:the\\s+)?(?:media\\s+)?volume\\s+(?:to\\s+)?(\\d{1,3})\\s*%$").matchEntire(text)
        if (match != null) return match.groupValues[1].toIntOrNull()?.takeIf { it in 0..100 }?.let { DeviceAction.Volume(it) }
        match = Regex("(?i)^(?:please\\s+)?(?:turn\\s+(?:the\\s+)?volume\\s+)?(up|down)(?:\\s+by\\s+(\\d{1,3})\\s*%)?$").matchEntire(text)
        if (match != null) {
            val amount = (match.groupValues[2].toIntOrNull() ?: 10).coerceIn(1, 100)
            return DeviceAction.VolumeDelta(if (match.groupValues[1].equals("up", true)) amount else -amount)
        }

        match = Regex("(?i)^(?:please\\s+)?(?:set|change)\\s+(?:the\\s+)?(?:screen\\s+)?brightness\\s+(?:to\\s+)?(\\d{1,3})\\s*%$").matchEntire(text)
        if (match != null) return match.groupValues[1].toIntOrNull()?.takeIf { it in 5..100 }?.let { DeviceAction.Brightness(it) }
        if (Regex("(?i)^(?:please\\s+)?(?:restore|enable|turn\\s+on)\\s+(?:the\\s+)?automatic\\s+brightness$").matches(text)) return DeviceAction.AutomaticBrightness

        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+(?:the\\s+)?(?:camera|camera app)$").matches(text)) return DeviceAction.Camera
        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+(?:the\\s+)?calculator$").matches(text)) return DeviceAction.Calculator
        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+(?:wi-?fi|wireless)\\s+settings$").matches(text)) return DeviceAction.OpenSettings("wifi")
        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+bluetooth\\s+settings$").matches(text)) return DeviceAction.OpenSettings("bluetooth")
        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+notifications?\\s+settings$").matches(text)) return DeviceAction.OpenSettings("notifications")
        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+(?:battery|power)\\s+settings$").matches(text)) return DeviceAction.OpenSettings("battery")
        if (Regex("(?i)^(?:please\\s+)?(?:open|show)\\s+(?:android\\s+)?settings$").matches(text)) return DeviceAction.OpenSettings("general")

        match = Regex("(?i)^(?:please\\s+)?(?:enable|turn\\s+on)\\s+(?:do\\s+not\\s+disturb|dnd)$").matchEntire(text)
        if (match != null) return DeviceAction.DoNotDisturb(true)
        match = Regex("(?i)^(?:please\\s+)?(?:disable|turn\\s+off)\\s+(?:do\\s+not\\s+disturb|dnd)$").matchEntire(text)
        if (match != null) return DeviceAction.DoNotDisturb(false)

        match = Regex("(?i)^(?:please\\s+)?(?:set|create)\\s+(?:an?\\s+)?alarm\\s+(?:for|at)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").matchEntire(text)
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

        match = Regex("(?i)^(?:please\\s+)?(?:set|start)\\s+(?:a\\s+)?timer\\s+(?:for\\s+)?(\\d{1,5})\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)$").matchEntire(text)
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

        match = Regex("(?i)^(?:please\\s+)?(?:open|launch|start)\\s+(?:the\\s+)?(?:app\\s+)?(.{1,80})$").matchEntire(text)
        if (match != null) {
            val app = match.groupValues[1].trim().removePrefix("app ").trim()
            val excluded = setOf("settings", "camera", "calculator", "wi-fi", "wifi", "bluetooth", "timer", "alarm", "do not disturb")
            if (app.isNotBlank() && app.lowercase(Locale.ROOT) !in excluded) return DeviceAction.LaunchApp(app)
        }
        return null
    }

}
