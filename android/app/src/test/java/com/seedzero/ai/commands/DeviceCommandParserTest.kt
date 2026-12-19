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
        assertNull(DeviceCommandParser.parse("How do I open the camera?"))
        assertNull(DeviceCommandParser.parse("Turn on Bluetooth"))
        assertNull(DeviceCommandParser.parse("Could you maybe launch something?"))
    }
}
