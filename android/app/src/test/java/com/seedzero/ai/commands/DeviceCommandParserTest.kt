package com.seedzero.ai.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceCommandParserTest {
    @Test
    fun flashlightAndVolumeCommandsAreExplicit() {
        assertEquals(DeviceAction.Flashlight(true), DeviceCommandParser.parse("Turn on flashlight"))
        assertEquals(DeviceAction.Flashlight(false), DeviceCommandParser.parse("Please turn off the torch."))
        assertEquals(DeviceAction.Volume(80), DeviceCommandParser.parse("Set media volume to 80%"))
        assertEquals(DeviceAction.VolumeDelta(-10), DeviceCommandParser.parse("turn volume down"))
        assertNull(DeviceCommandParser.parse("Set media volume to 101%"))
    }

    @Test
    fun brightnessHasSafeBoundsAndSettingsAreOnlyOpened() {
        assertEquals(DeviceAction.Brightness(35), DeviceCommandParser.parse("Set brightness to 35%"))
        assertNull(DeviceCommandParser.parse("Set brightness to 2%"))
        assertEquals(DeviceAction.OpenSettings("wifi"), DeviceCommandParser.parse("Open Wi-Fi settings"))
        assertNull(DeviceCommandParser.parse("Turn on Wi-Fi"))
    }

    @Test
    fun alarmsAndTimersAreRangeChecked() {
        assertEquals(DeviceAction.Alarm(7, 30), DeviceCommandParser.parse("Set an alarm for 7:30 AM"))
        assertEquals(DeviceAction.Alarm(19, 5), DeviceCommandParser.parse("Create an alarm at 7:05 PM"))
        assertNull(DeviceCommandParser.parse("Set an alarm at 25:00"))
        assertEquals(DeviceAction.Timer(300), DeviceCommandParser.parse("Set a timer for 5 minutes"))
        assertNull(DeviceCommandParser.parse("Set a timer for 30 hours"))
    }

    @Test
    fun appCommandsAreNarrowAndUnsupportedQuestionsDoNotRun() {
        assertEquals(DeviceAction.Camera, DeviceCommandParser.parse("Open camera"))
        assertEquals(DeviceAction.Calculator, DeviceCommandParser.parse("Open calculator"))
        assertEquals(DeviceAction.LaunchApp("Calendar"), DeviceCommandParser.parse("Open Calendar"))
        assertEquals(DeviceAction.LaunchApp("YouTube"), DeviceCommandParser.parse("Hey Nova, please open YouTube for me"))
        assertNull(DeviceCommandParser.parse("How do I open the camera?"))
        assertNull(DeviceCommandParser.parse("Turn on Bluetooth"))
        assertNull(DeviceCommandParser.parse("Could you maybe launch something?"))
    }

    @Test
    fun flashlightAliasesAndNaturalPhrasingRouteToNativeAction() {
        val on = listOf(
            "Turn on flash", "Flash on", "Turn on flashlight", "Turn on the flashlight",
            "Turn on torch", "Torch on", "Enable flashlight", "Switch on flashlight",
            "Can you turn on my flashlight", "Nova turn on flash", "Please turn the flashlight on",
            "Hey Nova, could you turn on the torch for me? Thanks"
        )
        on.forEach { assertEquals(it, DeviceAction.Flashlight(true), DeviceCommandParser.parse(it)) }

        val off = listOf(
            "Turn off flash", "Flash off", "Turn off flashlight", "Turn off the flashlight",
            "Turn off torch", "Torch off", "Disable flashlight", "Switch off flashlight",
            "Please turn the flashlight off"
        )
        off.forEach { assertEquals(it, DeviceAction.Flashlight(false), DeviceCommandParser.parse(it)) }
    }

    @Test
    fun negativeAndHypotheticalLightRequestsNeverExecute() {
        assertNull(DeviceCommandParser.parse("Don't turn on the flashlight"))
        assertNull(DeviceCommandParser.parse("Do not turn on flash"))
        assertNull(DeviceCommandParser.parse("What happens if I turn on the flashlight?"))
        assertNull(DeviceCommandParser.parse("What if I switch off the torch?"))
        assertNull(DeviceCommandParser.parse("Should I turn on flash?"))
        assertNull(DeviceCommandParser.parse("Can I turn on the flashlight?"))
        assertNull(DeviceCommandParser.parse("Maybe turn on the flashlight"))
        assertEquals(false, DeviceCommandParser.needsClarification("Can I turn on the flashlight?"))
        assertEquals(false, DeviceCommandParser.needsClarification("Maybe turn on the flashlight"))
        assertEquals(true, DeviceCommandParser.needsClarification("Turn flashlight"))
        assertEquals(false, DeviceCommandParser.needsClarification("What happens if I turn on flash?"))
    }

    @Test
    fun multiActionAndMediaCommandsAreParsedDeterministically() {
        assertEquals(
            listOf(DeviceAction.Flashlight(true), DeviceAction.Volume(40)),
            DeviceCommandParser.parseSequence("Turn on flash and set media volume to 40%")
        )
        assertEquals(DeviceAction.MediaPlayback(false), DeviceCommandParser.parse("Pause music"))
        assertEquals(DeviceAction.MediaPlayback(true), DeviceCommandParser.parse("Resume playback"))
    }
}
