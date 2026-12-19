package com.example.privateassistance.assistant

import android.content.Context
import android.content.Intent

data class AppEntry(val label: String, val packageName: String, val activityName: String) {
    fun launchIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setClassName(packageName, activityName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}

/** Installed launchable apps, matched by spoken name. */
class AppCatalog(context: Context) {

    private val appContext = context.applicationContext
    @Volatile private var cached: List<AppEntry>? = null
    @Volatile private var cacheAt = 0L

    fun findEmbedded(spoken: String): AppEntry? {
        val n = NameMatcher.normalize(spoken)
        if (n.isBlank()) return null
        val tokens = n.split(' ').toSet()
        var best: Pair<AppEntry, Int>? = null
        for (app in installed()) {
            val label = NameMatcher.normalize(app.label)
            val labelTokens = label.split(' ').toSet()
            val score = when {
                label in n -> 100
                labelTokens.all { it in tokens } -> 90
                labelTokens.any { tokens.contains(it) && it.length >= 4 } -> 80
                else -> 0
            }
            if (score > 0 && (best == null || score > best.second)) best = app to score
        }
        return best?.first
    }

    fun find(spoken: String): List<AppEntry> {
        val apps = installed()
        val scored = apps.map { it to score(spoken, it.label) }.filter { it.second > 0 }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == best }.map { it.first }.sortedBy { it.label }.distinctBy { it.packageName }
    }

    fun isInstalled(packageName: String): Boolean = installed().any { it.packageName == packageName }

    private fun installed(): List<AppEntry> {
        cached?.let { c -> if (System.currentTimeMillis() - cacheAt < 10_000) return c }
        return try {
            val pm = appContext.packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val result = pm.queryIntentActivities(query, 0)
                .filter { it.activityInfo.packageName != appContext.packageName }
                .mapNotNull {
                    try { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.activityInfo.name) } catch (e: Exception) { null }
                }
                .distinctBy { it.packageName to it.activityName }
            cached = result
            cacheAt = System.currentTimeMillis()
            result
        } catch (e: Exception) { cached ?: emptyList() }
    }

    private fun score(spoken: String, label: String): Int {
        val s = NameMatcher.normalize(spoken)
        val l = NameMatcher.normalize(label)
        val compactS = s.replace(" ", "")
        val compactL = l.replace(" ", "")
        return when {
            s.isEmpty() -> 0
            s == l || compactS == compactL -> 100
            l.startsWith("$s ") || l.split(' ').contains(s) -> 80
            compactL.startsWith(compactS) && compactS.length >= 4 -> 75
            NameMatcher.similarity(compactS, compactL) >= 0.8 -> 60
            else -> 0
        }
    }
}
