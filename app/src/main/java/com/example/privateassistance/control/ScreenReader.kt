package com.example.privateassistance.control

import com.example.privateassistance.assistant.NameMatcher

data class ScreenSummary(val reply: String, val speech: String)

/** Turns a snapshot into a short spoken summary: where you are and the main things visible. */
object ScreenReader {

    private const val SPOKEN_ITEMS = 6
    private const val SHOWN_ITEMS = 14

    fun summarize(snapshot: ScreenSnapshot): ScreenSummary {
        val place = place(snapshot)
        val names = setOfNotNull(snapshot.appLabel, snapshot.windowTitle).map { NameMatcher.normalize(it) }
        val items = items(snapshot).filterNot { NameMatcher.normalize(it) in names }
        if (items.isEmpty()) {
            val text = "$place doesn't share what's on screen with me. It may be a game, video or camera view."
            return ScreenSummary(text, text)
        }
        val shown = items.take(SHOWN_ITEMS)
        val moreShown = items.size - shown.size
        val reply = "$place: " + shown.joinToString(" · ") + if (moreShown > 0) " · +$moreShown more" else ""
        val spoken = items.take(SPOKEN_ITEMS)
        val moreSpoken = items.size - spoken.size
        val list = when {
            moreSpoken > 0 -> spoken.joinToString(", ") + ", and $moreSpoken more"
            spoken.size == 1 -> spoken.single()
            else -> spoken.dropLast(1).joinToString(", ") + " and " + spoken.last()
        }
        return ScreenSummary(reply, speakable("You're in $place. I can see $list."))
    }

    /** Distinct visible items in reading order; a tappable row counts once, by its first label. */
    fun items(snapshot: ScreenSnapshot): List<String> {
        val seenGroups = HashSet<Int>()
        val seenLabels = HashSet<String>()
        val out = mutableListOf<String>()
        for (e in snapshot.elements) {
            if (e.password) {
                if (seenLabels.add("password field")) out += "password field"
                continue
            }
            val item = if (e.editable) {
                val name = e.hint ?: e.description ?: "text box"
                e.typedText?.let { "$name box with “${it.take(40)}”" } ?: "$name box"
            } else {
                val group = snapshot.clickTarget(e)
                if (group != null && group.index in seenGroups) continue
                val label = e.label?.trim()?.takeIf { useful(it) } ?: continue
                // Apps often repeat a description's words as plain text ("Charging, 94%" then "94 %" and "Charging").
                if (group == null && seenLabels.any { containsWords(it, NameMatcher.normalize(label)) }) continue
                group?.let { seenGroups += it.index }
                label.take(60) + stateOf(snapshot, group ?: e)
            }
            if (seenLabels.add(NameMatcher.normalize(item))) out += item
        }
        return out
    }

    /** What an irreversible tap on [target] would send: the typed text in the nearest field, if any. */
    fun readBack(snapshot: ScreenSnapshot, target: ScreenElement): String? {
        val fields = snapshot.elements.filter { it.typedText != null }
        val field = fields.firstOrNull { it.focused } ?: fields.minByOrNull { kotlin.math.abs(it.bounds.centerY - target.bounds.centerY) }
        return field?.typedText?.take(300)
    }

    fun place(snapshot: ScreenSnapshot): String {
        val title = snapshot.windowTitle?.trim()?.takeIf { it.isNotEmpty() && !it.equals(snapshot.appLabel, ignoreCase = true) }
        return if (title != null && title.length <= 30) "${snapshot.appLabel}, $title" else snapshot.appLabel
    }

    fun speakable(text: String): String = text.replace("&", " and ").replace("·", ",").replace(Regex("\\s+"), " ")

    private fun stateOf(snapshot: ScreenSnapshot, group: ScreenElement): String {
        val toggle = (listOf(group) + snapshot.descendants(group)).firstOrNull { it.checkable } ?: return ""
        return if (toggle.checked) ", on" else ", off"
    }

    private fun containsWords(text: String, words: String): Boolean =
        words.isNotEmpty() && " $text ".contains(" $words ")

    private fun useful(label: String): Boolean = label.length >= 2 && label.any { it.isLetterOrDigit() }
}
