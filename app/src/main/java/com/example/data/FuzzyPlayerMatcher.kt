package com.example.data

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.min

/**
 * Normalizes player names (stripping diacritics, punctuation, casing) and accepts
 * seamless minor typos via Levenshtein distance before falling back to AI judging.
 */
object FuzzyPlayerMatcher {

    fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input.trim(), Normalizer.Form.NFD)
        val withoutAccents = decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return withoutAccents
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Checks if [rawGuess] matches [player] directly or with minor spelling typos.
     * Returns null when uncertain so the caller can invoke the Gemini AI judge
     * (e.g., phonetic speech transcripts, nicknames, partial transliterations).
     */
    fun quickCheck(rawGuess: String, player: MysteryPlayer): GuessEvaluation? {
        val guess = normalize(rawGuess)
        if (guess.isBlank()) return GuessEvaluation(isCorrect = false, feedback = "Enter a player name.")

        val candidates = buildCandidates(player)

        // 1. Exact normalized match on full name or known alias/surname
        if (candidates.exactMatches.contains(guess)) {
            val isExactFull = guess == normalize(player.fullName)
            return GuessEvaluation(
                isCorrect = true,
                acceptedTypo = !isExactFull && rawGuess.trim().lowercase() != player.fullName.lowercase(),
                feedback = "Spot on!"
            )
        }

        // 2. Seamless typo tolerance via Levenshtein distance on full names & aliases
        for (candidate in candidates.allFuzzyTargets) {
            if (candidate.length < 4) continue
            val distance = levenshtein(guess, candidate)
            val maxAllowed = allowedDistance(candidate.length)
            if (distance <= maxAllowed) {
                return GuessEvaluation(
                    isCorrect = true,
                    acceptedTypo = distance > 0,
                    feedback = if (distance > 0) "Close enough — typo accepted!" else "Spot on!"
                )
            }
        }

        // 3. Multi-word token check (e.g. "k mbappe", "l messi", "c ronaldo", or swapped order)
        val guessTokens = guess.split(" ").filter { it.isNotBlank() }
        val fullTokens = normalize(player.fullName).split(" ").filter { it.isNotBlank() }
        if (guessTokens.size >= 2 && fullTokens.size >= 2) {
            val lastGuess = guessTokens.last()
            val lastFull = fullTokens.last()
            val lastMatch = levenshtein(lastGuess, lastFull) <= allowedDistance(lastFull.length)
            val firstMatch = guessTokens.first().first() == fullTokens.first().first()
            if (lastMatch && firstMatch && abs(guessTokens.size - fullTokens.size) <= 1) {
                return GuessEvaluation(
                    isCorrect = true,
                    acceptedTypo = guess != normalize(player.fullName),
                    feedback = "Accepted!"
                )
            }
        }

        // 4. Ambiguous / phonetic / nickname — defer to AI judge
        return null
    }

    private data class CandidateSet(
        val exactMatches: Set<String>,
        val allFuzzyTargets: Set<String>
    )

    private fun buildCandidates(player: MysteryPlayer): CandidateSet {
        val exact = mutableSetOf<String>()
        val fuzzy = mutableSetOf<String>()

        val full = normalize(player.fullName)
        if (full.isNotBlank()) {
            exact.add(full)
            fuzzy.add(full)
            val parts = full.split(" ").filter { it.isNotBlank() }
            if (parts.isNotEmpty()) {
                val surname = parts.last()
                if (surname.length >= 4) {
                    exact.add(surname)
                    fuzzy.add(surname)
                }
                if (parts.size >= 2) {
                    // Handle double surnames like "De Bruyne", "Van Dijk", "Di Maria"
                    val lastTwo = parts.takeLast(2).joinToString(" ")
                    if (lastTwo.length >= 6) {
                        exact.add(lastTwo)
                        fuzzy.add(lastTwo)
                    }
                }
            }
        }

        for (alias in player.aliases) {
            val normAlias = normalize(alias)
            if (normAlias.length >= 2) {
                exact.add(normAlias)
                if (normAlias.length >= 4) {
                    fuzzy.add(normAlias)
                }
            }
        }

        return CandidateSet(exact, fuzzy)
    }

    private fun allowedDistance(targetLength: Int): Int = when {
        targetLength <= 4 -> 1
        targetLength <= 7 -> 1
        targetLength <= 11 -> 2
        else -> 3
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)

        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    fun normalizedSimilarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        return 1.0 - (levenshtein(a, b).toDouble() / maxLen.toDouble())
    }
}
