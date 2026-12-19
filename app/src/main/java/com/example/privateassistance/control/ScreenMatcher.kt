package com.example.privateassistance.control

import com.example.privateassistance.assistant.NameMatcher

sealed interface ScreenMatch {
    data class Found(val element: ScreenElement) : ScreenMatch
    /** Several equally good targets; [details] says where each one is so the user can pick. */
    data class Ambiguous(val options: List<ScreenElement>, val details: List<String?>) : ScreenMatch
    /** An ordinal was asked for ("the third reply") but only [count] matches are visible. */
    data class OutOfRange(val count: Int) : ScreenMatch
    /** Nothing matched; [visible] lists what can be tapped instead, so Zeno never guesses. */
    data class NotFound(val visible: List<String>) : ScreenMatch
}

/** Finds what the user means by a spoken label on a [ScreenSnapshot]. Never guesses below [MIN_SCORE]. */
object ScreenMatcher {

    const val MIN_SCORE = 60
    private const val TIE_MARGIN = 5
    private const val ROW_PX = 24

    /** Words that mean "an item in the list" rather than a label ("tap the first result"). */
    private val GENERIC_ITEMS = setOf(
        "result", "search result", "item", "option", "entry", "one", "link", "suggestion", "video", "post",
        "chat", "conversation", "song", "track", "contact", "message", "email", "mail", "photo", "image",
        "picture", "thumbnail", "card", "row", "article", "story", "product", "app",
    )

    private data class Candidate(val target: ScreenElement, val score: Int)

    fun find(snapshot: ScreenSnapshot, spoken: String, ordinal: Int? = null, allowGenericFallback: Boolean = true): ScreenMatch {
        val query = NameMatcher.normalize(spoken)
        val candidates = candidates(snapshot, query)
        val best = candidates.maxOfOrNull { it.score } ?: 0
        val generic = query in GENERIC_ITEMS || query.removeSuffix("s") in GENERIC_ITEMS
        // Multi-step plans pass false: a step must match something real, never "the first list item".
        if (allowGenericFallback && generic && (best < MIN_SCORE || (ordinal != null && best < 85))) {
            return pickListItem(snapshot, ordinal ?: 0)
        }
        if (candidates.isEmpty()) return ScreenMatch.NotFound(tappableLabels(snapshot))

        if (ordinal != null) {
            val pool = candidates.filter { it.score >= maxOf(MIN_SCORE, best - 10) }.map { it.target }.sortedWith(readingOrder)
            val index = if (ordinal < 0) pool.lastIndex else ordinal
            return pool.getOrNull(index)?.let { ScreenMatch.Found(it) } ?: ScreenMatch.OutOfRange(pool.size)
        }
        val top = candidates.filter { it.score >= best - TIE_MARGIN }.map { it.target }.sortedWith(readingOrder)
        if (top.size == 1) return ScreenMatch.Found(top.single())
        val options = top.take(4)
        return ScreenMatch.Ambiguous(options, options.map { describePlace(snapshot, it) })
    }

    /** Best editable field for a spoken name ("search", "message"), or null. */
    fun findField(snapshot: ScreenSnapshot, spoken: String): ScreenElement? {
        val query = NameMatcher.normalize(spoken)
        return snapshot.elements.filter { it.editable }
            .map { f -> f to listOf(f.hint, f.description, f.label, f.idWords).maxOf { score(query, it) } }
            .filter { it.second >= MIN_SCORE }
            .maxByOrNull { it.second }?.first
    }

    /** The same element on a fresh snapshot, matched by label and view id, nearest to where it was. */
    fun locate(snapshot: ScreenSnapshot, ref: ElementRef): ScreenElement? {
        val label = NameMatcher.normalize(ref.label)
        if (label.isEmpty() && ref.viewId == null) return null
        val sameLabel = snapshot.elements.filter {
            NameMatcher.normalize(snapshot.labelFor(it).orEmpty()) == label && (ref.viewId == null || it.viewId == ref.viewId)
        }
        val pool = sameLabel.filter { it.className == ref.className }.ifEmpty { sameLabel }
            .ifEmpty {
                if (ref.viewId != null) {
                    snapshot.elements.filter { el ->
                        el.viewId == ref.viewId && (
                            label.isEmpty() ||
                                snapshot.labelFor(el).isNullOrBlank() ||
                                score(label, snapshot.labelFor(el)) >= MIN_SCORE
                            )
                    }
                } else {
                    emptyList()
                }
            }
        return pool.minByOrNull { it.bounds.distanceTo(ref.bounds) }
    }

    fun isSearchField(snapshot: ScreenSnapshot, field: ScreenElement): Boolean {
        val words = listOfNotNull(field.hint, field.description, field.idWords, field.className, snapshot.parentOf(field)?.className)
            .joinToString(" ").lowercase()
        return Regex("search|find|query|omnibox|url|address").containsMatchIn(words)
    }

    /** Up to [limit] distinct labels of things that can be tapped, in reading order. */
    fun tappableLabels(snapshot: ScreenSnapshot, limit: Int = 6): List<String> =
        snapshot.elements.filter { it.clickable && it.enabled }
            .sortedWith(readingOrder)
            .mapNotNull { snapshot.labelFor(it)?.trim()?.takeIf { l -> l.length in 2..40 } }
            .distinctBy { NameMatcher.normalize(it) }
            .take(limit)

    /**
     * Nearby text that tells two identical buttons apart ("Reply" under "Mom: see you soon"): the
     * closest label before it in reading order, else the first one after it, within a few levels up.
     */
    fun context(snapshot: ScreenSnapshot, target: ScreenElement): String? {
        val own = clean(snapshot.labelFor(target).orEmpty())
        val scope = snapshot.ancestors(target).take(3).lastOrNull() ?: return null
        val inside = snapshot.descendants(target).map { it.index }.toSet() + target.index
        fun usable(e: ScreenElement) = e.index !in inside && !e.editable && e.label?.let { clean(it) != own } == true
        val before = (target.index - 1 downTo scope.index + 1).asSequence().map { snapshot.elements[it] }.firstOrNull(::usable)
        val found = before ?: snapshot.descendants(scope).firstOrNull { it.index > target.index && usable(it) }
        return found?.label?.trim()?.take(60)
    }

    /** Normalised for comparison; "&" is said as "and". */
    private fun clean(text: String): String = NameMatcher.normalize(text.replace("&", " and "))

    internal fun score(query: String, candidate: String?): Int {
        if (candidate.isNullOrBlank()) return 0
        val s = clean(query)
        val c = clean(candidate)
        if (s.isEmpty() || c.isEmpty()) return 0
        if (s == c) return 100
        val compactS = s.replace(" ", "")
        val compactC = c.replace(" ", "")
        if (compactS == compactC) return 98
        val sTokens = s.split(' ')
        val cTokens = c.split(' ')
        val base = when {
            " $c ".contains(" $s ") && c.startsWith(s) -> 90
            " $c ".contains(" $s ") -> 85
            sTokens.all { it in cTokens } -> 80
            compactS.length >= 4 && compactC.contains(compactS) -> 72
            else -> NameMatcher.score(s, c).let { if (it >= 85) 75 else it }
        }
        // A word inside a long sentence is a weak match compared to a short button label.
        return if (cTokens.size > sTokens.size + 4) minOf(base, 70) else base
    }

    private fun candidates(snapshot: ScreenSnapshot, query: String): List<Candidate> {
        if (query.isEmpty()) return emptyList()
        val byTarget = LinkedHashMap<Int, Candidate>()
        for (e in snapshot.elements) {
            if (e.password && e.label == null) continue
            val s = maxOf(
                score(query, if (e.showingHint) null else e.text),
                score(query, e.description),
                score(query, e.hint) - 5,
                score(query, e.idWords) - 15,
            )
            if (s < MIN_SCORE) continue
            val target = snapshot.clickTarget(e) ?: e
            val prev = byTarget[target.index]
            if (prev == null || prev.score < s) byTarget[target.index] = Candidate(target, s)
        }
        var list = byTarget.values.toList()
        // Prefer things that react to taps, unless the only good match is plain text.
        val best = list.maxOfOrNull { it.score } ?: return emptyList()
        val actionable = list.filter { it.target.clickable || it.target.editable }
        if (actionable.isNotEmpty() && actionable.maxOf { it.score } >= best - 10) list = actionable
        // A card containing a matching button is the same match; keep the most specific one.
        return list.filter { outer -> list.none { inner -> inner !== outer && snapshot.isInside(inner.target, outer.target) } }
    }

    private fun pickListItem(snapshot: ScreenSnapshot, ordinal: Int): ScreenMatch {
        val list = snapshot.elements.filter { it.scrollable }.maxByOrNull { it.bounds.area }
        val items = snapshot.elements
            .filter { it.clickable && it.enabled && snapshot.labelFor(it) != null }
            .filter { item -> list == null || snapshot.isInside(item, list) }
            .filter { item -> list == null || snapshot.ancestors(item).takeWhile { it.index != list.index }.none { it.clickable } }
            .filter { item -> list != null || item.bounds.top > snapshot.screenHeight / 8 }
            .sortedWith(readingOrder)
        if (items.isEmpty()) return ScreenMatch.NotFound(tappableLabels(snapshot))
        val index = if (ordinal < 0) items.lastIndex else ordinal
        return items.getOrNull(index)?.let { ScreenMatch.Found(it) } ?: ScreenMatch.OutOfRange(items.size)
    }

    private fun describePlace(snapshot: ScreenSnapshot, e: ScreenElement): String {
        val y = e.bounds.centerY.toFloat() / snapshot.screenHeight.coerceAtLeast(1)
        val place = when {
            y < 0.33f -> "near the top"
            y > 0.66f -> "near the bottom"
            else -> "in the middle"
        }
        return listOfNotNull(context(snapshot, e), place).joinToString(" · ")
    }

    val readingOrder: Comparator<ScreenElement> =
        compareBy<ScreenElement>({ it.bounds.top / ROW_PX }, { it.bounds.left })
}
