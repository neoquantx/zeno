package com.example.privateassistance.assistant

/**
 * Steps to reach something inside an app, from its home screen. Researched routes come from
 * [AppKnowledge] (data); anything unknown falls back to tapping the label itself, so new apps
 * behave exactly as before with zero per-app code.
 */
object AppRoutes {

    /** Labels to tap in order once [app] is open. Empty means the goal is already home. */
    fun stepsFor(app: String, inner: String): List<String> =
        AppKnowledge.stepsFor(app, inner) ?: listOf(inner)

    /** Short name for confirmations, e.g. "chat". */
    fun goalFor(inner: String): String = inner.trim().removePrefix("the ").trim()
}
