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
        assertEquals(DeviceAction.VolumeDelta(50), DeviceCommandParser.parse("turn volume up by 50"))
        assertEquals(DeviceAction.VolumeDelta(-50), DeviceCommandParser.parse("turn volume down by 50%"))
        assertEquals(DeviceAction.VolumeDelta(51), DeviceCommandParser.parse("turn volume up by 51"))
        assertNull(DeviceCommandParser.parse("turn volume up by 101"))
        assertNull(DeviceCommandParser.parse("turn volume down by 999999999999"))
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

    @Test
    fun browserAndFileCommandsAreStructuredLocally() {
        assertEquals(DeviceAction.OpenBrowser, DeviceCommandParser.parse("Open default browser"))
        assertEquals(DeviceAction.BrowserSearch("huawei phones"), DeviceCommandParser.parse("Search the web for Huawei phones"))
        assertEquals(DeviceAction.YouTubeSearch("android development"), DeviceCommandParser.parse("Search YouTube for Android development"))
        assertEquals(DeviceAction.OpenUrl("https://example.com/path"), DeviceCommandParser.parse("Open https://example.com/path"))
        assertEquals(DeviceAction.OpenUrl("https://not.example/path/if?value=no"), DeviceCommandParser.parse("Open https://not.example/path/if?value=no"))
        assertNull(DeviceCommandParser.parse("Open javascript:alert(1)"))
        assertEquals(DeviceAction.FileSearch("find my pdfs"), DeviceCommandParser.parse("Find my PDFs"))
        assertEquals(DeviceAction.FileSearch("find files larger than 100 mb"), DeviceCommandParser.parse("Find files larger than 100 MB"))
        assertEquals(DeviceAction.CreateFolder("school"), DeviceCommandParser.parse("Create a folder called School"))
        assertNull(DeviceCommandParser.parse("Open YouTube and search for artificial intelligence"))
        assertEquals(
            listOf(DeviceAction.LaunchApp("youtube"), DeviceAction.YouTubeSearch("artificial intelligence")),
            DeviceCommandParser.parseSequence("Open YouTube and search for artificial intelligence")
        )
    }

    @Test
    fun reviewedTaskPlansCanOpenAndReadAPageOrTapOneExactVisibleLabel() {
        assertEquals(DeviceAction.ReadVisibleScreen(), DeviceCommandParser.parse("Read current page"))
        assertEquals(DeviceAction.TapVisibleText("continue"), DeviceCommandParser.parse("Tap the button Continue"))
        assertEquals(
            listOf(DeviceAction.OpenUrl("https://example.com/path"), DeviceAction.ReadVisibleScreen()),
            DeviceCommandParser.parseSequence("Open https://example.com/path and then read current page")
        )
        assertEquals(
            listOf(DeviceAction.Flashlight(true), DeviceAction.Volume(40)),
            DeviceCommandParser.parseSequence("Plan: turn on flashlight; set media volume to 40%")
        )
        assertNull(DeviceCommandParser.parseSequence("Plan: turn on flashlight; perform an unsupported action"))
        assertNull(DeviceCommandParser.parseSequence("Plan: turn on flashlight; set volume to 40%; open calculator; open camera; open browser"))
    }

    @Test
    fun quotedOrHypotheticalCommandsNeverExecute() {
        assertNull(DeviceCommandParser.parse("\\"open camera\\""))
        assertNull(DeviceCommandParser.parse("Please say 'turn on flashlight'"))
        assertNull(DeviceCommandParser.parse("What if I open Facebook?"))
        assertNull(DeviceCommandParser.parse("Should I set volume to 50%?"))
    }
}
