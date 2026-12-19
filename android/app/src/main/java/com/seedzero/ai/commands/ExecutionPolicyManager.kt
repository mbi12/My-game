package com.seedzero.ai.commands

import android.content.Context
import java.security.MessageDigest
import java.time.LocalDate

/** User-selected, persistent policy for low-risk device requests. Manual is the migration default. */
enum class ExecutionMode(val title: String, val footer: String) {
    MANUAL("Manual mode", "Device actions ask for confirmation."),
    SMART("Smart mode", "Clear, low-risk requests run immediately; sensitive actions still need confirmation."),
    TRUSTED_ROUTINES("Trusted routines", "Only named routines you authorize can run automatically; other actions ask first.");

    companion object {
        fun fromStorage(value: String?): ExecutionMode = entries.firstOrNull { it.name == value } ?: MANUAL
    }
}

data class PolicyDecision(val automatic: Boolean, val reason: String)

/** Pure action allowlist shared by the policy manager and JVM tests. */
object ExecutionPolicyRules {
    fun isSmartSafe(action: DeviceAction): Boolean = when (action) {
        is DeviceAction.Flashlight -> true
        is DeviceAction.Volume -> action.percent in 0..100
        is DeviceAction.VolumeDelta -> action.percent in -50..50
        is DeviceAction.Brightness -> action.percent in 10..90
        DeviceAction.AutomaticBrightness -> true
        is DeviceAction.OpenSettings -> action.section in setOf("general", "wifi", "bluetooth", "battery", "notifications")
        DeviceAction.Camera, DeviceAction.Calculator -> true
        is DeviceAction.MediaPlayback -> true
        is DeviceAction.LaunchApp, is DeviceAction.LaunchPackage -> true
        is DeviceAction.BrowserSearch, is DeviceAction.YouTubeSearch, DeviceAction.OpenBrowser -> true
        is DeviceAction.OpenUrl -> BrowserAgent.isSafeHttpUrl(action.url)
        is DeviceAction.FileSearch, is DeviceAction.CreateFolder -> true
        is DeviceAction.Routine, is DeviceAction.ReadVisibleScreen, is DeviceAction.TapVisibleText -> false
        is DeviceAction.Alarm, is DeviceAction.Timer, is DeviceAction.DoNotDisturb -> false
    }

    fun smartAutomaticDecision(plan: ActionPlan): PolicyDecision {
        if (plan.requiresReview) return PolicyDecision(false, "This task plan requires explicit confirmation.")
        val action = plan.action
        if (action !is DeviceAction.Routine) {
            return if (isSmartSafe(action)) PolicyDecision(true, "Direct low-risk action in Smart mode.")
            else PolicyDecision(false, "This action requires explicit confirmation.")
        }
        if (!plan.isOneTimeSequence) return PolicyDecision(false, "Saved routines are not automatically trusted in Smart mode.")
        if (plan.routineSteps.size !in 2..MAX_ROUTINE_STEPS ||
            plan.routineSteps.size != action.steps.size || action.steps.any { !isSmartSafe(it) }) {
            return PolicyDecision(false, "The sequence is not within the low-risk action and step limits.")
        }
        return PolicyDecision(true, "Direct low-risk sequence in Smart mode.")
    }

    fun isTrustedRoutinePlanSafe(plan: ActionPlan, maxSteps: Int = MAX_ROUTINE_STEPS): Boolean {
        val action = plan.action as? DeviceAction.Routine ?: return false
        if (plan.isOneTimeSequence || plan.routineSteps.isEmpty() ||
            plan.routineSteps.size > maxSteps || plan.routineSteps.size != action.steps.size) return false
        val parsed = ArrayList<DeviceAction>(plan.routineSteps.size)
        for (command in plan.routineSteps) {
            val parsedAction = DeviceCommandParser.parse(command) ?: return false
            parsed.add(parsedAction)
        }
        return parsed == action.steps && parsed.all(::isSmartSafe)
    }

    const val MAX_ROUTINE_STEPS = 4
}

/**
 * Enforces a narrow allowlist before any action is launched without a NOVA confirmation.
 * Android permission dialogs remain mandatory; sensitive or irreversible actions are never
 * authorized by this manager. Routine trust is bound to an exact command signature.
 */
class ExecutionPolicyManager(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_execution_policy", Context.MODE_PRIVATE)

    @Synchronized
    fun mode(): ExecutionMode = ExecutionMode.fromStorage(prefs.getString(KEY_MODE, ExecutionMode.MANUAL.name))

    @Synchronized
    fun setMode(mode: ExecutionMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    fun authorizeRoutine(name: String, commands: List<String>): PolicyDecision {
        val cleanName = name.trim().take(64)
        if (cleanName.isBlank()) return PolicyDecision(false, "A named routine is required.")
        if (commands.isEmpty() || commands.size > MAX_ROUTINE_STEPS) {
            return PolicyDecision(false, "Trusted routines must contain between 1 and $MAX_ROUTINE_STEPS steps.")
        }
        val parsed = commands.map { DeviceCommandParser.parse(it) }
        if (parsed.any { it == null }) return PolicyDecision(false, "Every routine step must be a single supported action.")
        if (parsed.filterNotNull().any { !ExecutionPolicyRules.isSmartSafe(it) }) {
            return PolicyDecision(false, "This routine contains an action that always requires confirmation. No trust was saved.")
        }
        synchronized(this) {
            val signatures = trustedSignatures().toMutableSet()
            signatures += signature(cleanName, commands)
            prefs.edit().putStringSet(KEY_TRUSTED, signatures).apply()
        }
        return PolicyDecision(true, "“$cleanName” is trusted for its exact steps, up to $MAX_ROUTINE_STEPS steps and $MAX_RUNS_PER_DAY runs per day. Sensitive actions remain blocked from automatic execution.")
    }

    @Synchronized
    fun revokeRoutine(name: String, commands: List<String>) {
        val signatures = trustedSignatures().toMutableSet()
        signatures.remove(signature(name.trim().take(64), commands))
        prefs.edit().putStringSet(KEY_TRUSTED, signatures).apply()
    }

    @Synchronized
    fun isRoutineAuthorized(name: String, commands: List<String>): Boolean =
        commands.size in 1..MAX_ROUTINE_STEPS &&
            commands.all { raw -> DeviceCommandParser.parse(raw)?.let { ExecutionPolicyRules.isSmartSafe(it) } == true } &&
            signature(name.trim().take(64), commands) in trustedSignatures()

    /** Reserves a daily attempt before execution to prevent rapid duplicate submissions. */
    @Synchronized
    fun reserveTrustedRoutineRun(name: String, commands: List<String>): PolicyDecision {
        if (!isRoutineAuthorized(name, commands)) return PolicyDecision(false, "This routine is not trusted for its current exact steps.")
        val routineSignature = signature(name.trim().take(64), commands)
        val today = LocalDate.now().toString()
        val dayKey = "run_day_$routineSignature"
        val countKey = "run_count_$routineSignature"
        val count = if (prefs.getString(dayKey, null) == today) prefs.getInt(countKey, 0) else 0
        if (count >= MAX_RUNS_PER_DAY) return PolicyDecision(false, "This trusted routine reached its limit of $MAX_RUNS_PER_DAY attempts today.")
        prefs.edit().putString(dayKey, today).putInt(countKey, count + 1).apply()
        return PolicyDecision(true, "Trusted routine attempt reserved.")
    }

    fun automaticDecision(plan: ActionPlan, currentMode: ExecutionMode = mode()): PolicyDecision {
        if (currentMode == ExecutionMode.MANUAL) return PolicyDecision(false, "Manual mode is selected.")
        if (currentMode == ExecutionMode.SMART) return ExecutionPolicyRules.smartAutomaticDecision(plan)

        val routine = plan.action as? DeviceAction.Routine
            ?: return PolicyDecision(false, "Trusted-routines mode does not auto-run standalone actions.")
        if (!ExecutionPolicyRules.isTrustedRoutinePlanSafe(plan, MAX_ROUTINE_STEPS)) {
            return PolicyDecision(false, "This routine does not match an exact supported low-risk step list.")
        }
        return reserveTrustedRoutineRun(routine.name, plan.routineSteps)
    }

    fun isSmartSafe(action: DeviceAction): Boolean = ExecutionPolicyRules.isSmartSafe(action)

    private fun trustedSignatures(): Set<String> = prefs.getStringSet(KEY_TRUSTED, emptySet()).orEmpty()

    private fun signature(name: String, commands: List<String>): String {
        val canonical = buildString {
            append(name.trim().lowercase()).append('\n')
            commands.forEach { append(TextNormalizer.commandForm(it)).append('\n') }
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_ROUTINE_STEPS = ExecutionPolicyRules.MAX_ROUTINE_STEPS
        const val MAX_RUNS_PER_DAY = 10
        const val ONE_TIME_SEQUENCE = "one-time command"
        private const val KEY_MODE = "execution_mode"
        private const val KEY_TRUSTED = "trusted_routine_signatures"
    }
}
