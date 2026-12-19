package com.example.privateassistance.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A spoken name ("mom") the user has confirmed maps to one exact contact number. */
data class LearnedContact(
    val alias: String,
    val name: String,
    val number: String,
    val learnedAt: Long,
)

class LearnedContactsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("zeno_learned_contacts", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    val items: StateFlow<List<LearnedContact>> = state.asStateFlow()

    fun find(spoken: String): LearnedContact? {
        val key = normalizeAlias(spoken)
        return state.value.firstOrNull { it.alias == key }
    }

    @Synchronized
    fun save(spoken: String, name: String, number: String) {
        val key = normalizeAlias(spoken)
        if (key.isBlank()) return
        val entry = LearnedContact(key, name, number, System.currentTimeMillis())
        write(listOf(entry) + state.value.filterNot { it.alias == key })
    }

    @Synchronized
    fun remove(alias: String) {
        val key = normalizeAlias(alias)
        write(state.value.filterNot { it.alias == key })
    }

    @Synchronized
    fun clear() = write(emptyList())

    private fun write(items: List<LearnedContact>) {
        state.value = items
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("alias", it.alias)
                    .put("name", it.name)
                    .put("number", it.number)
                    .put("learnedAt", it.learnedAt),
            )
        }
        prefs.edit { putString(KEY, array.toString()) }
    }

    private fun read(): List<LearnedContact> = try {
        val array = JSONArray(prefs.getString(KEY, "[]"))
        (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                LearnedContact(o.getString("alias"), o.getString("name"), o.getString("number"), o.optLong("learnedAt"))
            }.getOrNull()
        }
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        private const val KEY = "items"

        fun normalizeAlias(spoken: String): String = spoken.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("my ")
            .trim()
    }
}
