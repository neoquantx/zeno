package com.example.privateassistance.assistant

import kotlin.math.max

/** Scores how well a spoken name matches a stored name. 0 means no match; higher is better. */
object NameMatcher {

    const val MIN_SCORE = 60

    private val FAMILY_SYNONYMS = listOf(
        setOf("mom", "mum", "mommy", "mummy", "mother", "maa", "ma", "aai", "amma", "ammi", "mumma"),
        setOf("dad", "daddy", "papa", "pappa", "father", "baba", "pitaji", "abba", "appa"),
        setOf("brother", "bro", "bhai", "bhaiya", "dada"),
        setOf("sister", "sis", "didi", "behen", "tai"),
        setOf("grandma", "granny", "nani", "dadi", "aaji"),
        setOf("grandpa", "nana", "dadaji", "dada ji", "aajoba", "ajoba"),
        setOf("wife", "wifey", "biwi"),
        setOf("husband", "hubby", "pati"),
    )

    fun normalize(name: String): String = name.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun score(spoken: String, candidate: String): Int {
        val s = normalize(spoken).removePrefix("my ").trim()
        val c = normalize(candidate)
        if (s.isEmpty() || c.isEmpty()) return 0
        if (s == c) return 100
        val sTokens = s.split(' ')
        val cTokens = c.split(' ')
        if (sTokens.size == 1 && cTokens.first() == s) return 90
        if (sTokens.all { it in cTokens }) return 85
        if (sTokens.size == 1 && synonymsOf(s).any { syn -> syn in cTokens || syn == c }) return 75
        if (sTokens.all { st -> st.length >= 3 && cTokens.any { it.startsWith(st) } }) return 70
        val wholeSimilarity = similarity(s, c)
        if (wholeSimilarity >= 0.85) return 65
        if (sTokens.size == 1 && cTokens.any { similarity(s, it) >= 0.8 }) return 60
        return 0
    }

    private fun synonymsOf(word: String): Set<String> =
        FAMILY_SYNONYMS.firstOrNull { word in it }?.minus(word).orEmpty()

    internal fun similarity(a: String, b: String): Double {
        val longest = max(a.length, b.length)
        if (longest == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / longest
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.length]
    }
}
