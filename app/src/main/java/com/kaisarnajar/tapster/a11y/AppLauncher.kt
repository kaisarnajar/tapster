package com.kaisarnajar.tapster.a11y

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** An app the user could open from the launcher. */
data class LaunchableApp(val label: String, val packageName: String)

/** Finds an installed app by its name, forgiving case, spacing and small typos. */
object AppLauncher {

    fun installedApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { LaunchableApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }

    /** Launches [name] (a label like "WhatsApp" or a package name). */
    fun launch(context: Context, name: String): CommandResult {
        val apps = installedApps(context)
        val app = AppMatcher.best(name, apps)
            ?: return CommandResult(false, "No installed app called \"$name\"")
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return CommandResult(false, "${app.label} can't be opened from the launcher")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            CommandResult(true, "Opened ${app.label}")
        } catch (e: Exception) {
            CommandResult(false, "Couldn't open ${app.label}: ${e.message}")
        }
    }
}

/** Plain matching rules, kept apart from Android so they can be tested. */
object AppMatcher {

    private val aliases = mapOf(
        "settings" to listOf("settings"),
        "camera" to listOf("camera"),
        "phone" to listOf("phone", "dialer"),
        "messages" to listOf("messages", "messaging", "sms"),
        "browser" to listOf("chrome", "internet", "samsung internet"),
        "files" to listOf("my files", "files"),
        "gallery" to listOf("gallery", "photos"),
        "calculator" to listOf("calculator")
    )

    private val brands = listOf("google", "samsung", "galaxy", "microsoft")

    fun normalize(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    fun best(query: String, apps: List<LaunchableApp>): LaunchableApp? {
        val q = normalize(query)
        if (q.isEmpty()) return null
        apps.firstOrNull { it.packageName.equals(query.trim(), ignoreCase = true) }?.let { return it }
        apps.firstOrNull { normalize(it.label) == q }?.let { return it }
        aliases[q]?.forEach { alias -> apps.firstOrNull { normalize(it.label) == normalize(alias) }?.let { return it } }
        // "Google Maps" is labelled "Maps" on many phones: try the name without its brand.
        brands.firstOrNull { q.startsWith(it) && q.length > it.length }?.let { brand ->
            val rest = q.removePrefix(brand)
            apps.firstOrNull { normalize(it.label) == rest }?.let { return it }
        }
        apps.filter { normalize(it.label).startsWith(q) }.minByOrNull { it.label.length }?.let { return it }
        apps.filter { normalize(it.label).contains(q) }.minByOrNull { it.label.length }?.let { return it }
        apps.filter { q.contains(normalize(it.label)) && normalize(it.label).length >= 4 }
            .maxByOrNull { it.label.length }?.let { return it }
        val close = apps.map { it to distance(normalize(it.label), q) }.minByOrNull { it.second }
        return close?.takeIf { it.second <= maxOf(1, q.length / 4) }?.first
    }

    private fun distance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }
}
