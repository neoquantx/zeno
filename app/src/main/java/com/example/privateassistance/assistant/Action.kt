package com.example.privateassistance.assistant

import com.example.privateassistance.control.ElementRef
import org.json.JSONArray
import org.json.JSONObject

enum class InfoKind { Time, Date, Battery, Help }

/**
 * A fully resolved thing Zeno can do. [trustKey] identifies its *meaning*: once the user confirms an
 * action, any later request that resolves to the same key runs without asking again.
 */
sealed interface Action {
    val trustKey: String

    /** Imperative description used in confirmations, e.g. "Turn the flashlight on". */
    fun describe(): String

    /** How the learned meaning is listed in Settings; generic when the details change per request. */
    val trustLabel: String get() = describe()

    /** Irreversible: confirmed out loud every time, never trusted. */
    val alwaysConfirm: Boolean get() = false

    /** False for actions tied to one screen's contents, which can't be replayed later from a taught phrase. */
    val learnable: Boolean get() = true

    data class Info(val kind: InfoKind) : Action {
        override val trustKey get() = "info:${kind.name.lowercase()}"
        override fun describe() = when (kind) {
            InfoKind.Time -> "Tell you the time"
            InfoKind.Date -> "Tell you the date"
            InfoKind.Battery -> "Tell you the battery level"
            InfoKind.Help -> "List what I can do"
        }
    }

    data class Flash(val state: Toggle) : Action {
        override val trustKey get() = "flashlight:${state.name.lowercase()}"
        override fun describe() = when (state) {
            Toggle.On -> "Turn the flashlight on"
            Toggle.Off -> "Turn the flashlight off"
            Toggle.Flip -> "Toggle the flashlight"
        }
    }

    data class Volume(val action: VolumeAction, val percent: Int?) : Action {
        override val trustKey get() = "volume:${action.name.lowercase()}"
        override fun describe() = when (action) {
            VolumeAction.Up -> "Turn the volume up"
            VolumeAction.Down -> "Turn the volume down"
            VolumeAction.Mute -> "Mute media"
            VolumeAction.Unmute -> "Unmute media"
            VolumeAction.Max -> "Set the volume to maximum"
            VolumeAction.Set -> "Set the volume to ${percent ?: 50}%"
        }
        override val trustLabel get() = if (action == VolumeAction.Set) "Set the volume to a level" else describe()
    }

    data class Panel(val panel: SettingsPanel) : Action {
        override val trustKey get() = "settings:${panel.name.lowercase()}"
        override fun describe() = "Open ${panelName(panel)}"
    }

    data class Camera(val video: Boolean) : Action {
        override val trustKey get() = if (video) "camera:video" else "camera:photo"
        override fun describe() = if (video) "Open the video camera" else "Open the camera"
    }

    data class LaunchApp(val app: AppEntry) : Action {
        override val trustKey get() = "app:${app.packageName}"
        override fun describe() = "Open ${app.label}"
    }

    data class Alarm(val hour24: Int, val minute: Int, val label: String) : Action {
        override val trustKey get() = "alarm:$hour24:$minute"
        override fun describe() = "Set an alarm for $label"
        override val trustLabel get() = "Set alarms"
    }

    data class Timer(val seconds: Int) : Action {
        override val trustKey get() = "timer:$seconds"
        override fun describe() = "Start a timer for ${ZenoBrain.formatDuration(seconds)}"
        override val trustLabel get() = "Start timers"
    }

    data class Navigate(val destination: String) : Action {
        override val trustKey get() = "navigate:${NameMatcher.normalize(destination).replace(" ", "_")}"
        override fun describe() = "Start directions to $destination"
        override val trustLabel get() = "Start directions"
    }

    data class Search(val query: String) : Action {
        override val trustKey get() = "search:${NameMatcher.normalize(query).replace(" ", "_").take(40)}"
        override fun describe() = "Search the web for $query"
        override val trustLabel get() = "Search the web"
    }

    data class Play(val query: String) : Action {
        override val trustKey get() = "play:${NameMatcher.normalize(query).replace(" ", "_").take(40)}"
        override fun describe() = "Play $query"
        override val trustLabel get() = "Play music and videos"
    }

    /** Contact actions are trusted through learned contacts, so they carry a per-number key. */
    data class CallNumber(val name: String, val number: String) : Action {
        override val trustKey get() = "call:${number.filter { it.isDigit() || it == '+' }}"
        override fun describe() = "Call $name"
    }

    data class MessageNumber(val name: String, val number: String, val body: String?) : Action {
        override val trustKey get() = "message:${number.filter { it.isDigit() || it == '+' }}"
        override fun describe() = "Message $name"
    }

    /** Opens a WhatsApp chat (by number via a wa.me link). Sending still needs a tap on send. */
    data class WhatsAppChat(val name: String, val number: String, val body: String?) : Action {
        override val trustKey get() = "whatsapp:${number.filter { it.isDigit() }}"
        override fun describe() = "Open WhatsApp chat with $name"
    }

    // ---- Phone control: acting on the app in front of the user ----

    /** [risky] taps (send, pay, delete, …) always confirm; [readBack] is what they would send. */
    data class Tap(val label: String, val target: ElementRef, val risky: Boolean = false, val readBack: String? = null) : Action {
        override val trustKey get() = "screen:tap"
        override fun describe() = "Tap “$label”"
        override val trustLabel get() = "Tap things on screen"
        override val alwaysConfirm get() = risky
        override val learnable get() = false
    }

    data class TypeText(val text: String, val replace: Boolean, val field: ElementRef, val fieldLabel: String) : Action {
        override val trustKey get() = "screen:type"
        override fun describe() = if (replace) "Replace the text in $fieldLabel with “$text”" else "Type “$text” in $fieldLabel"
        override val trustLabel get() = "Type into text boxes"
        override val learnable get() = false
    }

    data class ClearText(val field: ElementRef, val fieldLabel: String) : Action {
        override val trustKey get() = "screen:clear"
        override fun describe() = "Clear the text in $fieldLabel"
        override val trustLabel get() = "Clear text boxes"
        override val learnable get() = false
    }

    /**
     * Several taps in order inside one already-open app (e.g. inbox, then chat). Each label is
     * re-found on a fresh snapshot, later visible steps are skipped to, and anything risky stops
     * for a yes. Never guesses: a missing step reports what is actually on screen.
     */
    data class TapSteps(val labels: List<String>, val goal: String) : Action {
        override val trustKey get() = "screen:tapsteps:" +
            labels.joinToString("+") { NameMatcher.normalize(it).replace(" ", "_") }.take(60)
        override fun describe() = "Tap " + labels.joinToString(", then ") { "“$it”" }
        override val trustLabel get() = "Tap things on screen"
        override val learnable get() = false
    }

    /**
     * Opens [app] (null = the app already on screen) and quotes the on-screen answer to
     * [question]. Read-only: it never taps except scrolling to reveal more text.
     */
    data class SeekInApp(val app: AppEntry?, val question: String) : Action {
        override val trustKey get() = "seek:${app?.packageName ?: "here"}:" +
            NameMatcher.normalize(question).replace(" ", "_").take(40)
        override fun describe() = if (app == null) "Find \u201c$question\u201d here" else "Find \u201c$question\u201d in ${app.label}"
        override val trustLabel get() = "Find answers in apps"
    }

    /** Opens an app, then taps [steps] inside it to reach [goal] (e.g. chat inside Reddit). */
    data class OpenInAppSteps(val app: AppEntry, val steps: List<String>, val goal: String) : Action {
        override val trustKey get() = "opensteps:${app.packageName}:" +
            steps.joinToString("+") { NameMatcher.normalize(it).replace(" ", "_") }.take(40)
        override fun describe() = "Open $goal in ${app.label}"
        override val trustLabel get() = "Open things inside apps"
    }

    /** The keyboard's action key. Anything but a search box may send, so [risky] is usually true. */
    data class PressEnter(val key: EditorKey, val field: ElementRef, val fieldLabel: String, val risky: Boolean, val readBack: String?) : Action {
        override val trustKey get() = "screen:enter"
        override fun describe() = "Press ${key.name.lowercase()} in $fieldLabel"
        override val trustLabel get() = "Press enter in search boxes"
        override val alwaysConfirm get() = risky
        override val learnable get() = false
    }

    data class Scroll(val direction: ScrollDirection) : Action {
        override val trustKey get() = "screen:scroll"
        override fun describe() = "Scroll ${direction.name.lowercase()}"
        override val trustLabel get() = "Scroll the screen"
    }

    data class Nav(val nav: GlobalNav) : Action {
        override val trustKey get() = "nav:${nav.name.lowercase()}"
        override fun describe() = when (nav) {
            GlobalNav.Back -> "Go back"
            GlobalNav.Home -> "Go to the home screen"
            GlobalNav.Recents -> "Show recent apps"
            GlobalNav.Notifications -> "Open notifications"
            GlobalNav.QuickSettings -> "Open quick settings"
            GlobalNav.LockScreen -> "Lock the screen"
        }
    }

    data object ReadScreen : Action {
        override val trustKey get() = "screen:read"
        override fun describe() = "Read the screen to you"
    }

    data class ReadChatScreen(val who: String) : Action {
        override val trustKey get() = "screen:readchat"
        override fun describe() = "Read $who's chat"
        override val learnable get() = false
    }

    companion object {
        fun panelName(panel: SettingsPanel) = when (panel) {
            SettingsPanel.WiFi -> "Wi-Fi"
            SettingsPanel.MobileData -> "internet settings"
            SettingsPanel.Bluetooth -> "Bluetooth settings"
            SettingsPanel.Location -> "location settings"
            SettingsPanel.Display -> "display settings"
            SettingsPanel.Airplane -> "airplane mode settings"
            SettingsPanel.Nfc -> "NFC"
            SettingsPanel.Sound -> "volume controls"
            SettingsPanel.Battery -> "battery saver"
            SettingsPanel.Settings -> "Settings"
        }

        fun toJson(action: Action): JSONObject = JSONObject().apply {
            when (action) {
                is Info -> put("type", "info").put("kind", action.kind.name)
                is Flash -> put("type", "flash").put("state", action.state.name)
                is Volume -> put("type", "volume").put("action", action.action.name).put("percent", action.percent ?: -1)
                is Panel -> put("type", "panel").put("panel", action.panel.name)
                is Camera -> put("type", "camera").put("video", action.video)
                is LaunchApp -> put("type", "app").put("label", action.app.label)
                    .put("package", action.app.packageName).put("activity", action.app.activityName)
                is Alarm -> put("type", "alarm").put("hour", action.hour24).put("minute", action.minute).put("label", action.label)
                is Timer -> put("type", "timer").put("seconds", action.seconds)
                is Navigate -> put("type", "navigate").put("destination", action.destination)
                is Search -> put("type", "search").put("query", action.query)
                is Play -> put("type", "play").put("query", action.query)
                is CallNumber -> put("type", "call").put("name", action.name).put("number", action.number)
                is MessageNumber -> put("type", "message").put("name", action.name).put("number", action.number)
                    .put("body", action.body ?: "")
                is WhatsAppChat -> put("type", "whatsapp").put("name", action.name).put("number", action.number)
                    .put("body", action.body ?: "")
                is Scroll -> put("type", "scroll").put("direction", action.direction.name)
                is Nav -> put("type", "nav").put("nav", action.nav.name)
                ReadScreen -> put("type", "read")
                is TapSteps -> throw IllegalArgumentException("Not learnable")
                is SeekInApp -> put("type", "seek")
                    .put("label", action.app?.label ?: "").put("package", action.app?.packageName ?: "")
                    .put("activity", action.app?.activityName ?: "").put("question", action.question)
                is OpenInAppSteps -> {
                    put("type", "opensteps").put("label", action.app.label)
                        .put("package", action.app.packageName).put("activity", action.app.activityName)
                        .put("goal", action.goal)
                    put("steps", JSONArray(action.steps))
                }
                is Tap, is TypeText, is ClearText, is PressEnter, is ReadChatScreen -> throw IllegalArgumentException("Not learnable")
            }
        }

        fun fromJson(o: JSONObject): Action? = try {
            when (o.getString("type")) {
                "info" -> Info(InfoKind.valueOf(o.getString("kind")))
                "flash" -> Flash(Toggle.valueOf(o.getString("state")))
                "volume" -> Volume(VolumeAction.valueOf(o.getString("action")), o.optInt("percent", -1).takeIf { it >= 0 })
                "panel" -> Panel(SettingsPanel.valueOf(o.getString("panel")))
                "camera" -> Camera(o.getBoolean("video"))
                "app" -> LaunchApp(AppEntry(o.getString("label"), o.getString("package"), o.getString("activity")))
                "alarm" -> Alarm(o.getInt("hour"), o.getInt("minute"), o.getString("label"))
                "timer" -> Timer(o.getInt("seconds"))
                "navigate" -> Navigate(o.getString("destination"))
                "search" -> Search(o.getString("query"))
                "play" -> Play(o.getString("query"))
                "call" -> CallNumber(o.getString("name"), o.getString("number"))
                "message" -> MessageNumber(o.getString("name"), o.getString("number"), o.optString("body").ifBlank { null })
                "whatsapp" -> WhatsAppChat(o.getString("name"), o.getString("number"), o.optString("body").ifBlank { null })
                "seek" -> {
                    val pkg = o.optString("package")
                    SeekInApp(
                        if (pkg.isBlank()) null else AppEntry(o.getString("label"), pkg, o.getString("activity")),
                        o.optString("question"),
                    )
                }
                "opensteps" -> {
                    val steps = mutableListOf<String>()
                    val array = o.optJSONArray("steps")
                    if (array != null) for (i in 0 until array.length()) steps += array.optString(i)
                    OpenInAppSteps(
                        AppEntry(o.getString("label"), o.getString("package"), o.getString("activity")),
                        steps,
                        o.optString("goal").ifBlank { "screen" },
                    )
                }
                "scroll" -> Scroll(ScrollDirection.valueOf(o.getString("direction")))
                "nav" -> Nav(GlobalNav.valueOf(o.getString("nav")))
                "read" -> ReadScreen
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
