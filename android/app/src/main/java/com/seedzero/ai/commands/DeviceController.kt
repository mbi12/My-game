package com.seedzero.ai.commands

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.seedzero.ai.accessibility.NovaAccessibilityBridge
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

 data class DeviceSnapshot(
    val batteryPercent: Int?,
    val charging: Boolean?,
    val batteryTemperatureC: Double?,
    val availableRamBytes: Long,
    val totalRamBytes: Long,
    val appPssBytes: Long,
    val availableStorageBytes: Long,
    val totalStorageBytes: Long,
    val androidVersion: String,
    val deviceModel: String,
    val network: String,
    val thermalStatus: String,
    val currentTime: String
)

sealed class DeviceResult {
    abstract val message: String

    data class Success(override val message: String, val bytesTransferred: Long? = null) : DeviceResult()
    data class NeedsPermission(val permission: String, override val message: String) : DeviceResult()
    data class NeedsSettings(val action: String, override val message: String) : DeviceResult()
    data class ChooseApp(val candidates: List<LaunchCandidate>) : DeviceResult() {
        override val message: String = "Choose an installed app to continue."
    }
    data class Files(val result: FileSearchResult) : DeviceResult() {
        override val message: String = "Found ${result.files.size} file(s) across ${result.foldersScanned} authorized folder(s)."
    }
    data class AccessibilityScreen(val packageName: String, val text: String) : DeviceResult() {
        override val message: String = "Read visible page text from $packageName."
    }
    data class Failure(override val message: String, val bytesAttempted: Long = 0L) : DeviceResult()
}

/** Android framework integration. No shell commands, root, server, Play Services or Internet. */
class DeviceController(private val context: Context) {
    private val audio by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val camera by lazy { context.getSystemService(Context.CAMERA_SERVICE) as CameraManager }
    private val appRegistry by lazy { AppRegistry(context) }
    private val browserAgent by lazy { BrowserAgent(context, appRegistry) }
    private val fileAgent by lazy { FileAgent(context) }

    fun searchAuthorizedFiles(query: String): DeviceResult = fileAgent.searchAsDeviceResult(query)
    fun createAuthorizedFolder(name: String): DeviceResult = fileAgent.createFolder(name)
    fun openBrowser(): DeviceResult = browserAgent.openBrowser()
    fun openUrl(url: String): DeviceResult = browserAgent.openUrl(url)
    fun searchWeb(query: String): DeviceResult = browserAgent.searchWeb(query)
    fun searchYouTube(query: String): DeviceResult = browserAgent.searchYouTube(query)

    fun accessibilityForegroundPackage(): String? = NovaAccessibilityBridge.activePackage(context)

    fun readVisibleScreen(expectedPackage: String?, waitForExternalWindow: Boolean): DeviceResult {
        val response = NovaAccessibilityBridge.readVisibleScreen(context, expectedPackage, waitForExternalWindow)
        val error = response.error
        if (error != null) return DeviceResult.Failure(error)
        val packageName = response.packageName ?: return DeviceResult.Failure("Android did not return the active app identity.")
        val text = response.text ?: return DeviceResult.Failure("Android did not return readable page text.")
        return DeviceResult.AccessibilityScreen(packageName, text)
    }

    fun tapVisibleText(expectedPackage: String?, waitForExternalWindow: Boolean, exactLabel: String): DeviceResult {
        val response = NovaAccessibilityBridge.clickVisibleText(context, expectedPackage, waitForExternalWindow, exactLabel)
        response.error?.let { return DeviceResult.Failure(it) }
        return if (response.clickedLabel != null && response.packageName != null) {
            DeviceResult.Success("Clicked the exact visible label “${response.clickedLabel}” in ${response.packageName}.")
        } else DeviceResult.Failure("Android did not confirm the requested exact-label click.")
    }

    fun installedApps(): List<LaunchCandidate> = appRegistry.refresh()

    fun setAppAliases(packageName: String, aliases: String): List<LaunchCandidate> = appRegistry.setAliases(packageName, aliases)

    fun rememberAppChoice(query: String, packageName: String) = appRegistry.rememberChoice(query, packageName)

    fun snapshot(): DeviceSnapshot {
        val battery = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else null
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val charging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }
        val temperature = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.div(10.0)

        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val debug = Debug.MemoryInfo()
        Debug.getMemoryInfo(debug)
        val stat = StatFs(Environment.getDataDirectory().path)
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val network = readNetwork()
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermalName(power.currentThermalStatus)
        } else "Not reported"

        return DeviceSnapshot(
            batteryPercent = percent,
            charging = charging,
            batteryTemperatureC = temperature,
            availableRamBytes = memory.availMem,
            totalRamBytes = memory.totalMem,
            appPssBytes = debug.totalPss.toLong() * 1024L,
            availableStorageBytes = stat.availableBytes,
            totalStorageBytes = stat.totalBytes,
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            deviceModel = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim().ifBlank { "Android device" },
            network = network,
            thermalStatus = thermal,
            currentTime = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())
        )
    }

    fun setFlashlight(enabled: Boolean): DeviceResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return DeviceResult.NeedsPermission(Manifest.permission.CAMERA, "Camera permission is used only to operate the torch.")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return DeviceResult.Failure("Flashlight control requires Android 6 or newer.")

        val cameraId = try {
            camera.cameraIdList.firstOrNull { id ->
                val characteristics = camera.getCameraCharacteristics(id)
                characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: camera.cameraIdList.firstOrNull { id ->
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return DeviceResult.Failure("The flashlight is currently unavailable: no camera with an available flash was found.")
        } catch (_: CameraAccessException) {
            return DeviceResult.Failure("Android could not inspect the camera flash. Close any app using the camera and try again.")
        } catch (_: SecurityException) {
            return DeviceResult.Failure("Android did not grant camera access for the flashlight.")
        }

        val changed = CountDownLatch(1)
        val reportedState = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        val unavailable = java.util.concurrent.atomic.AtomicBoolean(false)
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(id: String, torchEnabled: Boolean) {
                if (id == cameraId && torchEnabled == enabled) {
                    reportedState.set(torchEnabled)
                    changed.countDown()
                }
            }

            override fun onTorchModeUnavailable(id: String) {
                if (id == cameraId) {
                    unavailable.set(true)
                    changed.countDown()
                }
            }
        }

        return try {
            camera.registerTorchCallback(ContextCompat.getMainExecutor(context), callback)
            camera.setTorchMode(cameraId, enabled)
            val confirmed = changed.await(1_200, TimeUnit.MILLISECONDS)
            when {
                unavailable.get() -> DeviceResult.Failure("The flashlight is currently unavailable because Android or another camera client is using it.")
                confirmed && reportedState.get() == enabled -> DeviceResult.Success(if (enabled) "Flashlight turned on." else "Flashlight turned off.")
                else -> DeviceResult.Failure("Android accepted the flashlight request, but did not confirm its state. Check the torch before relying on it.")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            DeviceResult.Failure("Flashlight control was interrupted before Android confirmed the torch state.")
        } catch (error: CameraAccessException) {
            val detail = when (error.reason) {
                CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> "Another app is using the camera. Close it and try again."
                CameraAccessException.CAMERA_DISCONNECTED -> "The camera was disconnected before the flashlight could be changed."
                else -> "Android could not access the flashlight."
            }
            DeviceResult.Failure(detail)
        } catch (_: SecurityException) {
            DeviceResult.Failure("Android did not grant camera access for the flashlight.")
        } catch (error: Exception) {
            DeviceResult.Failure(error.message ?: "Flashlight control failed.")
        } finally {
            try { camera.unregisterTorchCallback(callback) } catch (_: Exception) { }
        }
    }

    fun setMediaPlayback(playing: Boolean): DeviceResult = try {
        val code = if (playing) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        DeviceResult.Success("Android media ${if (playing) "play" else "pause"} command sent. An active player may ignore it.")
    } catch (_: SecurityException) {
        DeviceResult.Failure("Android denied the media playback command.")
    } catch (error: Exception) {
        DeviceResult.Failure(error.message ?: "Android could not send a media playback command.")
    }

    fun setVolume(percent: Int): DeviceResult {
        if (percent !in 0..100) return DeviceResult.Failure("Volume must be between 0 and 100 percent.")
        return try {
            val minimum = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
            val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val value = minimum + ((maximum - minimum) * percent / 100f).toInt()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
            DeviceResult.Success("Media volume set to $percent%.")
        } catch (_: SecurityException) {
            DeviceResult.Failure("Android did not allow the media volume change.")
        } catch (error: Exception) {
            DeviceResult.Failure(error.message ?: "Could not change media volume.")
        }
    }

    fun changeVolume(deltaPercent: Int): DeviceResult {
        val minimum = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maximum <= minimum) return DeviceResult.Failure("Media volume is fixed on this device.")
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val currentPercent = ((current - minimum) * 100f / (maximum - minimum)).toInt()
        return setVolume((currentPercent + deltaPercent).coerceIn(0, 100))
    }

    fun currentVolumePercent(): Int {
        val minimum = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return if (maximum <= minimum) 0 else ((current - minimum) * 100f / (maximum - minimum)).toInt().coerceIn(0, 100)
    }

    fun setBrightness(percent: Int): DeviceResult {
        if (percent !in 5..100) return DeviceResult.Failure("Brightness must be between 5 and 100 percent.")
        if (!Settings.System.canWrite(context)) {
            return DeviceResult.NeedsSettings(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                "Allow NOVA to modify system brightness, then return. Review and confirm again before the requested brightness is applied."
            )
        }
        val resolver = context.contentResolver
        var previousMode: Int? = null
        var previousBrightness: Int? = null
        var modeMayHaveChanged = false
        fun restorePreviousSettings(): Boolean {
            return try {
                var restored = true
                previousBrightness?.let { value ->
                    restored = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value) && restored
                }
                previousMode?.let { mode ->
                    restored = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode) && restored
                }
                restored
            } catch (_: Exception) { false }
        }
        return try {
            previousMode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            previousBrightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1).takeIf { it in 0..255 }
            val value = (percent * 255f / 100f).toInt().coerceIn(1, 255)
            modeMayHaveChanged = true
            val manual = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val updated = manual && Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value)
            if (updated) DeviceResult.Success("Screen brightness set to $percent%.")
            else {
                val restored = restorePreviousSettings()
                DeviceResult.Failure(if (restored) "Android rejected the brightness change; previous system values were restored where available." else "Android rejected the brightness change and a full rollback was not confirmed. Check Android display settings.")
            }
        } catch (_: SecurityException) {
            val restored = !modeMayHaveChanged || restorePreviousSettings()
            DeviceResult.Failure(if (restored) "Android denied the brightness change; previous system values were restored where available." else "Android denied the brightness change and a full rollback was not confirmed. Check Android display settings.")
        } catch (error: Exception) {
            val restored = !modeMayHaveChanged || restorePreviousSettings()
            DeviceResult.Failure(if (restored) error.message ?: "Could not change screen brightness; previous system values were restored where available." else "The brightness change failed and a full rollback was not confirmed. Check Android display settings.")
        }
    }

    fun restoreAutomaticBrightness(): DeviceResult {
        if (!Settings.System.canWrite(context)) {
            return DeviceResult.NeedsSettings(Settings.ACTION_MANAGE_WRITE_SETTINGS, "Allow NOVA to modify system brightness, then return to restore automatic brightness.")
        }
        return try {
            val updated = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            if (updated) DeviceResult.Success("Automatic screen brightness restored.") else DeviceResult.Failure("Android did not accept the brightness setting.")
        } catch (_: SecurityException) {
            DeviceResult.Failure("Android denied the brightness change.")
        }
    }

    fun openSettings(action: String): DeviceResult {
        val intent = when (action.lowercase(Locale.ROOT)) {
            "wifi", "wi-fi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "notifications", "do not disturb", "dnd" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        return start(intent, "Android ${action.replaceFirstChar { it.uppercase() }} settings opened.")
    }

    fun openCamera(): DeviceResult = start(
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        "Android accepted a request to open the camera. NOVA does not capture or store a photo, and Android does not expose foreground verification to this request."
    )

    fun openCalculator(): DeviceResult {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
        return start(intent, "Calculator opened.")
    }

    fun openAlarm(hour: Int, minute: Int): DeviceResult {
        if (hour !in 0..23 || minute !in 0..59) return DeviceResult.Failure("Choose a valid alarm time.")
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "NOVA")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        return start(intent, "Clock opened to review and save your alarm.")
    }

    fun openTimer(seconds: Int): DeviceResult {
        if (seconds !in 1..86_400) return DeviceResult.Failure("Timer duration must be between 1 second and 24 hours.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "NOVA")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        return start(intent, "Clock opened to review and start your timer.")
    }

    fun setDoNotDisturb(enabled: Boolean): DeviceResult {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return DeviceResult.Failure("Do Not Disturb access requires Android 6 or newer.")
        if (!manager.isNotificationPolicyAccessGranted) {
            return DeviceResult.NeedsSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, "Android requires you to grant Do Not Disturb access in system settings.")
        }
        return try {
            manager.setInterruptionFilter(if (enabled) NotificationManager.INTERRUPTION_FILTER_NONE else NotificationManager.INTERRUPTION_FILTER_ALL)
            DeviceResult.Success(if (enabled) "Do Not Disturb enabled." else "Do Not Disturb disabled.")
        } catch (error: Exception) {
            DeviceResult.Failure(error.message ?: "Could not change Do Not Disturb.")
        }
    }

    fun launchableApps(): List<LaunchCandidate> = appRegistry.refresh()

    fun launchApp(query: String): DeviceResult {
        val clean = query.trim().take(80)
        if (clean.isBlank()) return DeviceResult.Failure("Tell me which app to open.")
        val apps = appRegistry.refresh()
        return when (val resolution = appRegistry.resolve(clean, apps)) {
            AppResolution.Missing -> DeviceResult.Failure("I could not find an accessible launchable app named “$clean”. Apps inside GBox or other containers may not be directly visible to Android.")
            is AppResolution.Choose -> DeviceResult.ChooseApp(resolution.apps.take(8))
            is AppResolution.Found -> launchCandidate(resolution.app)
        }
    }

    fun launchPackage(packageName: String, requestedName: String? = null, rememberChoice: Boolean = false): DeviceResult {
        val candidate = appRegistry.refresh().firstOrNull { it.packageName == packageName }
            ?: return DeviceResult.Failure("That application is no longer visible or launchable.")
        if (rememberChoice && !requestedName.isNullOrBlank()) appRegistry.rememberChoice(requestedName, packageName)
        return launchCandidate(candidate)
    }

    private fun launchCandidate(candidate: LaunchCandidate): DeviceResult {
        val intent = if (candidate.activityName.isNotBlank()) {
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(candidate.packageName, candidate.activityName)
        } else context.packageManager.getLaunchIntentForPackage(candidate.packageName)
            ?: return DeviceResult.Failure("Android has no launch intent for ${candidate.label}.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val result = start(intent, "Android accepted a launch request for ${candidate.label}. NOVA cannot verify that it stayed in the foreground.")
        if (result is DeviceResult.Success) appRegistry.markLaunchRequested(candidate.packageName)
        return result
    }

    private fun start(intent: Intent, success: String): DeviceResult = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) DeviceResult.Failure("No compatible Android app is available for that action.")
        else {
            context.startActivity(intent)
            DeviceResult.Success(success)
        }
    } catch (_: ActivityNotFoundException) {
        DeviceResult.Failure("No compatible Android app is available for that action.")
    } catch (error: Exception) {
        DeviceResult.Failure(error.message ?: "Android could not complete that action.")
    }

    private fun readNetwork(): String {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return "Offline"
        val capabilities = manager.getNetworkCapabilities(network) ?: return "Unknown"
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }
    }

    private fun thermalName(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "Normal"
        PowerManager.THERMAL_STATUS_LIGHT -> "Light"
        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown imminent"
        else -> "Unknown"
    }
}
