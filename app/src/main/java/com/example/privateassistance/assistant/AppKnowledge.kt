package com.example.privateassistance.assistant

/**
 * Researched knowledge of where things live inside popular apps: button labels to tap in
 * order, from the app's home screen. This is DATA, not per-app code: one generic executor
 * ([com.example.privateassistance.control.StepPlanner] plus TapSteps) runs every route, and
 * anything missing or renamed on screen is reported honestly instead of guessed.
 *
 * Sources: public how-to guides plus on-device screenshots. An empty step list means the
 * goal is already the app's home (e.g. Telegram opens on its chat list).
 */
object AppKnowledge {

    private val MESSAGE_WORDS = setOf(
        "chat", "chats", "message", "messages", "dm", "dms", "conversation", "conversations", "convo",
        "inbox", "direct",
    )
    private val NOTIFICATION_WORDS = setOf("notification", "notifications", "updates", "alerts", "activity")
    private val SETTINGS_WORDS = setOf("settings", "setting", "options", "preferences")

    /** Goal kinds this table knows, or null when the words match none of them. */
    private fun goalOf(inner: String): String? {
        val words = NameMatcher.normalize(inner).split(' ').toSet()
        return when {
            words.any { it in MESSAGE_WORDS } -> "messages"
            words.any { it in NOTIFICATION_WORDS } -> "notifications"
            words.any { it in SETTINGS_WORDS } -> "settings"
            else -> null
        }
    }

    private val ROUTES: Map<String, Map<String, List<String>>> = mapOf(
        // Seen on-device: bottom bell is Inbox, top tabs are Notifications | Chats.
        "reddit" to mapOf(
            "messages" to listOf("inbox", "chats"),
            "notifications" to listOf("inbox", "notifications"),
        ),
        // Seen on-device: bottom tabs are Chats | Updates | Communities | Calls.
        "whatsapp" to mapOf(
            "messages" to listOf("chats"),
            "settings" to listOf("more options", "settings"),
        ),
        // Chat list is the home screen; Settings lives behind the hamburger menu.
        "telegram" to mapOf(
            "messages" to emptyList(),
            "settings" to listOf("menu", "settings"),
        ),
        // Bottom bar envelope tab opens messages directly.
        "x" to mapOf("messages" to listOf("messages")),
        "twitter" to mapOf("messages" to listOf("messages")),
        // Paper-airplane / Messenger icon, top right of the feed.
        "instagram" to mapOf("messages" to listOf("direct")),
        // Bell on top opens notifications.
        "youtube" to mapOf("notifications" to listOf("notifications")),
    )

    private fun appKey(app: String): String? {
        val a = NameMatcher.normalize(app)
        if (a.isEmpty()) return null
        val tokens = a.split(' ').toSet()
        return ROUTES.keys.firstOrNull { key -> key in tokens || (key.length >= 4 && key in a) }
    }

    /** Steps for [inner] inside [app], or null when no researched route matches (caller taps [inner] itself). */
    fun stepsFor(app: String, inner: String): List<String>? {
        val goal = goalOf(inner) ?: return null
        return ROUTES[appKey(app) ?: return null]?.get(goal)
    }
}
