package com.example.privateassistance.assistant

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One incoming chat message caught from a notification. Only exists after the listener is enabled. */
data class ChatMessage(
    val app: String,
    val sender: String,
    val text: String,
    val at: Long = System.currentTimeMillis(),
    val unread: Boolean = true,
    val notifKey: String? = null,
)

/**
 * Recent WhatsApp messages seen in notifications, newest last.
 * In-memory first (fast, testable); mirrored to prefs so "yesterday's messages" survive a restart.
 */
object ZenoNotifications {
    const val MAX = 100
    private const val DEDUP_WINDOW_MS = 2_000L
    private const val PREFS = "zeno_notifications"
    private const val KEY = "items"
    private val lock = Any()
    private val items = ArrayDeque<ChatMessage>()
    private var restored = false
    private val mutableCount = MutableStateFlow(0)
    val countFlow: StateFlow<Int> = mutableCount.asStateFlow()

    fun add(
        app: String,
        sender: String,
        text: String,
        at: Long = System.currentTimeMillis(),
        notifKey: String? = null,
    ) {
        val cleanSender = sender.trim().take(80)
        val cleanText = text.trim().take(500)
        if (cleanSender.isEmpty() || cleanText.isEmpty()) return
        // WhatsApp re-posts active notifications across chats whenever one chat updates; drop matching repeats.
        synchronized(lock) {
            if (items.any {
                    it.app == app && it.sender == cleanSender && it.text == cleanText &&
                        abs(it.at - at) <= DEDUP_WINDOW_MS
                }
            ) {
                return
            }
            items.addLast(ChatMessage(app, cleanSender, cleanText, at, unread = true, notifKey = notifKey))
            while (items.size > MAX) items.removeFirst()
            mutableCount.value = items.size
        }
    }

    /** Marks messages tied to a dismissed/opened notification as read. Returns true if anything changed. */
    fun markRead(notifKey: String?): Boolean {
        if (notifKey.isNullOrBlank()) return false
        synchronized(lock) {
            var changed = false
            for (i in items.indices) {
                val msg = items[i]
                if (msg.notifKey == notifKey && msg.unread) {
                    items[i] = msg.copy(unread = false)
                    changed = true
                }
            }
            return changed
        }
    }

    fun recent(limit: Int = 5): List<ChatMessage> = synchronized(lock) { items.takeLast(limit.coerceIn(1, MAX)) }

    fun unreadSince(since: Long): List<ChatMessage> = synchronized(lock) { items.filter { it.unread && it.at >= since } }

    fun forSender(query: String, limit: Int = 5): List<ChatMessage> {
        val q = NameMatcher.normalize(query)
        if (q.isEmpty()) return emptyList()
        return synchronized(lock) {
            items.filter { NameMatcher.score(q, it.sender) >= 60 || NameMatcher.normalize(it.sender).contains(q) }
                .takeLast(limit.coerceIn(1, MAX))
        }
    }

    fun count(): Int = synchronized(lock) { items.size }

    fun persist(context: Context) {
        try {
            val array = JSONArray()
            synchronized(lock) {
                items.forEach {
                    array.put(
                        JSONObject()
                            .put("app", it.app)
                            .put("sender", it.sender)
                            .put("text", it.text)
                            .put("at", it.at)
                            .put("unread", it.unread)
                            .put("key", it.notifKey ?: ""),
                    )
                }
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun restoreIfNeeded(context: Context) {
        synchronized(lock) {
            if (restored) return
        }
        restore(context)
    }

    fun restore(context: Context) {
        try {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            synchronized(lock) {
                restored = true
                if (raw == null) return
                val array = JSONArray(raw)
                items.clear()
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    items.addLast(
                        ChatMessage(
                            app = o.optString("app"),
                            sender = o.optString("sender"),
                            text = o.optString("text"),
                            at = o.optLong("at"),
                            unread = o.optBoolean("unread", true),
                            notifKey = o.optString("key").ifBlank { null },
                        ),
                    )
                }
                while (items.size > MAX) items.removeFirst()
                mutableCount.value = items.size
            }
        } catch (_: Exception) {
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            items.clear()
            restored = true
            mutableCount.value = 0
        }
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        } catch (_: Exception) {
        }
    }

    /** Test-only reset. */
    internal fun clear() = synchronized(lock) {
        items.clear()
        restored = false
        mutableCount.value = 0
    }
}
