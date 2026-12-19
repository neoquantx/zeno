package com.example.privateassistance.control

import com.example.privateassistance.assistant.NameMatcher

/**
 * Reads the messages visible in an open chat screen. Pure snapshot logic, unit-testable.
 * WhatsApp shows no sender tags in accessibility nodes, so this returns message texts in
 * reading order without guessing who sent which; callers say so honestly.
 */
object ChatReader {

    /** Chrome that is never a message, matched case-insensitively on the whole label. */
    private val CHROME = setOf(
        "back", "search", "call", "video call", "voice call", "more options", "more",
        "attach", "camera", "emoji", "stickers", "gif", "mic", "send", "message",
        "type a message", "online", "last seen", "today", "yesterday",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    )
    private val TIME_ONLY = Regex("^\\d{1,2}:\\d{2}(\\s?(am|pm))?$", RegexOption.IGNORE_CASE)
    private val DATE_ONLY = Regex("^\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}$")
    private val UNREAD_BANNER = Regex("^\\d+ unread messages?$")

    /** Visible message-like texts in reading order, oldest first, capped at [limit]. */
    fun extractMessages(snapshot: ScreenSnapshot, limit: Int = 30): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        val headerCut = (snapshot.screenHeight * 0.10).toInt()
        for (e in snapshot.elements) {
            if (e.editable || e.password) continue
            if (e.bounds.top < headerCut) continue
            val label = snapshot.labelFor(e)?.trim()?.take(400)?.takeIf { useful(it) } ?: continue
            if (TIME_ONLY.matches(label) || DATE_ONLY.matches(label)) continue
            val norm = NameMatcher.normalize(label)
            if (norm in CHROME || UNREAD_BANNER.matches(norm)) continue
            if (norm.contains("end to end encrypted")) continue
            if (snapshot.appLabel.isNotBlank() && norm == NameMatcher.normalize(snapshot.appLabel)) continue
            if (!seen.add(norm)) continue
            out += label
        }
        return out.takeLast(limit.coerceIn(1, 100))
    }

    fun summarize(who: String, messages: List<String>, spoken: Int = 3): ScreenSummary {
        val shown = messages.takeLast(8)
        val reply = "Latest messages from $who: " + shown.joinToString(" · ")
        val say = messages.takeLast(spoken.coerceIn(1, 5))
        val list = when {
            say.size == 1 -> say.single()
            else -> say.dropLast(1).joinToString(", ") + " and " + say.last()
        }
        return ScreenSummary(reply, ScreenReader.speakable("Latest from $who: $list."))
    }

    private fun useful(label: String): Boolean =
        label.length >= 2 && label.any { it.isLetterOrDigit() } && label.length <= 400
}
