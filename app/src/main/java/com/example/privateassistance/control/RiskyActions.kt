package com.example.privateassistance.control

import com.example.privateassistance.assistant.NameMatcher

/**
 * Taps that can't be taken back. Zeno always says exactly what will happen and waits for a spoken
 * yes before these, every time, even after the user has trusted tapping in general.
 */
object RiskyActions {

    private val WORDS = setOf(
        "send", "post", "publish", "share", "tweet", "retweet", "repost", "upload", "forward",
        "install", "uninstall", "update", "buy", "purchase", "pay", "payment", "order", "checkout",
        "book", "donate", "transfer", "subscribe", "unsubscribe", "delete", "remove", "erase", "wipe",
        "reset", "format", "submit", "confirm", "logout", "signout", "deactivate", "block", "report",
        "archive", "call", "dial", "accept", "allow", "leave", "discard", "unfollow", "trash",
    )

    private val PHRASES = listOf(
        "sign out", "log out", "check out", "place order", "clear data", "clear storage", "clear all",
        "factory reset", "exit group", "video call", "voice call", "move to bin", "mark as spam",
    )

    /** Verbs that "send" something the user wrote, so Zeno reads the text back before tapping. */
    private val SENDING = listOf("send", "post", "publish", "share", "tweet", "reply", "forward", "upload", "submit", "comment")

    fun isRisky(vararg labels: String?): Boolean = labels.any { riskyWord(it) != null }

    /** The risky word or phrase in [label], if any ("Send message" -> "send"). */
    fun riskyWord(label: String?): String? {
        val text = words(label) ?: return null
        PHRASES.firstOrNull { " $text ".contains(" $it ") }?.let { return it }
        return text.split(' ').firstOrNull { it in WORDS }
    }

    /** "send" for Send/Post-like buttons, so the confirmation can say "This will send: ...". */
    fun sendingVerb(vararg labels: String?): String? = labels.firstNotNullOfOrNull { label ->
        words(label)?.split(' ')?.firstOrNull { it in SENDING }
    }

    private fun words(label: String?): String? {
        if (label.isNullOrBlank()) return null
        val spaced = label.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace('_', ' ')
        return NameMatcher.normalize(spaced).takeIf { it.isNotEmpty() }
    }
}
