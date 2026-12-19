package com.seedzero.ai.commands

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionPolicyRulesTest {
    @Test
    fun savedRoutineNameCannotCollideWithTheOneTimeSequenceMarker() {
        val steps = listOf(DeviceAction.Flashlight(true), DeviceAction.Volume(40))
        val plan = ActionPlan(
            "Review actions",
            "",
            DeviceAction.Routine(ExecutionPolicyManager.ONE_TIME_SEQUENCE, steps),
            listOf("Turn flashlight on", "Set media volume to 40%"),
            isOneTimeSequence = true
        )

        assertTrue(ExecutionPolicyRules.smartAutomaticDecision(plan).automatic)
        assertFalse(ExecutionPolicyRules.smartAutomaticDecision(plan.copy(requiresReview = true)).automatic)
        assertFalse(ExecutionPolicyRules.smartAutomaticDecision(plan.copy(isOneTimeSequence = false)).automatic)
        assertTrue(ExecutionPolicyRules.isTrustedRoutinePlanSafe(plan.copy(isOneTimeSequence = false)))
        assertFalse(ExecutionPolicyRules.isTrustedRoutinePlanSafe(plan))
        assertFalse(ExecutionPolicyRules.isTrustedRoutinePlanSafe(
            plan.copy(isOneTimeSequence = false, routineSteps = listOf("Turn flashlight off", "Set media volume to 40%"))
        ))
    }

    @Test
    fun smartModeAcceptsOnlyTheDeclaredLowRiskActionAllowlist() {
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.Flashlight(true)))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.Volume(40)))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.VolumeDelta(50)))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.VolumeDelta(-50)))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.OpenSettings("wifi")))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.CreateFolder("safe folder")))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.Brightness(50)))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.BrowserSearch("weather")))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.OpenUrl("https://example.com/help")))
        assertTrue(ExecutionPolicyRules.isSmartSafe(DeviceAction.FileSearch("find pdfs")))

        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.ReadVisibleScreen()))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.TapVisibleText("continue")))
        val pagePlan = ActionPlan(
            "Read a page",
            "",
            DeviceAction.Routine("one-time command", listOf(DeviceAction.OpenUrl("https://example.com"), DeviceAction.ReadVisibleScreen())),
            listOf("Open website", "Read visible page"),
            isOneTimeSequence = true
        )
        assertFalse(ExecutionPolicyRules.smartAutomaticDecision(pagePlan).automatic)

        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.Volume(101)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.VolumeDelta(51)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.VolumeDelta(Int.MIN_VALUE)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.OpenSettings("security")))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.Brightness(5)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.Alarm(7, 30)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.Timer(60)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.DoNotDisturb(true)))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.OpenUrl("javascript:alert(1)")))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.OpenUrl("https://user@example.com/")))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.OpenUrl("https://example.com:65536/")))
        assertFalse(ExecutionPolicyRules.isSmartSafe(DeviceAction.Routine("nested", listOf(DeviceAction.Flashlight(true)))))
    }
}
