package com.seedzero.ai.commands

import java.util.Locale

/** Answers narrow questions from current framework readings; never substitutes guessed values. */
object DeviceInfoRouter {
    fun answer(text: String, snapshot: DeviceSnapshot): String? {
        val query = text.trim().lowercase(Locale.ROOT)
        if (query.length > 250) return null

        if (matches(query, listOf("battery", "charge", "charging")) &&
            matches(query, listOf("how", "what", "level", "percent", "much", "status", "remaining", "charge", "charging", "battery"))) {
            val status = when (snapshot.charging) {
                true -> "charging"
                false -> "not charging"
                null -> "charge status unavailable"
            }
            val percentage = snapshot.batteryPercent?.let { "$it%" } ?: "unavailable"
            val temperature = snapshot.batteryTemperatureC?.let { " The reported battery temperature is ${"%.1f".format(Locale.ROOT, it)}°C." }.orEmpty()
            return "Android reports $percentage battery, $status.$temperature"
        }

        if (matches(query, listOf("storage", "space", "disk")) && matches(query, listOf("free", "available", "much", "storage", "space"))) {
            return "Android reports ${formatBytes(snapshot.availableStorageBytes)} free of ${formatBytes(snapshot.totalStorageBytes)} internal storage."
        }

        if (matches(query, listOf("ram", "memory")) && matches(query, listOf("free", "available", "much", "ram", "memory"))) {
            return "Android reports ${formatBytes(snapshot.availableRamBytes)} available RAM out of ${formatBytes(snapshot.totalRamBytes)}. NOVA is using approximately ${formatBytes(snapshot.appPssBytes)} of proportional set size right now."
        }

        if (matches(query, listOf("time", "date", "today")) && matches(query, listOf("time", "date", "today", "now"))) {
            return "The device's local time is ${snapshot.currentTime}."
        }

        if (matches(query, listOf("phone", "device", "android", "model")) && matches(query, listOf("what", "which", "model", "device", "phone", "version", "android"))) {
            return "Android reports ${snapshot.deviceModel}, running Android ${snapshot.androidVersion}."
        }

        if (matches(query, listOf("network", "wifi", "wi-fi", "internet", "connected", "offline")) &&
            matches(query, listOf("network", "wifi", "wi-fi", "internet", "connected", "offline", "status"))) {
            return "Android reports the current network as ${snapshot.network}. NOVA has no Internet permission and does not use a network connection."
        }

        if (matches(query, listOf("hot", "temperature", "thermal")) && matches(query, listOf("phone", "device", "thermal", "temperature", "hot"))) {
            val battery = snapshot.batteryTemperatureC?.let { " Battery temperature: ${"%.1f".format(Locale.ROOT, it)}°C." }.orEmpty()
            return "Android's reported thermal status is ${snapshot.thermalStatus}.$battery"
        }
        return null
    }

    private fun matches(text: String, words: List<String>): Boolean = words.any { word ->
        Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])").containsMatchIn(text)
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "unavailable"
        if (bytes < 1_024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1_024 && unit < units.lastIndex) { value /= 1_024; unit++ }
        return "%.1f %s".format(Locale.ROOT, value, units[unit])
    }
}
