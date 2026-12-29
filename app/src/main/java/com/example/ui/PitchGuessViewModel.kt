package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CareerPathState
import com.example.data.ClubStep
import com.example.data.Difficulty
import com.example.data.FifteenQuestionsState
import com.example.data.FootballAiRepository
import com.example.data.FuzzyPlayerMatcher
import com.example.data.GameMode
import com.example.data.GameSound
import com.example.data.GameSoundManager
import com.example.data.GuessEvaluation
import com.example.data.MysteryPlayer
import com.example.data.PlayerImagePreloader
import com.example.data.PlayerStats
import com.example.data.QuestionEntry
import com.example.data.RoundResult
import com.example.data.ScreenRoute
import com.example.data.StatsStore
import com.example.data.WikipediaRepository
import com.example.data.YesNoAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "PitchGuessVM"

class PitchGuessViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val aiRepository = FootballAiRepository()
    private val wikiRepository = WikipediaRepository()
    private val statsStore = StatsStore(appContext)
    private val soundManager = GameSoundManager(appContext)

    private val recentPlayers = LinkedHashSet<String>(statsStore.loadRecentPlayers())
    private val yesNoCache = mutableMapOf<String, YesNoAnswer>()

    private val _recentPlayersCount = MutableStateFlow(recentPlayers.size)
    val recentPlayersCount: StateFlow<Int> = _recentPlayersCount.asStateFlow()

    private val _isMuted = MutableStateFlow(soundManager.isMuted)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _currentScreen = MutableStateFlow(ScreenRoute.HOME)
    val currentScreen: StateFlow<ScreenRoute> = _currentScreen.asStateFlow()

    private val _selectedDifficulty = MutableStateFlow(Difficulty.ROOKIE)
    val selectedDifficulty: StateFlow<Difficulty> = _selectedDifficulty.asStateFlow()

    private val _stats = MutableStateFlow(statsStore.load())
    val stats: StateFlow<PlayerStats> = _stats.asStateFlow()

    private val _fifteenState = MutableStateFlow(FifteenQuestionsState())
    val fifteenState: StateFlow<FifteenQuestionsState> = _fifteenState.asStateFlow()

    private val _careerState = MutableStateFlow(CareerPathState())
    val careerState: StateFlow<CareerPathState> = _careerState.asStateFlow()

    fun toggleMute() {
        _isMuted.value = soundManager.toggleMute()
    }

    fun playTapSound() {
        soundManager.play(GameSound.TAP)
    }

    fun refreshPlayerPool() {
        soundManager.play(GameSound.TOGGLE)
        statsStore.clearRecentPlayers()
        recentPlayers.clear()
        yesNoCache.clear()
        wikiRepository.clearCache()
        _recentPlayersCount.value = 0
    }

    fun selectDifficulty(difficulty: Difficulty) {
        if (_selectedDifficulty.value != difficulty) {
            soundManager.play(GameSound.TOGGLE)
        } else {
            soundManager.play(GameSound.TAP)
        }
        _selectedDifficulty.value = difficulty
    }

    fun cycleDifficulty() {
        soundManager.play(GameSound.TOGGLE)
        val entries = Difficulty.entries
        val next = entries[(_selectedDifficulty.value.ordinal + 1) % entries.size]
        _selectedDifficulty.value = next
    }

    fun startMode(mode: GameMode) {
        soundManager.play(GameSound.KICKOFF)
        when (mode) {
            GameMode.FIFTEEN_QUESTIONS -> {
                _currentScreen.value = ScreenRoute.FIFTEEN_QUESTIONS
                startNewFifteenRound()
            }
            GameMode.CAREER_PATH -> {
                _currentScreen.value = ScreenRoute.CAREER_PATH
                startNewCareerRound()
            }
        }
    }

    fun navigateHome() {
        soundManager.play(GameSound.BACK)
        _currentScreen.value = ScreenRoute.HOME
    }

    fun switchMode() {
        soundManager.play(GameSound.KICKOFF)
        when (_currentScreen.value) {
            ScreenRoute.FIFTEEN_QUESTIONS -> startMode(GameMode.CAREER_PATH)
            ScreenRoute.CAREER_PATH -> startMode(GameMode.FIFTEEN_QUESTIONS)
            ScreenRoute.HOME -> Unit
        }
    }

    override fun onCleared() {
        super.onCleared()
        soundManager.release()
    }

    // --- 15 QUESTIONS MODE ---

    fun startNewFifteenRound() {
        yesNoCache.clear()
        val diff = _selectedDifficulty.value
        _fifteenState.value = FifteenQuestionsState(
            difficulty = diff,
            isInitializing = true
        )
        viewModelScope.launch {
            try {
                // For ROOKIE, pick the exact player in Kotlin and fetch live 2025-2026 data FIRST
                // so Gemini's metadata/funFact are grounded in live sources right from the start!
                val preselectedRookie = if (diff == Difficulty.ROOKIE) {
                    aiRepository.pickRookieCandidate(recentPlayers)
                } else null

                var wiki = if (preselectedRookie != null) {
                    withTimeoutOrNull(9_000L) {
                        wikiRepository.fetchPlayerProfile(playerName = preselectedRookie)
                    }
                } else null

                val basePlayer = aiRepository.pickMysteryPlayer(
                    difficulty = diff,
                    excludedNames = recentPlayers,
                    preselectedName = preselectedRookie,
                    liveFactCard = wiki?.infoboxFactCard.orEmpty()
                )
                rememberPlayer(basePlayer.fullName)

                // For PRO/LEGEND (or if ROOKIE pre-fetch missed), fetch live multi-source profile now
                if (wiki == null) {
                    wiki = withTimeoutOrNull(9_000L) {
                        wikiRepository.fetchPlayerProfile(
                            playerName = basePlayer.fullName,
                            preferredNationality = basePlayer.nationality
                        )
                    }
                }
                if (wiki == null) {
                    wiki = withTimeoutOrNull(6_000L) {
                        wikiRepository.fetchPlayerProfile(
                            playerName = basePlayer.fullName,
                            preferredNationality = basePlayer.nationality
                        )
                    }
                }

                val enrichedPlayer = if (wiki != null) {
                    if (wiki.imageUrls.isNotEmpty()) {
                        PlayerImagePreloader.preload(appContext, wiki.imageUrls)
                    }
                    val liveFunFact = extractLiveBioSnippet(wiki.summary) ?: basePlayer.funFact
                    basePlayer.copy(
                        currentOrNotableClub = wiki.currentClub ?: basePlayer.currentOrNotableClub,
                        position = wiki.position ?: basePlayer.position,
                        era = wiki.era ?: basePlayer.era,
                        funFact = liveFunFact,
                        imageUrl = wiki.imageUrl,
                        fallbackImageUrl = wiki.fallbackImageUrl,
                        imageUrls = wiki.imageUrls,
                        wikiUrl = wiki.pageUrl.takeIf { it.isNotBlank() },
                        wikiFactCard = wiki.infoboxFactCard,
                        isWikiVerified = wiki.infoboxFactCard.isNotBlank(),
                        verifiedSourceLabel = wiki.sourceLabel
                    )
                } else {
                    basePlayer
                }

                _fifteenState.update {
                    it.copy(
                        isInitializing = false,
                        player = enrichedPlayer,
                        isPortraitLoading = true,
                        errorMessage = null
                    )
                }

                // Eagerly download & decode portrait into RAM right as the round starts,
                // falling back to a fresh parallel portrait-only lookup if needed.
                launch {
                    loadFifteenPortrait(enrichedPlayer.fullName, enrichedPlayer.imageUrls)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Timed out picking mystery player", e)
                _fifteenState.update {
                    it.copy(
                        isInitializing = false,
                        errorMessage = "Stadium connection timed out. Please tap Retry."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed picking mystery player", e)
                _fifteenState.update {
                    it.copy(
                        isInitializing = false,
                        errorMessage = friendlyError(e, "Could not scout a mystery player.")
                    )
                }
            }
        }
    }

    fun updateQuestionInput(value: String) {
        _fifteenState.update { it.copy(questionInput = value) }
    }

    fun updateFifteenGuessInput(value: String) {
        _fifteenState.update { it.copy(guessInput = value) }
    }

    fun setFifteenManualGuessOpen(open: Boolean) {
        _fifteenState.update { state ->
            if (state.isGuessPhaseLocked) state.copy(isManualGuessOpen = true)
            else state.copy(
                isManualGuessOpen = open,
                voiceStatusMessage = if (!open) null else state.voiceStatusMessage
            )
        }
    }

    fun setFifteenVoiceListening(listening: Boolean) {
        _fifteenState.update { it.copy(isVoiceListening = listening) }
    }

    fun setFifteenVoiceStatus(message: String?) {
        _fifteenState.update { it.copy(voiceStatusMessage = message) }
    }

    fun askQuestion(rawQuestion: String? = null) {
        val state = _fifteenState.value
        val player = state.player ?: return
        if (state.isAsking || state.isGuessPhaseLocked || state.result != null) return
        val question = (rawQuestion ?: state.questionInput).trim()
        if (question.isBlank()) return

        val cacheKey = FuzzyPlayerMatcher.normalize(question)
        val cachedAnswer = yesNoCache[cacheKey]
        val nextNumber = state.questions.count { !it.isPending } + 1

        // Strategy 1: Instant 0ms cache hit if player already asked this question
        if (cachedAnswer != null) {
            soundManager.play(if (cachedAnswer == YesNoAnswer.YES) GameSound.YES else GameSound.NO)
            _fifteenState.update { current ->
                val updatedList = current.questions + QuestionEntry(
                    number = nextNumber,
                    question = question,
                    answer = cachedAnswer,
                    isPending = false
                )
                val reachedLimit = updatedList.count { !it.isPending } >= current.maxQuestions
                current.copy(
                    questionInput = "",
                    voiceStatusMessage = null,
                    questions = updatedList,
                    isAsking = false,
                    isGuessPhaseLocked = reachedLimit,
                    isManualGuessOpen = reachedLimit || current.isManualGuessOpen,
                    errorMessage = null
                )
            }
            return
        }

        soundManager.play(GameSound.TAP)

        // Strategy 2: Optimistic instant bubble right on tap while Gemini Flash-Lite replies
        _fifteenState.update {
            it.copy(
                questionInput = "",
                voiceStatusMessage = null,
                questions = it.questions + QuestionEntry(
                    number = nextNumber,
                    question = question,
                    answer = null,
                    isPending = true
                ),
                isAsking = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                // Guarantee live Transfermarkt + Wikipedia + TheSportsDB reference before answering if startup missed
                var latestPlayer = _fifteenState.value.player ?: player
                if (!latestPlayer.isWikiVerified) {
                    val liveProfile = withTimeoutOrNull(6_000L) {
                        wikiRepository.fetchPlayerProfile(
                            playerName = latestPlayer.fullName,
                            preferredNationality = latestPlayer.nationality
                        )
                    }
                    if (liveProfile != null) {
                        latestPlayer = latestPlayer.copy(
                            currentOrNotableClub = liveProfile.currentClub ?: latestPlayer.currentOrNotableClub,
                            position = liveProfile.position ?: latestPlayer.position,
                            era = liveProfile.era ?: latestPlayer.era,
                            funFact = extractLiveBioSnippet(liveProfile.summary) ?: latestPlayer.funFact,
                            imageUrl = liveProfile.imageUrl ?: latestPlayer.imageUrl,
                            fallbackImageUrl = liveProfile.fallbackImageUrl ?: latestPlayer.fallbackImageUrl,
                            imageUrls = liveProfile.imageUrls.ifEmpty { latestPlayer.imageUrls },
                            wikiUrl = liveProfile.pageUrl.takeIf { it.isNotBlank() } ?: latestPlayer.wikiUrl,
                            wikiFactCard = liveProfile.infoboxFactCard,
                            isWikiVerified = liveProfile.infoboxFactCard.isNotBlank(),
                            verifiedSourceLabel = liveProfile.sourceLabel.ifBlank { latestPlayer.verifiedSourceLabel }
                        )
                        _fifteenState.update { current ->
                            if (current.player?.fullName != latestPlayer.fullName) current
                            else current.copy(player = latestPlayer)
                        }
                    }
                }
                val answer = aiRepository.answerYesNo(latestPlayer, question)
                yesNoCache[cacheKey] = answer
                soundManager.play(if (answer == YesNoAnswer.YES) GameSound.YES else GameSound.NO)
                _fifteenState.update { current ->
                    val updatedList = current.questions.map { entry ->
                        if (entry.number == nextNumber && entry.isPending) {
                            entry.copy(answer = answer, isPending = false)
                        } else entry
                    }
                    val answeredCount = updatedList.count { !it.isPending && it.answer != null }
                    val reachedLimit = answeredCount >= current.maxQuestions
                    current.copy(
                        questions = updatedList,
                        isAsking = false,
                        isGuessPhaseLocked = reachedLimit,
                        isManualGuessOpen = reachedLimit || current.isManualGuessOpen
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Referee timed out", e)
                _fifteenState.update { current ->
                    current.copy(
                        questions = current.questions.filterNot { it.number == nextNumber && it.isPending },
                        isAsking = false,
                        questionInput = question,
                        errorMessage = "Referee timed out. Please try again."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed answering Yes/No question", e)
                _fifteenState.update { current ->
                    current.copy(
                        questions = current.questions.filterNot { it.number == nextNumber && it.isPending },
                        isAsking = false,
                        questionInput = question,
                        errorMessage = friendlyError(e, "Could not reach the referee.")
                    )
                }
            }
        }
    }

    fun submitFifteenGuess(rawGuess: String? = null) {
        val state = _fifteenState.value
        val player = state.player ?: return
        if (state.isCheckingGuess || state.result != null) return
        val guess = (rawGuess ?: state.guessInput).trim()
        if (guess.isBlank()) return

        _fifteenState.update {
            it.copy(
                guessInput = guess,
                isCheckingGuess = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                val eval = evaluateGuess(player, guess)
                val latestPlayer = _fifteenState.value.player ?: player
                val points = if (eval.isCorrect) {
                    val bonus = state.questionsRemaining * 20
                    state.difficulty.basePoints + bonus
                } else 0

                soundManager.play(if (eval.isCorrect) GameSound.WIN else GameSound.LOSS)

                _stats.value = if (eval.isCorrect) {
                    statsStore.recordWin(points)
                } else {
                    statsStore.recordLoss()
                }

                val summary = if (eval.isCorrect) {
                    "You nailed it in ${state.questionsUsed} of 15 questions!"
                } else {
                    "Final whistle! Better luck on the next kickoff."
                }

                _fifteenState.update {
                    it.copy(
                        isCheckingGuess = false,
                        result = RoundResult(
                            isWin = eval.isCorrect,
                            player = latestPlayer,
                            userGuess = guess,
                            pointsEarned = points,
                            acceptedTypo = eval.acceptedTypo,
                            summaryText = summary
                        )
                    )
                }
                if (_fifteenState.value.portraitBitmap == null) {
                    launch {
                        loadFifteenPortrait(latestPlayer.fullName, latestPlayer.imageUrls)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Timed out judging guess", e)
                _fifteenState.update {
                    it.copy(
                        isCheckingGuess = false,
                        errorMessage = "VAR check timed out. Please submit your guess again."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed judging guess", e)
                _fifteenState.update {
                    it.copy(
                        isCheckingGuess = false,
                        errorMessage = friendlyError(e, "VAR check failed. Please retry.")
                    )
                }
            }
        }
    }

    // --- CAREER PATH MODE ---

    fun startNewCareerRound() {
        val diff = _selectedDifficulty.value
        _careerState.value = CareerPathState(
            difficulty = diff,
            isInitializing = true
        )
        viewModelScope.launch {
            try {
                // For ROOKIE, pick the exact player in Kotlin and fetch live 2025-2026 profile FIRST
                // so Gemini's trophyHint, funFact, and club countries obey live data!
                val preselectedRookie = if (diff == Difficulty.ROOKIE) {
                    aiRepository.pickRookieCandidate(recentPlayers)
                } else null

                var wiki = if (preselectedRookie != null) {
                    withTimeoutOrNull(11_000L) {
                        wikiRepository.fetchPlayerProfile(
                            playerName = preselectedRookie,
                            includeTransfers = true
                        )
                    }
                } else null

                val rawChallenge = aiRepository.generateCareerChallenge(
                    difficulty = diff,
                    excludedNames = recentPlayers,
                    preselectedName = preselectedRookie,
                    liveFactCard = wiki?.infoboxFactCard.orEmpty()
                )
                rememberPlayer(rawChallenge.player.fullName)

                // For PRO/LEGEND (or if ROOKIE pre-fetch missed), fetch live multi-source profile now
                if (wiki == null || wiki.verifiedClubs.size < 2) {
                    val fetched = withTimeoutOrNull(11_000L) {
                        wikiRepository.fetchPlayerProfile(
                            playerName = rawChallenge.player.fullName,
                            preferredNationality = rawChallenge.player.nationality,
                            includeTransfers = true
                        )
                    }
                    if (fetched != null) wiki = fetched
                }
                if (wiki == null || wiki.verifiedClubs.size < 2) {
                    val retryWiki = withTimeoutOrNull(7_000L) {
                        wikiRepository.fetchPlayerProfile(
                            playerName = rawChallenge.player.fullName,
                            preferredNationality = rawChallenge.player.nationality,
                            includeTransfers = true
                        )
                    }
                    if (retryWiki != null) wiki = retryWiki
                }
                if (wiki != null && wiki.imageUrls.isNotEmpty()) {
                    PlayerImagePreloader.preload(appContext, wiki.imageUrls)
                }

                // STRICT: Never serve stale/unverified AI club histories in Career Path!
                val verifiedLiveClubs = wiki?.verifiedClubs.orEmpty()
                if (verifiedLiveClubs.size < 2) {
                    _careerState.update {
                        it.copy(
                            isInitializing = false,
                            errorMessage = "Could not verify live 2025–2026 career history for ${rawChallenge.player.fullName}. Tap Retry for a verified player."
                        )
                    }
                    return@launch
                }

                val countryByClub = rawChallenge.clubs.associateBy(
                    keySelector = { FuzzyPlayerMatcher.normalize(it.clubName) },
                    valueTransform = { it.country }
                )
                val mergedClubs: List<ClubStep> = verifiedLiveClubs.mapIndexed { idx, step ->
                    val matchedCountry = countryByClub[FuzzyPlayerMatcher.normalize(step.clubName)]
                        ?: countryByClub.entries.firstOrNull {
                            FuzzyPlayerMatcher.normalize(step.clubName).contains(it.key) ||
                                it.key.contains(FuzzyPlayerMatcher.normalize(step.clubName))
                        }?.value.orEmpty()
                    step.copy(order = idx + 1, country = step.country.ifBlank { matchedCountry })
                }

                val verifiedPlayer = rawChallenge.player.copy(
                    currentOrNotableClub = wiki?.currentClub ?: rawChallenge.player.currentOrNotableClub,
                    position = wiki?.position ?: rawChallenge.player.position,
                    era = wiki?.era ?: rawChallenge.player.era,
                    funFact = wiki?.summary?.let(::extractLiveBioSnippet) ?: rawChallenge.player.funFact,
                    imageUrl = wiki?.imageUrl,
                    fallbackImageUrl = wiki?.fallbackImageUrl,
                    imageUrls = wiki?.imageUrls.orEmpty(),
                    wikiUrl = wiki?.pageUrl?.takeIf { it.isNotBlank() },
                    wikiFactCard = wiki?.infoboxFactCard.orEmpty(),
                    isWikiVerified = wiki?.infoboxFactCard?.isNotBlank() == true,
                    verifiedSourceLabel = wiki?.sourceLabel.orEmpty()
                )

                val finalChallenge = rawChallenge.copy(
                    player = verifiedPlayer,
                    clubs = mergedClubs
                )

                _careerState.update {
                    it.copy(
                        isInitializing = false,
                        challenge = finalChallenge,
                        isPortraitLoading = true,
                        revealedClubsCount = 1,
                        errorMessage = null
                    )
                }

                // Eagerly download & decode portrait into RAM right as the Career Path round starts
                launch {
                    loadCareerPortrait(verifiedPlayer.fullName, verifiedPlayer.imageUrls)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Timed out generating career path", e)
                _careerState.update {
                    it.copy(
                        isInitializing = false,
                        errorMessage = "Transfer archive timed out. Please tap Retry."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed generating career path", e)
                _careerState.update {
                    it.copy(
                        isInitializing = false,
                        errorMessage = friendlyError(e, "Could not load a career path.")
                    )
                }
            }
        }
    }

    fun revealNextClub() {
        _careerState.update { state ->
            val maxClubs = state.challenge?.clubs?.size ?: 0
            if (state.revealedClubsCount < maxClubs && state.result == null) {
                soundManager.play(GameSound.REVEAL)
                state.copy(revealedClubsCount = state.revealedClubsCount + 1)
            } else state
        }
    }

    fun revealCareerHint(hintIndex: Int) {
        _careerState.update { state ->
            if (state.result == null && hintIndex !in state.revealedHints) {
                soundManager.play(GameSound.HINT)
                state.copy(revealedHints = state.revealedHints + hintIndex)
            } else state
        }
    }

    fun updateCareerGuessInput(value: String) {
        _careerState.update { it.copy(guessInput = value) }
    }

    fun setCareerVoiceListening(listening: Boolean) {
        _careerState.update { it.copy(isVoiceListening = listening) }
    }

    fun setCareerVoiceStatus(message: String?) {
        _careerState.update { it.copy(voiceStatusMessage = message) }
    }

    fun submitCareerGuess(rawGuess: String? = null) {
        val state = _careerState.value
        val challenge = state.challenge ?: return
        if (state.isCheckingGuess || state.result != null) return
        val guess = (rawGuess ?: state.guessInput).trim()
        if (guess.isBlank()) return

        _careerState.update {
            it.copy(
                guessInput = guess,
                isCheckingGuess = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            try {
                val eval = evaluateGuess(challenge.player, guess)
                if (eval.isCorrect) {
                    soundManager.play(GameSound.WIN)
                    val unrevealedBonus = (challenge.clubs.size - state.revealedClubsCount).coerceAtLeast(0) * 35
                    val hintPenalty = state.revealedHints.size * 25
                    val points = (state.difficulty.basePoints + unrevealedBonus - hintPenalty).coerceAtLeast(50)
                    _stats.value = statsStore.recordWin(points)
                        _careerState.update {
                            it.copy(
                                isCheckingGuess = false,
                                revealedClubsCount = challenge.clubs.size,
                                result = RoundResult(
                                    isWin = true,
                                    player = it.challenge?.player ?: challenge.player,
                                    userGuess = guess,
                                    pointsEarned = points,
                                    acceptedTypo = eval.acceptedTypo,
                                    summaryText = "Guessed with ${state.revealedClubsCount} of ${challenge.clubs.size} clubs revealed!"
                                )
                            )
                        }
                        if (_careerState.value.portraitBitmap == null) {
                            val latest = _careerState.value.challenge?.player ?: challenge.player
                            launch { loadCareerPortrait(latest.fullName, latest.imageUrls) }
                        }
                    } else {
                        val updatedWrong = state.wrongGuesses + guess
                        val outOfLives = updatedWrong.size >= state.maxLives
                        if (outOfLives) {
                            soundManager.play(GameSound.LOSS)
                            _stats.value = statsStore.recordLoss()
                            _careerState.update {
                                it.copy(
                                    isCheckingGuess = false,
                                    guessInput = "",
                                    wrongGuesses = updatedWrong,
                                    revealedClubsCount = challenge.clubs.size,
                                    result = RoundResult(
                                        isWin = false,
                                        player = it.challenge?.player ?: challenge.player,
                                        userGuess = guess,
                                        pointsEarned = 0,
                                        acceptedTypo = false,
                                        summaryText = "Red card! You used all ${state.maxLives} guesses."
                                    )
                                )
                            }
                            if (_careerState.value.portraitBitmap == null) {
                                val latest = _careerState.value.challenge?.player ?: challenge.player
                                launch { loadCareerPortrait(latest.fullName, latest.imageUrls) }
                            }
                        } else {
                            soundManager.play(GameSound.NO)
                            val remaining = state.maxLives - updatedWrong.size
                            val nextReveal = (state.revealedClubsCount + 1).coerceAtMost(challenge.clubs.size)
                            _careerState.update {
                                it.copy(
                                    isCheckingGuess = false,
                                    guessInput = "",
                                    wrongGuesses = updatedWrong,
                                    revealedClubsCount = nextReveal,
                                    voiceStatusMessage = "Not quite — $remaining ${if (remaining == 1) "guess" else "guesses"} left!"
                                )
                            }
                        }
                    }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Timed out checking career guess", e)
                _careerState.update {
                    it.copy(
                        isCheckingGuess = false,
                        errorMessage = "VAR check timed out. Please submit again."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed checking career guess", e)
                _careerState.update {
                    it.copy(
                        isCheckingGuess = false,
                        errorMessage = friendlyError(e, "VAR check failed. Please retry.")
                    )
                }
            }
        }
    }

    private suspend fun evaluateGuess(player: MysteryPlayer, rawGuess: String): GuessEvaluation {
        // Instant local fuzzy check (< 2ms, zero network)
        FuzzyPlayerMatcher.quickCheck(rawGuess, player)?.let { return it }
        // Fast gemini-3.5-flash-lite MINIMAL VAR check for phonetic voice transcripts & nicknames
        return aiRepository.judgeGuess(player, rawGuess)
    }

    fun retryFifteenPortrait() {
        val player = _fifteenState.value.player ?: return
        viewModelScope.launch {
            loadFifteenPortrait(player.fullName, player.imageUrls)
        }
    }

    fun retryCareerPortrait() {
        val player = _careerState.value.challenge?.player ?: return
        viewModelScope.launch {
            loadCareerPortrait(player.fullName, player.imageUrls)
        }
    }

    private suspend fun loadFifteenPortrait(playerName: String, initialUrls: List<String>) {
        _fifteenState.update { current ->
            if (current.player?.fullName != playerName) current
            else current.copy(isPortraitLoading = true)
        }
        val candidateUrls = if (initialUrls.isNotEmpty()) {
            initialUrls
        } else {
            wikiRepository.fetchPortraitUrlsOnly(playerName).also { found ->
                if (found.isNotEmpty()) {
                    _fifteenState.update { current ->
                        val p = current.player
                        if (p == null || p.fullName != playerName) current
                        else {
                            val updatedPlayer = p.copy(
                                imageUrl = found.firstOrNull(),
                                fallbackImageUrl = found.getOrNull(1),
                                imageUrls = found
                            )
                            current.copy(
                                player = updatedPlayer,
                                result = current.result?.copy(player = updatedPlayer)
                            )
                        }
                    }
                }
            }
        }

        var bitmap = PlayerImagePreloader.fetchPortraitBitmap(candidateUrls)
        // If initial URLs all failed (e.g. Wikimedia rate-limit), do a fresh parallel lookup once
        if (bitmap == null && initialUrls.isNotEmpty()) {
            val freshUrls = wikiRepository.fetchPortraitUrlsOnly(playerName)
                .filter { it !in candidateUrls }
            if (freshUrls.isNotEmpty()) {
                bitmap = PlayerImagePreloader.fetchPortraitBitmap(freshUrls)
                _fifteenState.update { current ->
                    val p = current.player
                    if (p == null || p.fullName != playerName) current
                    else {
                        val merged = (candidateUrls + freshUrls).distinct()
                        val updatedPlayer = p.copy(
                            imageUrl = merged.firstOrNull(),
                            fallbackImageUrl = merged.getOrNull(1),
                            imageUrls = merged
                        )
                        current.copy(
                            player = updatedPlayer,
                            result = current.result?.copy(player = updatedPlayer)
                        )
                    }
                }
            }
        }

        _fifteenState.update { current ->
            if (current.player?.fullName != playerName) current
            else current.copy(
                portraitBitmap = bitmap ?: current.portraitBitmap,
                isPortraitLoading = false
            )
        }
    }

    private suspend fun loadCareerPortrait(playerName: String, initialUrls: List<String>) {
        _careerState.update { current ->
            if (current.challenge?.player?.fullName != playerName) current
            else current.copy(isPortraitLoading = true)
        }
        val candidateUrls = if (initialUrls.isNotEmpty()) {
            initialUrls
        } else {
            wikiRepository.fetchPortraitUrlsOnly(playerName).also { found ->
                if (found.isNotEmpty()) {
                    _careerState.update { current ->
                        val ch = current.challenge
                        if (ch == null || ch.player.fullName != playerName) current
                        else {
                            val updatedPlayer = ch.player.copy(
                                imageUrl = found.firstOrNull(),
                                fallbackImageUrl = found.getOrNull(1),
                                imageUrls = found
                            )
                            current.copy(
                                challenge = ch.copy(player = updatedPlayer),
                                result = current.result?.copy(player = updatedPlayer)
                            )
                        }
                    }
                }
            }
        }

        var bitmap = PlayerImagePreloader.fetchPortraitBitmap(candidateUrls)
        if (bitmap == null && initialUrls.isNotEmpty()) {
            val freshUrls = wikiRepository.fetchPortraitUrlsOnly(playerName)
                .filter { it !in candidateUrls }
            if (freshUrls.isNotEmpty()) {
                bitmap = PlayerImagePreloader.fetchPortraitBitmap(freshUrls)
                _careerState.update { current ->
                    val ch = current.challenge
                    if (ch == null || ch.player.fullName != playerName) current
                    else {
                        val merged = (candidateUrls + freshUrls).distinct()
                        val updatedPlayer = ch.player.copy(
                            imageUrl = merged.firstOrNull(),
                            fallbackImageUrl = merged.getOrNull(1),
                            imageUrls = merged
                        )
                        current.copy(
                            challenge = ch.copy(player = updatedPlayer),
                            result = current.result?.copy(player = updatedPlayer)
                        )
                    }
                }
            }
        }

        _careerState.update { current ->
            if (current.challenge?.player?.fullName != playerName) current
            else current.copy(
                portraitBitmap = bitmap ?: current.portraitBitmap,
                isPortraitLoading = false
            )
        }
    }

    private fun extractLiveBioSnippet(summary: String): String? {
        val clean = summary.replace(Regex("\\s+"), " ").trim()
        if (clean.length < 25) return null
        val sentences = clean.split(Regex("(?<=[.!?])\\s+"))
        val first = sentences.firstOrNull().orEmpty()
        return if (first.length < 180 && sentences.size >= 2) {
            "$first ${sentences[1]}".take(260)
        } else {
            first.take(260)
        }.takeIf { it.isNotBlank() }
    }

    private fun rememberPlayer(name: String) {
        val persisted = statsStore.recordRecentPlayer(name)
        recentPlayers.clear()
        recentPlayers.addAll(persisted)
        _recentPlayersCount.value = recentPlayers.size
    }

    private fun friendlyError(e: Exception, fallback: String): String {
        val raw = e.localizedMessage.orEmpty()
        return when {
            raw.contains("App Check", ignoreCase = true) || raw.contains("403") ->
                "AI verification (App Check) failed. Ensure Firebase AI Logic is enabled for this build."
            raw.isNotBlank() -> raw
            else -> fallback
        }
    }
}
