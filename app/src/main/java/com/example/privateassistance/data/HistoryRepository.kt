package com.example.privateassistance.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class Exchange(
    val id: Long,
    val timestamp: Long,
    val query: String,
    val reply: String,
    val onDevice: Boolean,
)

/** Conversation log kept only in app-private storage. Newest first. */
class HistoryRepository(context: Context, private val scope: CoroutineScope) {

    private val file = File(context.filesDir, "history.json")
    private val mutex = Mutex()
    private val state = MutableStateFlow<List<Exchange>>(emptyList())
    private var loaded = false

    val items: StateFlow<List<Exchange>> = state.asStateFlow()

    init {
        mutate { it }
    }

    fun add(query: String, reply: String, onDevice: Boolean) {
        val now = System.currentTimeMillis()
        mutate { current ->
            val id = (current.firstOrNull()?.id ?: 0L).coerceAtLeast(now - 1) + 1
            (listOf(Exchange(id, now, query, reply, onDevice)) + current).take(MAX_ITEMS)
        }
    }

    fun delete(id: Long) = mutate { current -> current.filterNot { it.id == id } }

    fun clear() = mutate { emptyList() }

    fun prune(retentionDays: Int) {
        if (retentionDays <= 0) return
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(retentionDays.toLong())
        mutate { current -> current.filter { it.timestamp >= cutoff } }
    }

    private fun mutate(transform: (List<Exchange>) -> List<Exchange>) {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                // Every mutation must see the persisted list, whatever order the coroutines run in.
                if (!loaded) {
                    state.value = load()
                    loaded = true
                }
                val before = state.value
                val after = transform(before)
                if (after != before) {
                    state.value = after
                    save(after)
                }
            }
        }
    }

    private fun load(): List<Exchange> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                Exchange(
                    id = o.getLong("id"),
                    timestamp = o.getLong("timestamp"),
                    query = o.getString("query"),
                    reply = o.getString("reply"),
                    onDevice = o.optBoolean("onDevice", false),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "History file unreadable, starting fresh", e)
            emptyList()
        }
    }

    private fun save(items: List<Exchange>) {
        try {
            val array = JSONArray()
            items.forEach { e ->
                array.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("timestamp", e.timestamp)
                        .put("query", e.query)
                        .put("reply", e.reply)
                        .put("onDevice", e.onDevice),
                )
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(array.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save history", e)
        }
    }

    private companion object {
        const val TAG = "ZenoHistory"
        const val MAX_ITEMS = 1000
    }
}
