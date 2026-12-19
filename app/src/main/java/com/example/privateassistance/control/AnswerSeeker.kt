package com.example.privateassistance.control

import com.example.privateassistance.assistant.NameMatcher

/**
 * Finds a quoted on-screen answer to a question like "how much data is left".
 * READ-ONLY and generic: it scores visible texts, never invents numbers, and returns null
 * when nothing looks like an answer. Pure logic, unit-tested.
 */
object AnswerSeeker {

    private val STOP = setOf(
        "how", "much", "many", "long", "what", "whats", "when", "is", "are", "was", "the", "a", "an",
        "my", "me", "your", "in", "on", "of", "to", "tell", "show", "give", "find", "check", "read",
        "say", "go", "open", "app", "for", "it", "its", "that", "this", "do", "does", "any", "please",
        "kindly", "there", "here", "with",
    )
    private val AMOUNT = Regex("\\d[\\d.,]*\\s?(gb|mb|kb|tb|gbps|mbps|%|₹|rs\\.?|days?|hours?|mins?)", RegexOption.IGNORE_CASE)
    private val DIGIT = Regex("\\d")

    private data class CandidateLine(val text: String, val standalone: Boolean)

    /** Content words of the question ("how much data is left" -> {data, left}). */
    fun keywords(question: String): Set<String> =
        NameMatcher.normalize(question).split(' ').filter { it.length >= 2 && it !in STOP }.toSet()

    /** Visible candidate lines: real text, no password or input fields, no endless sentences. */
    fun candidates(snapshot: ScreenSnapshot): List<String> =
        candidateEntries(snapshot).filter { it.standalone }.map { it.text }

    private fun candidateEntries(snapshot: ScreenSnapshot): List<CandidateLine> {
        val seen = HashSet<String>()
        val standalone = ArrayList<String>()
        val out = ArrayList<CandidateLine>()
        for (e in snapshot.elements) {
            if (e.editable || e.password) continue
            val label = snapshot.labelFor(e)?.trim()?.take(160)?.takeIf { useful(it) } ?: continue
            if (NameMatcher.normalize(label) == NameMatcher.normalize(snapshot.appLabel)) continue
            if (seen.add(NameMatcher.normalize(label))) {
                standalone += label
                out += CandidateLine(label, standalone = true)
            }
        }
        // Also pair adjacent label + value nodes (e.g. "Data left" followed by "2.4 GB").
        for (i in 0 until standalone.lastIndex) {
            val a = standalone[i]
            val b = standalone[i + 1]
            if (a.length <= 50 && b.length <= 50 &&
                !DIGIT.containsMatchIn(a) && (AMOUNT.containsMatchIn(b) || DIGIT.containsMatchIn(b))
            ) {
                val combined = "$a: $b"
                if (seen.add(NameMatcher.normalize(combined))) {
                    out += CandidateLine(combined, standalone = false)
                }
            }
        }
        return out
    }

    /**
     * The best on-screen answer, or null. A line must carry a number/unit AND share a
     * keyword with the question, so "2.4 GB left" wins for data questions while non-numeric
     * headings and unrelated timers/prices do not.
     */
    fun bestAnswer(snapshot: ScreenSnapshot, question: String): String? {
        val keys = keywords(question)
        if (keys.isEmpty()) return null
        var best: Pair<String, Int>? = null
        for (entry in candidateEntries(snapshot)) {
            val line = entry.text
            val hasAmount = AMOUNT.containsMatchIn(line)
            val hasDigit = DIGIT.containsMatchIn(line)
            if (!hasAmount && !hasDigit) continue
            val norm = NameMatcher.normalize(line)
            val words = norm.split(' ').toSet()
            val shared = keys.count { it in words || words.any { w -> w.startsWith(it) && it.length >= 4 } }
            if (shared == 0) continue
            var score = shared * 30
            score += if (hasAmount) 50 else 25
            if (line.length <= 80) score += 20
            if (entry.standalone) score += 5
            if (score >= 80 && (best == null || score > best.second)) best = line to score
        }
        return best?.first
    }

    private fun useful(label: String): Boolean =
        label.length >= 2 && label.any { it.isLetterOrDigit() }
}
