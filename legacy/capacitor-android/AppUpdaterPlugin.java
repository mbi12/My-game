package com.seedzero.app;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import org.json.JSONObject;

@CapacitorPlugin(name = "AppUpdater")
public class AppUpdaterPlugin extends Plugin {

    private static final String UPDATE_MANIFEST_URL =
        "https://github.com/mbi12/My-game/releases/latest/download/update.json";
    private static final String APK_FILE_NAME = "seed-zero-update.apk";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final long MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final long MAX_APK_BYTES = 150L * 1024L * 1024L;

    @PluginMethod
    public void checkForUpdate(PluginCall call) {
        getBridge().execute(() -> {
            try {
                JSONObject manifest = fetchUpdateManifest();
                long currentVersion = getInstalledVersionCode();
                long availableVersion = manifest.optLong("versionCode", 0);
                String versionName = manifest.optString("versionName", "");
                String apkUrl = manifest.optString("apkUrl", "");
                String sha256 = manifest.optString("sha256", "");

                validateDownloadUrl(apkUrl);
                if (availableVersion <= 0 || sha256.length() != 64) {
                    throw new IllegalStateException("The release update manifest is incomplete.");
                }

                JSObject result = new JSObject();
                result.put("currentVersionCode", currentVersion);
                result.put("latestVersionCode", availableVersion);
                result.put("latestVersionName", versionName);
                result.put("releaseNotes", manifest.optString("releaseNotes", ""));
                result.put("updateAvailable", availableVersion > currentVersion);
                call.resolve(result);
            } catch (Exception error) {
                call.reject("Could not check for an app update. " + safeMessage(error), "UPDATE_CHECK_FAILED", error);
            }
        });
    }

    @PluginMethod
    public void downloadAndInstall(PluginCall call) {
        getBridge().execute(() -> {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !getContext().getPackageManager().canRequestPackageInstalls()) {
                    getBridge().executeOnMainThread(() -> {
                        Intent settingsIntent = new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getContext().getPackageName())
                        );
                        settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        getActivity().startActivity(settingsIntent);
                    });
                    call.reject(
                        "Allow Seed Zero to install app updates in Android settings, then tap Install update again.",
                        "INSTALL_PERMISSION_REQUIRED"
                    );
                    return;
                }

                JSONObject manifest = fetchUpdateManifest();
                long availableVersion = manifest.optLong("versionCode", 0);
                if (availableVersion <= getInstalledVersionCode()) {
                    call.reject("Seed Zero is already up to date.", "NO_UPDATE_AVAILABLE");
                    return;
                }

                String apkUrl = manifest.optString("apkUrl", "");
                String expectedSha256 = manifest.optString("sha256", "").toLowerCase(Locale.US);
                validateDownloadUrl(apkUrl);
                if (expectedSha256.length() != 64) {
                    throw new IllegalStateException("The release checksum is missing or invalid.");
                }

                File apk = downloadVerifiedApk(apkUrl, expectedSha256);
                verifyPackage(apk, availableVersion);

                Uri apkUri = FileProvider.getUriForFile(
                    getContext(),
                    getContext().getPackageName() + ".fileprovider",
                    apk
                );
                Intent installIntent = new Intent(Intent.ACTION_VIEW);
                installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
                installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                installIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

                getBridge().executeOnMainThread(() -> {
                    try {
                        getActivity().startActivity(installIntent);
                        call.resolve(new JSObject().put("installerOpened", true));
                    } catch (Exception error) {
                        call.reject("Android could not open the package installer.", "INSTALLER_UNAVAILABLE", error);
                    }
                });
            } catch (Exception error) {
                call.reject("Could not download the update. " + safeMessage(error), "UPDATE_INSTALL_FAILED", error);
            }
        });
    }

    private JSONObject fetchUpdateManifest() throws Exception {
        HttpURLConnection connection = openHttpsConnection(UPDATE_MANIFEST_URL);
        try {
            if (connection.getContentLengthLong() > MAX_MANIFEST_BYTES) {
                throw new IllegalStateException("The update manifest is too large.");
            }
            StringBuilder body = new StringBuilder();
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(input, "UTF-8"))) {
                char[] buffer = new char[4096];
                int read;
                long total = 0;
                while ((read = reader.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_MANIFEST_BYTES) {
                        throw new IllegalStateException("The update manifest is too large.");
                    }
                    body.append(buffer, 0, read);
                }
            }
            return new JSONObject(body.toString());
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection openHttpsConnection(String address) throws Exception {
        String currentAddress = address;
        for (int redirect = 0; redirect < 6; redirect++) {
            URL url = new URL(currentAddress);
            if (!"https".equalsIgnoreCase(url.getProtocol()) || !isAllowedHost(url.getHost())) {
                throw new SecurityException("Update URLs must use HTTPS on the official release host.");
            }

            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "SeedZero-Android-Updater");
            connection.setRequestProperty("Accept", "application/octet-stream, application/json");

            int status = connection.getResponseCode();
            if (status >= 200 && status < 300) return connection;
            if (status >= 300 && status < 400) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IllegalStateException("The release server returned an invalid redirect.");
                }
                currentAddress = new URL(url, location).toString();
                continue;
            }

            connection.disconnect();
            throw new IllegalStateException("The release server returned HTTP " + status + ".");
        }
        throw new IllegalStateException("Too many redirects while contacting the release server.");
    }

    private boolean isAllowedHost(String host) {
        String normalized = host.toLowerCase(Locale.US);
        return normalized.equals("github.com") || normalized.endsWith(".githubusercontent.com");
    }

    private void validateDownloadUrl(String address) throws Exception {
        URL url = new URL(address);
        if (!"https".equalsIgnoreCase(url.getProtocol()) || !isAllowedHost(url.getHost())) {
            throw new SecurityException("The APK URL is not on the official HTTPS release host.");
        }
    }

    private File downloadVerifiedApk(String address, String expectedSha256) throws Exception {
        File updateDirectory = new File(getContext().getCacheDir(), "app-updates");
        if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
            throw new IllegalStateException("Could not create the app update cache.");
        }

        File apk = new File(updateDirectory, APK_FILE_NAME);
        if (apk.exists() && expectedSha256.equals(sha256(apk))) return apk;

        File partial = new File(updateDirectory, APK_FILE_NAME + ".part");
        if (partial.exists()) partial.delete();

        HttpURLConnection connection = openHttpsConnection(address);
        try {
            long contentLength = connection.getContentLengthLong();
            if (contentLength > MAX_APK_BYTES) {
                throw new IllegalStateException("The APK is larger than the allowed download size.");
            }

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream output = new FileOutputStream(partial)) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_APK_BYTES) {
                        throw new IllegalStateException("The APK is larger than the allowed download size.");
                    }
                    digest.update(buffer, 0, read);
                    output.write(buffer, 0, read);
                }
                output.flush();
            }

            String actual = toHex(digest.digest());
            if (!expectedSha256.equalsIgnoreCase(actual)) {
                throw new SecurityException("The downloaded APK checksum did not match the release manifest.");
            }
            if (apk.exists() && !apk.delete()) {
                throw new IllegalStateException("Could not replace the cached update file.");
            }
            if (!partial.renameTo(apk)) {
                throw new IllegalStateException("Could not finalize the downloaded update.");
            }
            return apk;
        } catch (Exception error) {
            if (partial.exists()) partial.delete();
            throw error;
        } finally {
            connection.disconnect();
        }
    }

    private String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return toHex(digest.digest());
    }

    private String toHex(byte[] bytes) {
        StringBuilder value = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) value.append(String.format(Locale.US, "%02x", item & 0xff));
        return value.toString();
    }

    private void verifyPackage(File apk, long expectedVersionCode) throws Exception {
        PackageManager packageManager = getContext().getPackageManager();
        PackageInfo info = packageManager.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (info == null || !getContext().getPackageName().equals(info.packageName)) {
            throw new SecurityException("The downloaded file is not a Seed Zero update.");
        }
        long apkVersionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            ? info.getLongVersionCode()
            : info.versionCode;
        if (apkVersionCode != expectedVersionCode) {
            throw new SecurityException("The APK version does not match the release manifest.");
        }
    }

    private long getInstalledVersionCode() throws Exception {
        PackageManager packageManager = getContext().getPackageManager();
        PackageInfo info;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            info = packageManager.getPackageInfo(
                getContext().getPackageName(),
                PackageManager.PackageInfoFlags.of(0)
            );
        } else {
            //noinspection deprecation
            info = packageManager.getPackageInfo(getContext().getPackageName(), 0);
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode;
    }

    private String safeMessage(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? "Please try again later." : message;
    }
}
