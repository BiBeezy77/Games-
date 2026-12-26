package com.example

import com.example.data.FuzzyPlayerMatcher
import com.example.data.MysteryPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyPlayerMatcherTest {

    private val mbappe = MysteryPlayer(
        fullName = "Kylian Mbappé",
        aliases = listOf("Mbappe", "Kyky"),
        nationality = "France",
        position = "Forward",
        currentOrNotableClub = "Real Madrid",
        era = "Active",
        funFact = "Scored a hat-trick in the 2022 World Cup final."
    )

    private val haaland = MysteryPlayer(
        fullName = "Erling Haaland",
        aliases = listOf("Haaland"),
        nationality = "Norway",
        position = "Forward",
        currentOrNotableClub = "Manchester City",
        era = "Active",
        funFact = "Broke the single-season Premier League scoring record."
    )

    private val lewandowski = MysteryPlayer(
        fullName = "Robert Lewandowski",
        aliases = listOf("Lewy", "Lewandowski"),
        nationality = "Poland",
        position = "Forward",
        currentOrNotableClub = "Barcelona",
        era = "Active",
        funFact = "Scored five goals in nine minutes."
    )

    @Test
    fun acceptsExactAndMissingAccents() {
        val r1 = FuzzyPlayerMatcher.quickCheck("Kylian Mbappe", mbappe)
        assertTrue(r1?.isCorrect == true)

        val r2 = FuzzyPlayerMatcher.quickCheck("mbappé", mbappe)
        assertTrue(r2?.isCorrect == true)
    }

    @Test
    fun acceptsMinorTyposSeamlessly() {
        val typo1 = FuzzyPlayerMatcher.quickCheck("Mbape", mbappe)
        assertTrue(typo1?.isCorrect == true)
        assertTrue(typo1?.acceptedTypo == true)

        val typo2 = FuzzyPlayerMatcher.quickCheck("Erling Halland", haaland)
        assertTrue(typo2?.isCorrect == true)
        assertTrue(typo2?.acceptedTypo == true)

        val typo3 = FuzzyPlayerMatcher.quickCheck("Lewandoski", lewandowski)
        assertTrue(typo3?.isCorrect == true)
        assertTrue(typo3?.acceptedTypo == true)

        val initialMatch = FuzzyPlayerMatcher.quickCheck("K Mbape", mbappe)
        assertTrue(initialMatch?.isCorrect == true)
    }

    @Test
    fun defersDifferentPlayersToAiJudge() {
        val wrong = FuzzyPlayerMatcher.quickCheck("Lionel Messi", mbappe)
        assertNull(wrong)
    }

    @Test
    fun normalizesDiacriticsAndPunctuation() {
        assertEquals("kylian mbappe", FuzzyPlayerMatcher.normalize("  Kylian  Mbappé!! "))
    }
}
