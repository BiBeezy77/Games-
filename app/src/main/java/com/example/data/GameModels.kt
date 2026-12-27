package com.example.data

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable

enum class Difficulty(
    val label: String,
    val subtitle: String,
    val basePoints: Int
) {
    ROOKIE(
        label = "ROOKIE",
        subtitle = "Global icons & stars",
        basePoints = 100
    ),
    PRO(
        label = "PRO",
        subtitle = "Top-5 league standouts",
        basePoints = 200
    ),
    LEGEND(
        label = "LEGEND",
        subtitle = "Cult heroes & deep cuts",
        basePoints = 350
    )
}

enum class GameMode {
    FIFTEEN_QUESTIONS,
    CAREER_PATH
}

enum class ScreenRoute {
    HOME,
    FIFTEEN_QUESTIONS,
    CAREER_PATH
}

enum class YesNoAnswer {
    YES,
    NO
}

@Immutable
data class QuestionEntry(
    val number: Int,
    val question: String,
    val answer: YesNoAnswer? = null,
    val isPending: Boolean = false
)

@Immutable
data class MysteryPlayer(
    val fullName: String,
    val aliases: List<String>,
    val nationality: String,
    val position: String,
    val currentOrNotableClub: String,
    val era: String,
    val funFact: String,
    val imageUrl: String? = null,
    val fallbackImageUrl: String? = null,
    val imageUrls: List<String> = emptyList(),
    val wikiUrl: String? = null,
    val wikiFactCard: String = "",
    val isWikiVerified: Boolean = false,
    val verifiedSourceLabel: String = ""
)

@Immutable
data class ClubStep(
    val order: Int,
    val clubName: String,
    val years: String,
    val country: String,
    val isLoan: Boolean
)

@Immutable
data class CareerChallenge(
    val player: MysteryPlayer,
    val clubs: List<ClubStep>,
    val positionHint: String,
    val nationalityHint: String,
    val trophyHint: String
)

@Immutable
data class WikiPlayerProfile(
    val pageTitle: String,
    val summary: String,
    val imageUrl: String?,
    val fallbackImageUrl: String?,
    val imageUrls: List<String> = emptyList(),
    val pageUrl: String,
    val infoboxFactCard: String,
    val currentClub: String?,
    val position: String?,
    val era: String?,
    val verifiedClubs: List<ClubStep>,
    val sourceLabel: String = "",
    val isRetired: Boolean = false,
    val lastClub: String? = null
)

@Immutable
data class GuessEvaluation(
    val isCorrect: Boolean,
    val acceptedTypo: Boolean = false,
    val feedback: String = ""
)

@Immutable
data class RoundResult(
    val isWin: Boolean,
    val player: MysteryPlayer,
    val userGuess: String,
    val pointsEarned: Int,
    val acceptedTypo: Boolean,
    val summaryText: String
)

@Immutable
data class PlayerStats(
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val totalWins: Int = 0,
    val totalPoints: Int = 0
)

@Immutable
data class FifteenQuestionsState(
    val difficulty: Difficulty = Difficulty.ROOKIE,
    val isInitializing: Boolean = false,
    val isAsking: Boolean = false,
    val isCheckingGuess: Boolean = false,
    val player: MysteryPlayer? = null,
    val portraitBitmap: Bitmap? = null,
    val isPortraitLoading: Boolean = false,
    val questions: List<QuestionEntry> = emptyList(),
    val questionInput: String = "",
    val guessInput: String = "",
    val isGuessPhaseLocked: Boolean = false,
    val isManualGuessOpen: Boolean = false,
    val isVoiceListening: Boolean = false,
    val voiceStatusMessage: String? = null,
    val errorMessage: String? = null,
    val result: RoundResult? = null
) {
    val maxQuestions: Int get() = 15
    val questionsUsed: Int get() = questions.count { !it.isPending && it.answer != null }
    val questionsRemaining: Int get() = (maxQuestions - questionsUsed).coerceAtLeast(0)
    val inGuessMode: Boolean get() = isGuessPhaseLocked || isManualGuessOpen
}

@Immutable
data class CareerPathState(
    val difficulty: Difficulty = Difficulty.ROOKIE,
    val isInitializing: Boolean = false,
    val isCheckingGuess: Boolean = false,
    val challenge: CareerChallenge? = null,
    val portraitBitmap: Bitmap? = null,
    val isPortraitLoading: Boolean = false,
    val revealedClubsCount: Int = 1,
    val revealedHints: Set<Int> = emptySet(),
    val guessInput: String = "",
    val wrongGuesses: List<String> = emptyList(),
    val maxLives: Int = 3,
    val isVoiceListening: Boolean = false,
    val voiceStatusMessage: String? = null,
    val errorMessage: String? = null,
    val result: RoundResult? = null
) {
    val livesRemaining: Int get() = (maxLives - wrongGuesses.size).coerceAtLeast(0)
    val totalClubs: Int get() = challenge?.clubs?.size ?: 0
    val canRevealMoreClubs: Boolean get() = revealedClubsCount < totalClubs
}
