package com.example.privateassistance.assistant

enum class Meridiem { AM, PM }

enum class Toggle { On, Off, Flip }

enum class VolumeAction { Up, Down, Mute, Unmute, Max, Set }

enum class SettingsPanel { WiFi, Bluetooth, MobileData, Location, Display, Airplane, Nfc, Sound, Battery, Settings }

/** Which way to move through content: [Down] reveals what is below, [Right] what is to the right. */
enum class ScrollDirection { Up, Down, Left, Right }

enum class GlobalNav { Back, Home, Recents, Notifications, QuickSettings, LockScreen }

enum class EditorKey { Enter, Search, Send, Go, Done, Next }

/** Which app a message/chat should go through. Sms = phone SMS app, WhatsApp = WhatsApp/WhatsApp Business. */
enum class MessageVia { Sms, WhatsApp }

sealed interface Command {
    /** [hour] is as spoken (1..12 with [meridiem], or 0..23); null when no usable time was heard. */
    data class SetAlarm(val hour: Int?, val minute: Int, val meridiem: Meridiem?) : Command
    /** [seconds] is null when no duration was heard. */
    data class SetTimer(val seconds: Int?) : Command
    data class OpenApp(val name: String) : Command
    data class Call(val target: String) : Command
    data class Message(val target: String, val body: String?, val via: MessageVia = MessageVia.Sms) : Command
    /** Open [app] (null = use the app already open) and quote the on-screen answer to [question]. */
    data class Seek(val app: String?, val question: String) : Command
    /** Read messages aloud: [target] null = ask or read new ones; [unreadOnly] = only unread/new. */
    data class ReadMessages(val target: String? = null, val unreadOnly: Boolean = false, val via: MessageVia? = null) : Command
    data class Flashlight(val state: Toggle) : Command
    data class Volume(val action: VolumeAction, val percent: Int? = null) : Command
    data class OpenSettings(val panel: SettingsPanel) : Command
    data class Navigate(val destination: String) : Command
    data class WebSearch(val query: String) : Command
    data class PlayMedia(val query: String) : Command
    data object TakePhoto : Command
    data object RecordVideo : Command
    data object TellTime : Command
    data object TellDate : Command
    data object TellBattery : Command
    data object Help : Command

    /** [ordinal] is 0-based in reading order; -1 means the last one. */
    data class Tap(val label: String, val ordinal: Int? = null) : Command
    /** [text] keeps the user's original casing. [field] names the box when the user said which. */
    data class TypeText(val text: String, val replace: Boolean = false, val field: String? = null) : Command
    data object ClearText : Command
    data class PressKey(val key: EditorKey) : Command
    data class Scroll(val direction: ScrollDirection) : Command
    data class Global(val nav: GlobalNav) : Command
    data object ReadScreen : Command
    data object Stop : Command
    data object Sleep : Command
    data class OpenInApp(val appName: String, val innerLabel: String) : Command
    data class Unknown(val text: String) : Command
}

/** Answers to a pending question ("Is this Mom?" / "Which one?"). */
sealed interface Answer {
    data object Yes : Answer
    data object No : Answer
    data class Pick(val index: Int) : Answer
    data class Other(val text: String) : Answer
}
