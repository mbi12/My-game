package com.seedzero.app;

import android.Manifest;
import android.provider.AlarmClock;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;
import android.provider.Settings;

import androidx.activity.result.ActivityResult;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

@CapacitorPlugin(
    name = "DeviceControl",
    permissions = {
        @Permission(alias = "camera", strings = { Manifest.permission.CAMERA })
    }
)
public class DeviceControlPlugin extends Plugin {
    private volatile boolean flashlightEnabled = false;

    @PluginMethod
    public void getStatus(PluginCall call) {
        call.resolve(statusObject());
    }

    @PluginMethod
    public void setFlashlight(PluginCall call) {
        final boolean enabled = Boolean.TRUE.equals(call.getBoolean("enabled", false));
        if (enabled && getPermissionState("camera") != PermissionState.GRANTED) {
            getBridge().executeOnMainThread(() -> {
                try {
                    requestPermissionForAlias("camera", call, "flashlightPermissionResult");
                } catch (Exception error) {
                    call.reject("Android could not request camera permission for the flashlight.", "FLASHLIGHT_PERMISSION_FAILED", error);
                }
            });
            return;
        }
        applyFlashlight(call, enabled);
    }

    @PermissionCallback
    private void flashlightPermissionResult(PluginCall call) {
        if (call == null) return;
        if (getPermissionState("camera") != PermissionState.GRANTED) {
            call.reject("Camera permission is needed only to control the flashlight.", "FLASHLIGHT_PERMISSION_DENIED");
            return;
        }
        applyFlashlight(call, Boolean.TRUE.equals(call.getBoolean("enabled", false)));
    }

    private void applyFlashlight(PluginCall call, boolean enabled) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                call.reject("Flashlight control needs Android 6.0 or newer.", "FLASHLIGHT_UNAVAILABLE");
                return;
            }
            CameraManager cameraManager = (CameraManager) getContext().getSystemService(Context.CAMERA_SERVICE);
            if (cameraManager == null) {
                call.reject("This device does not expose a camera flashlight.", "FLASHLIGHT_UNAVAILABLE");
                return;
            }

            String selectedCamera = null;
            String fallbackCamera = null;
            for (String cameraId : cameraManager.getCameraIdList()) {
                CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(cameraId);
                Boolean hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (!Boolean.TRUE.equals(hasFlash)) continue;
                if (fallbackCamera == null) fallbackCamera = cameraId;
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    selectedCamera = cameraId;
                    break;
                }
            }
            if (selectedCamera == null) selectedCamera = fallbackCamera;
            if (selectedCamera == null) {
                call.reject("No flashlight is available on this device.", "FLASHLIGHT_UNAVAILABLE");
                return;
            }

            cameraManager.setTorchMode(selectedCamera, enabled);
            flashlightEnabled = enabled;
            call.resolve(new JSObject().put("enabled", enabled));
        } catch (CameraAccessException | SecurityException error) {
            call.reject("Android could not change the flashlight. Close any app currently using the camera and try again.", "FLASHLIGHT_FAILED", error);
        } catch (Exception error) {
            call.reject("The flashlight could not be controlled on this device.", "FLASHLIGHT_FAILED", error);
        }
    }

    @PluginMethod
    public void setVolume(PluginCall call) {
        int percent = call.getInt("percent", 35);
        if (percent < 0 || percent > 100) {
            call.reject("Volume must be between 0 and 100 percent.", "INVALID_VOLUME");
            return;
        }
        try {
            AudioManager audio = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) {
                call.reject("Media volume control is unavailable on this device.", "VOLUME_UNAVAILABLE");
                return;
            }
            int minimum = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
                : 0;
            int maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int target = minimum + Math.round((maximum - minimum) * percent / 100f);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            call.resolve(new JSObject().put("percent", percent));
        } catch (SecurityException error) {
            call.reject("Android did not allow the media volume change.", "VOLUME_FAILED", error);
        } catch (Exception error) {
            call.reject("Media volume could not be changed.", "VOLUME_FAILED", error);
        }
    }

    @PluginMethod
    public void setBrightness(PluginCall call) {
        int percent = call.getInt("percent", 50);
        if (percent < 5 || percent > 100) {
            call.reject("Brightness must be between 5 and 100 percent.", "INVALID_BRIGHTNESS");
            return;
        }
        if (!Settings.System.canWrite(getContext())) {
            Intent settingsIntent = new Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:" + getContext().getPackageName())
            );
            getBridge().executeOnMainThread(() -> {
                try {
                    startActivityForResult(call, settingsIntent, "brightnessAccessResult");
                } catch (Exception error) {
                    call.reject("Android could not open the brightness access screen.", "BRIGHTNESS_PERMISSION_FAILED", error);
                }
            });
            return;
        }
        applyBrightness(call, percent);
    }

    @ActivityCallback
    private void brightnessAccessResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (!Settings.System.canWrite(getContext())) {
            call.reject("System brightness access was not enabled. No setting was changed.", "BRIGHTNESS_PERMISSION_DENIED");
            return;
        }
        applyBrightness(call, call.getInt("percent", 50));
    }

    private void applyBrightness(PluginCall call, int percent) {
        try {
            int brightness = Math.max(1, Math.min(255, Math.round(percent * 255f / 100f)));
            boolean manual = Settings.System.putInt(
                getContext().getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            );
            boolean updated = Settings.System.putInt(
                getContext().getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS,
                brightness
            );
            if (!manual || !updated) {
                call.reject("Android did not accept the brightness setting.", "BRIGHTNESS_FAILED");
                return;
            }
            call.resolve(new JSObject().put("percent", percent));
        } catch (SecurityException error) {
            call.reject("Android did not allow the brightness change.", "BRIGHTNESS_FAILED", error);
        } catch (Exception error) {
            call.reject("Screen brightness could not be changed.", "BRIGHTNESS_FAILED", error);
        }
    }

    @PluginMethod
    public void openTarget(PluginCall call) {
        String target = call.getString("target", "").trim().toLowerCase(java.util.Locale.ROOT);
        Intent intent;
        switch (target) {
            case "camera":
                intent = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                break;
            case "settings":
                intent = new Intent(Settings.ACTION_SETTINGS);
                break;
            case "calculator":
                intent = new Intent(Intent.ACTION_MAIN);
                intent.addCategory(Intent.CATEGORY_APP_CALCULATOR);
                break;
            default:
                call.reject("That app shortcut is not on Seed Zero's allowlist.", "TARGET_NOT_ALLOWED");
                return;
        }
        getBridge().executeOnMainThread(() -> {
            try {
                getActivity().startActivity(intent);
                call.resolve(new JSObject().put("opened", target));
            } catch (ActivityNotFoundException error) {
                call.reject("Android could not find that app on this device.", "TARGET_UNAVAILABLE", error);
            } catch (Exception error) {
                call.reject("Android could not open that app.", "TARGET_FAILED", error);
            }
        });
    }

    @PluginMethod
    public void setAlarm(PluginCall call) {
        int hour = call.getInt("hour", -1);
        int minute = call.getInt("minute", -1);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            call.reject("Choose a valid alarm time.", "INVALID_ALARM_TIME");
            return;
        }
        Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Seed Zero")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
        getBridge().executeOnMainThread(() -> {
            try {
                getActivity().startActivity(intent);
                call.resolve(new JSObject().put("opened", true));
            } catch (ActivityNotFoundException error) {
                call.reject("No clock app is available to set an alarm.", "ALARM_UNAVAILABLE", error);
            } catch (Exception error) {
                call.reject("Android could not open the alarm screen.", "ALARM_FAILED", error);
            }
        });
    }

    private JSObject statusObject() {
        JSObject status = new JSObject();
        Intent battery = getContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int percent = level >= 0 && scale > 0 ? Math.round(level * 100f / scale) : -1;
        int temperature = battery == null ? Integer.MIN_VALUE : battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        int batteryState = battery == null ? BatteryManager.BATTERY_STATUS_UNKNOWN
            : battery.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        boolean charging = batteryState == BatteryManager.BATTERY_STATUS_CHARGING
            || batteryState == BatteryManager.BATTERY_STATUS_FULL;

        StatFs data = new StatFs(Environment.getDataDirectory().getPath());
        long freeBytes = data.getAvailableBytes();
        long totalBytes = data.getTotalBytes();
        AudioManager audio = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        int volumePercent = -1;
        if (audio != null) {
            int minimum = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
                : 0;
            int maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (maximum > minimum) {
                int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                volumePercent = Math.round((current - minimum) * 100f / (maximum - minimum));
            }
        }

        int brightness = -1;
        try {
            brightness = Settings.System.getInt(
                getContext().getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS,
                -1
            );
        } catch (SecurityException ignored) {
            // Brightness access is optional; the app can still display and change other device settings.
        }
        int brightnessPercent = brightness >= 0 ? Math.round(brightness * 100f / 255f) : -1;

        status.put("batteryPercent", percent);
        status.put("batteryTemperatureC", temperature == Integer.MIN_VALUE ? -1 : temperature / 10.0);
        if (batteryState != BatteryManager.BATTERY_STATUS_UNKNOWN) {
            status.put("batteryCharging", charging);
        }
        status.put("availableBytes", freeBytes);
        status.put("totalBytes", totalBytes);
        status.put("volumePercent", volumePercent);
        status.put("flashlightEnabled", flashlightEnabled);
        status.put("brightnessPercent", brightnessPercent);
        status.put("brightnessAccess", Settings.System.canWrite(getContext()));
        return status;
    }
}
