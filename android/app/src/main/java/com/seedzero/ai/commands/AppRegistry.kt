package com.seedzero.ai.commands

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

/** A launcher entry currently visible to this application under Android package-visibility rules. */
data class LaunchCandidate(
    val label: String,
    val packageName: String,
    val activityName: String = "",
    val aliases: List<String> = emptyList(),
    val lastSuccessfulLaunch: Long? = null
)

sealed interface AppResolution {
    data class Found(val app: LaunchCandidate) : AppResolution
    data class Choose(val apps: List<LaunchCandidate>) : AppResolution
    data object Missing : AppResolution
}

/** Pure resolver: exact labels/aliases first, then only cautious, unambiguous fuzzy matches. */
object AppResolver {
    fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    fun resolve(query: String, apps: List<LaunchCandidate>, preferredPackage: String? = null): AppResolution {
        val needle = normalize(query)
        if (needle.isBlank()) return AppResolution.Missing
        val available = apps.filter { it.packageName.isNotBlank() }
        preferredPackage?.let { preferred ->
            available.firstOrNull { it.packageName == preferred }?.let { return AppResolution.Found(it) }
        }
        val exact = available.filter { app -> names(app).any { normalize(it) == needle } }
            .distinctBy { it.packageName }
        if (exact.size == 1) return AppResolution.Found(exact.single())
        if (exact.size > 1) return AppResolution.Choose(exact.take(8))

        val candidates = available.mapNotNull { app ->
            val best = names(app).map { normalize(it) }.filter(String::isNotBlank)
                .minOfOrNull { name -> score(needle, name) } ?: return@mapNotNull null
            if (best <= 0.25) app to best else null
        }.groupBy { it.first.packageName }.map { (_, matches) -> matches.minBy { it.second } }
            .sortedBy { it.second }
        if (candidates.isEmpty()) return AppResolution.Missing
        if (candidates.size == 1) return AppResolution.Found(candidates.single().first)
        val best = candidates[0]
        val second = candidates[1]
        if (best.second <= 0.18 && second.second - best.second >= 0.15) return AppResolution.Found(best.first)
        return AppResolution.Choose(candidates.take(8).map { it.first })
    }

    private fun names(app: LaunchCandidate): List<String> = buildList {
        add(app.label)
        add(app.packageName)
        addAll(app.aliases)
        when (app.packageName) {
            "com.facebook.katana" -> add("fb")
            "com.facebook.lite" -> { add("fb lite"); add("facebook lite") }
            "com.android.chrome" -> { add("chrome"); add("google chrome") }
            "com.google.android.documentsui", "com.android.documentsui", "com.huawei.filemanager" -> {
                add("files"); add("file manager"); add("my files")
            }
            "com.huawei.browser", "com.android.browser" -> { add("browser"); add("internet") }
            "com.google.android.youtube" -> add("youtube")
            "com.whatsapp" -> { add("wa"); add("whatsapp") }
            "com.android.calculator2", "com.google.android.calculator" -> { add("calc"); add("calculator") }
            "com.android.camera2", "com.huawei.camera" -> add("camera")
        }
    }

    private fun score(query: String, name: String): Double {
        if (query == name) return 0.0
        if (name.startsWith(query) || query.startsWith(name)) {
            val longer = max(query.length, name.length).coerceAtLeast(1)
            return (longer - minOf(query.length, name.length)).toDouble() / longer
        }
        if (query.length < 4 || name.length < 4) return 1.0
        val distance = editDistance(query, name)
        val longest = max(query.length, name.length).coerceAtLeast(1)
        return distance.toDouble() / longest
    }

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) {
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + if (a[i] == b[j]) 0 else 1
                )
            }
            previous = current
        }
        return previous[b.length]
    }
}

/** PackageManager-backed installed-app registry with user aliases and app-choice preferences. */
class AppRegistry(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences("nova_app_registry", Context.MODE_PRIVATE)

    fun refresh(): List<LaunchCandidate> {
        val manager = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val results = try {
            if (Build.VERSION.SDK_INT >= 33) {
                manager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            } else {
                @Suppress("DEPRECATION")
                manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        } catch (_: SecurityException) { emptyList() }
        val aliases = readAliases()
        return results.mapNotNull { resolveInfo -> toCandidate(resolveInfo, manager, aliases) }
            .filter { it.packageName != appContext.packageName }
            .distinctBy { it.packageName }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    fun setAliases(packageName: String, rawAliases: String): List<LaunchCandidate> {
        require(packageName.isNotBlank()) { "Choose an installed application first." }
        val clean = rawAliases.split(',', ';', '\n')
            .map { it.trim().take(40) }
            .filter(String::isNotBlank)
            .map(AppResolver::normalize)
            .distinct()
            .take(MAX_ALIASES)
        val all = readAliases().toMutableMap()
        if (clean.isEmpty()) all.remove(packageName) else all[packageName] = clean
        prefs.edit().putString(KEY_ALIASES, JSONObject().apply {
            all.forEach { (key, values) -> put(key, JSONArray(values)) }
        }.toString()).apply()
        return refresh()
    }

    fun rememberChoice(query: String, packageName: String) {
        val key = AppResolver.normalize(query).take(80)
        if (key.isNotBlank() && packageName.isNotBlank()) prefs.edit().putString("preferred_$key", packageName).apply()
    }

    fun preferredPackage(query: String): String? = prefs.getString("preferred_${AppResolver.normalize(query).take(80)}", null)

    fun markLaunchRequested(packageName: String) {
        val values = readLaunchTimes().toMutableMap()
        values[packageName] = System.currentTimeMillis()
        prefs.edit().putString(KEY_LAUNCH_TIMES, JSONObject(values.mapValues { it.value }.toMap()).toString()).apply()
    }

    fun resolve(query: String, apps: List<LaunchCandidate> = refresh()): AppResolution =
        AppResolver.resolve(query, apps, preferredPackage(query))

    private fun toCandidate(info: ResolveInfo, manager: PackageManager, aliasMap: Map<String, List<String>>): LaunchCandidate? {
        val activity = info.activityInfo ?: return null
        val packageName = activity.packageName ?: return null
        val label = try { info.loadLabel(manager)?.toString()?.trim().orEmpty() } catch (_: Exception) { "" }
        if (label.isBlank()) return null
        return LaunchCandidate(
            label = label,
            packageName = packageName,
            activityName = activity.name.orEmpty(),
            aliases = aliasMap[packageName].orEmpty(),
            lastSuccessfulLaunch = readLaunchTimes()[packageName]
        )
    }

    private fun readAliases(): Map<String, List<String>> = try {
        val json = JSONObject(prefs.getString(KEY_ALIASES, "{}") ?: "{}")
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val array = json.optJSONArray(key) ?: continue
                put(key, buildList { for (i in 0 until array.length()) add(array.optString(i).take(40)) })
            }
        }
    } catch (_: Exception) { emptyMap() }

    private fun readLaunchTimes(): Map<String, Long> = try {
        val json = JSONObject(prefs.getString(KEY_LAUNCH_TIMES, "{}") ?: "{}")
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, json.optLong(key))
            }
        }
    } catch (_: Exception) { emptyMap() }

    companion object {
        private const val KEY_ALIASES = "user_aliases"
        private const val KEY_LAUNCH_TIMES = "last_launch_requested"
        const val MAX_ALIASES = 8
    }
}
