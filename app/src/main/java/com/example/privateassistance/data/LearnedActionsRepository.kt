package com.example.privateassistance.data

import android.content.Context
import androidx.core.content.edit
import com.example.privateassistance.assistant.Action
import com.example.privateassistance.assistant.AppEntry
import com.example.privateassistance.assistant.CommandParser
import com.example.privateassistance.assistant.NameMatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** An action meaning the user has confirmed once, so it now runs without asking. */
data class TrustedAction(val key: String, val description: String, val learnedAt: Long)

/** A spoken app nickname ("insta") confirmed to mean a specific app. */
data class AppNickname(val spoken: String, val app: AppEntry, val learnedAt: Long)

/** A sentence Zeno didn't understand that the user taught it. */
data class TaughtPhrase(val phrase: String, val action: Action, val learnedAt: Long)

data class ActionMemory(
    val trusted: List<TrustedAction> = emptyList(),
    val apps: List<AppNickname> = emptyList(),
    val phrases: List<TaughtPhrase> = emptyList(),
)

class LearnedActionsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("zeno_learned_actions", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    val memory: StateFlow<ActionMemory> = state.asStateFlow()

    fun isTrusted(action: Action): Boolean = state.value.trusted.any { it.key == action.trustKey }

    @Synchronized
    fun trust(action: Action) {
        if (isTrusted(action)) return
        val entry = TrustedAction(action.trustKey, action.trustLabel, System.currentTimeMillis())
        write(state.value.copy(trusted = listOf(entry) + state.value.trusted))
    }

    fun appFor(spoken: String): AppEntry? {
        val key = NameMatcher.normalize(spoken)
        return state.value.apps.firstOrNull { it.spoken == key }?.app
    }

    @Synchronized
    fun rememberApp(spoken: String, app: AppEntry) {
        val key = NameMatcher.normalize(spoken)
        if (key.isBlank()) return
        val rest = state.value.apps.filterNot { it.spoken == key }
        write(state.value.copy(apps = listOf(AppNickname(key, app, System.currentTimeMillis())) + rest))
    }

    /** Taught phrase whose wording matches [spoken] closely enough to survive small recognition differences. */
    fun phraseFor(spoken: String): Action? = matchPhrase(state.value.phrases, spoken)

    @Synchronized
    fun teach(phrase: String, action: Action) {
        val key = NameMatcher.normalize(phrase)
        if (key.isBlank()) return
        val rest = state.value.phrases.filterNot { it.phrase == key }
        write(state.value.copy(phrases = listOf(TaughtPhrase(key, action, System.currentTimeMillis())) + rest))
    }

    @Synchronized
    fun forgetTrusted(key: String) = write(state.value.copy(trusted = state.value.trusted.filterNot { it.key == key }))

    @Synchronized
    fun forgetApp(spoken: String) { val key = NameMatcher.normalize(spoken); write(state.value.copy(apps = state.value.apps.filterNot { it.spoken == key })) }

    @Synchronized
    fun forgetPhrase(phrase: String) { val key = NameMatcher.normalize(phrase); write(state.value.copy(phrases = state.value.phrases.filterNot { it.phrase == key })) }

    @Synchronized
    fun clear() = write(ActionMemory())

    private fun write(memory: ActionMemory) {
        val root = JSONObject()
            .put("trusted", JSONArray().apply {
                memory.trusted.forEach { put(JSONObject().put("key", it.key).put("description", it.description).put("at", it.learnedAt)) }
            })
            .put("apps", JSONArray().apply {
                memory.apps.forEach {
                    put(
                        JSONObject().put("spoken", it.spoken).put("label", it.app.label)
                            .put("package", it.app.packageName).put("activity", it.app.activityName).put("at", it.learnedAt),
                    )
                }
            })
            .put("phrases", JSONArray().apply {
                memory.phrases.forEach { put(JSONObject().put("phrase", it.phrase).put("action", Action.toJson(it.action)).put("at", it.learnedAt)) }
            })
        prefs.edit { putString(KEY, root.toString()) }
        state.value = memory
    }

    private fun read(): ActionMemory = try {
        val root = JSONObject(prefs.getString(KEY, "{}") ?: "{}")
        val trusted = root.optJSONArray("trusted") ?: JSONArray()
        val apps = root.optJSONArray("apps") ?: JSONArray()
        val phrases = root.optJSONArray("phrases") ?: JSONArray()
        ActionMemory(
            trusted = (0 until trusted.length()).mapNotNull { i ->
                runCatching {
                    trusted.getJSONObject(i).let {
                        TrustedAction(it.getString("key"), it.getString("description"), it.optLong("at"))
                    }
                }.getOrNull()
            },
            apps = (0 until apps.length()).mapNotNull { i ->
                runCatching {
                    apps.getJSONObject(i).let {
                        AppNickname(
                            it.getString("spoken"),
                            AppEntry(it.getString("label"), it.getString("package"), it.getString("activity")),
                            it.optLong("at"),
                        )
                    }
                }.getOrNull()
            },
            phrases = (0 until phrases.length()).mapNotNull { i ->
                runCatching {
                    phrases.getJSONObject(i).let { o ->
                        Action.fromJson(o.getJSONObject("action"))?.let {
                            TaughtPhrase(o.getString("phrase"), it, o.optLong("at"))
                        }
                    }
                }.getOrNull()
            },
        )
    } catch (_: Exception) {
        ActionMemory()
    }

    companion object {
        private const val KEY = "memory"
        private const val PHRASE_SIMILARITY = 0.85

        internal fun matchPhrase(phrases: List<TaughtPhrase>, spoken: String): Action? {
            val stripped = NameMatcher.normalize(CommandParser.normalize(spoken))
            if (stripped.isBlank()) return null
            return phrases.firstOrNull { it.phrase == stripped }?.action
                ?: NameMatcher.normalize(spoken).takeIf { it != stripped }?.let { rawKey ->
                    phrases.firstOrNull { it.phrase == rawKey }?.action
                }
                ?: phrases.firstOrNull { NameMatcher.similarity(it.phrase, stripped) >= PHRASE_SIMILARITY }?.action
        }
    }
}
