package com.example.privateassistance.control

import kotlin.math.abs

/** A rectangle in screen pixels. Plain data so screen logic can be unit-tested off-device. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val area: Long get() = width.toLong().coerceAtLeast(0) * height.toLong().coerceAtLeast(0)

    fun distanceTo(other: Box): Int = abs(centerX - other.centerX) + abs(centerY - other.centerY)
}

/**
 * One visible, meaningful node of another app's window (text, a control, or a container that
 * can be tapped or scrolled). [parent] is the index of the nearest kept ancestor, -1 for roots.
 * Password fields keep [password] = true and never carry any text.
 */
data class ScreenElement(
    val index: Int,
    val parent: Int,
    val depth: Int,
    val className: String,
    val bounds: Box,
    val text: String? = null,
    val description: String? = null,
    val hint: String? = null,
    val viewId: String? = null,
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val focused: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
    val heading: Boolean = false,
    val showingHint: Boolean = false,
) {
    /** What a person would call this element: its text, else its description, else its hint. */
    val label: String?
        get() = (if (showingHint || password) null else text?.takeIf { it.isNotBlank() })
            ?: description?.takeIf { it.isNotBlank() }
            ?: hint?.takeIf { it.isNotBlank() }

    /** What the user has typed into an editable field, ignoring its placeholder. */
    val typedText: String?
        get() = if (!editable || password || showingHint) null else text?.takeIf { it.isNotBlank() && it != hint }

    /** The view id as words ("send_button" -> "send button"), a weak label for unlabelled icons. */
    val idWords: String?
        get() = viewId?.substringAfterLast('/')
            ?.replace(Regex("([a-z])([A-Z])"), "$1 $2")
            ?.replace('_', ' ')
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
}

/**
 * What another app is showing, captured only when the user gives Zeno a command. Elements are in
 * depth-first (roughly reading) order. Kept free of Android types so later planners, including an
 * on-device language model, can reason over [describe].
 */
data class ScreenSnapshot(
    val id: Long,
    val packageName: String,
    val appLabel: String,
    val windowTitle: String?,
    val screenWidth: Int,
    val screenHeight: Int,
    val elements: List<ScreenElement>,
) {
    fun parentOf(e: ScreenElement): ScreenElement? = elements.getOrNull(e.parent)

    fun ancestors(e: ScreenElement): Sequence<ScreenElement> = generateSequence(parentOf(e)) { parentOf(it) }

    fun isInside(e: ScreenElement, ancestor: ScreenElement): Boolean = ancestors(e).any { it.index == ancestor.index }

    /** Elements inside [e]. Depth-first order keeps a subtree contiguous right after its root. */
    fun descendants(e: ScreenElement): List<ScreenElement> {
        val out = mutableListOf<ScreenElement>()
        for (i in e.index + 1 until elements.size) {
            val next = elements[i]
            if (next.depth <= e.depth) break
            out += next
        }
        return out
    }

    /** Where a tap on [e] should go: [e] itself if it reacts to taps, else its nearest clickable ancestor. */
    fun clickTarget(e: ScreenElement): ScreenElement? =
        if (e.clickable || e.editable) e else ancestors(e).firstOrNull { it.clickable }

    /** A tap target's own label, else the first label inside it. */
    fun labelFor(e: ScreenElement): String? =
        e.label ?: descendants(e).firstNotNullOfOrNull { it.label } ?: e.idWords

    /** Changes whenever visible content moves or changes; used to tell whether a scroll did anything. */
    fun signature(): Int = elements.fold(17) { acc, e -> 31 * acc + (e.label?.hashCode() ?: 0) + e.bounds.hashCode() }

    /** Compact one-line-per-element listing for logs and future language-model planners. */
    fun describe(): String = buildString {
        append("app=").append(appLabel)
        windowTitle?.let { append(" title=").append(it) }
        append('\n')
        elements.forEach { e ->
            val flags = listOfNotNull(
                "tap".takeIf { e.clickable },
                "edit".takeIf { e.editable },
                "scroll".takeIf { e.scrollable },
                (if (e.checked) "on" else "off").takeIf { e.checkable },
                "focused".takeIf { e.focused },
                "disabled".takeIf { !e.enabled },
                "password".takeIf { e.password },
            )
            if (e.label == null && flags.isEmpty()) return@forEach
            append("  ".repeat(e.depth.coerceAtMost(8)))
            append('#').append(e.index).append(' ').append(e.className)
            e.label?.let { append(" \"").append(it.take(80)).append('"') }
            e.typedText?.let { append(" value=\"").append(it.take(80)).append('"') }
            if (flags.isNotEmpty()) append(" [").append(flags.joinToString(",")).append(']')
            append('\n')
        }
    }
}

/** Enough to find the same element again on a fresh snapshot, e.g. after the user confirms. */
data class ElementRef(val label: String, val viewId: String?, val className: String, val bounds: Box) {
    companion object {
        fun of(snapshot: ScreenSnapshot, e: ScreenElement) =
            ElementRef(snapshot.labelFor(e).orEmpty(), e.viewId, e.className, e.bounds)
    }
}
