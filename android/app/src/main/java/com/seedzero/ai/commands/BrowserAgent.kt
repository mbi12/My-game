package com.seedzero.ai.commands

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.SearchManager
import java.net.IDN
import java.net.URI
import java.util.Locale

/** Browser handoff agent. Searches are launched in an Android browser/search app; NOVA does not fetch web data. */
class BrowserAgent(private val context: Context, private val appRegistry: AppRegistry) {
    fun openBrowser(): DeviceResult {
        val apps = appRegistry.refresh()
        val browsers = apps.filter { isBrowserCandidate(it) }
        if (browsers.size == 1) return launch(browsers.single())
        if (browsers.size > 1) {
            val preferred = appRegistry.preferredPackage("browser")
            browsers.firstOrNull { it.packageName == preferred }?.let { return launch(it) }
            return DeviceResult.ChooseApp(browsers.take(8))
        }
        return start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER), "Android accepted a request to launch its default browser. Foreground state is not exposed to NOVA.")
    }

    fun openUrl(rawUrl: String): DeviceResult {
        val url = rawUrl.trim().take(2_048)
        if (!isSafeHttpUrl(url)) return DeviceResult.Failure("Only explicit HTTP or HTTPS URLs with a valid host can be opened.")
        return start(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE), "Android accepted a request to open $url in a browser. NOVA does not read or verify the page.")
    }

    fun searchWeb(rawQuery: String): DeviceResult {
        val query = rawQuery.trim().take(300)
        if (query.isBlank()) return DeviceResult.Failure("Tell me what to search for.")
        val intent = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)
        val resolved = try { intent.resolveActivity(context.packageManager) != null } catch (_: Exception) { false }
        if (resolved) return start(intent, "Android accepted a web-search request for “$query”. NOVA does not read the results.")
        val url = "https://www.google.com/search?q=${Uri.encode(query)}"
        return openUrl(url)
    }

    fun searchYouTube(rawQuery: String): DeviceResult {
        val query = rawQuery.trim().take(300)
        if (query.isBlank()) return DeviceResult.Failure("Tell me what to search for on YouTube.")
        return openUrl("https://www.youtube.com/results?search_query=${Uri.encode(query)}")
    }

    fun openGitHub(): DeviceResult = openUrl("https://github.com/")

    private fun launch(candidate: LaunchCandidate): DeviceResult {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(candidate.packageName, candidate.activityName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            appRegistry.markLaunchRequested(candidate.packageName)
            DeviceResult.Success("Android accepted a launch request for ${candidate.label}. NOVA cannot verify that it stayed in the foreground.")
        } catch (_: SecurityException) {
            DeviceResult.Failure("Android denied the browser launch request.")
        } catch (error: Exception) {
            DeviceResult.Failure(error.message ?: "Android could not launch that browser.")
        }
    }

    private fun isBrowserCandidate(app: LaunchCandidate): Boolean {
        val label = AppResolver.normalize(app.label)
        val packageName = app.packageName.lowercase(Locale.ROOT)
        return label.contains("browser") || label == "chrome" || label.contains("internet") ||
            packageName in setOf("com.android.chrome", "com.huawei.browser", "com.android.browser", "com.microsoft.emmx", "org.mozilla.firefox")
    }

    private fun start(intent: Intent, message: String): DeviceResult = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolution = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.packageManager.resolveActivity(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        }
        if (resolution == null) DeviceResult.Failure("No installed app can handle this browser request.")
        else {
            context.startActivity(intent)
            DeviceResult.Success(message)
        }
    } catch (_: SecurityException) {
        DeviceResult.Failure("Android denied the browser request.")
    } catch (error: Exception) {
        DeviceResult.Failure(error.message ?: "Android could not handle the browser request.")
    }

    companion object {
        fun isSafeHttpUrl(raw: String): Boolean {
            if (raw.length !in 1..2_048) return false
            return try {
                val uri = URI(raw.trim())
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                val host = uri.host ?: return false
                val validHost = if (host.startsWith("[") && host.endsWith("]")) {
                    host.drop(1).dropLast(1).matches(Regex("[0-9a-fA-F:.]+"))
                } else {
                    val ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
                    ascii.length in 1..253 && ascii.split('.').all { it.isNotBlank() && it.length <= 63 }
                }
                scheme in setOf("http", "https") && uri.rawUserInfo == null && validHost &&
                    (uri.port == -1 || uri.port in 1..65_535)
            } catch (_: Exception) { false }
        }
    }
}
