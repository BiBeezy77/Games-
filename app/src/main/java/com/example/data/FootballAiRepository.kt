package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "FootballAiRepo"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FAST_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 22_000L
private const val FALLBACK_TIMEOUT_MS = 30_000L
private const val FAST_TIMEOUT_MS = 10_000L
private const val FAST_FALLBACK_TIMEOUT_MS = 16_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class FootballAiRepository {

    private fun currentDateLabel(): String =
        SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())

    // --- Schemas ---

    private val mysteryPlayerSchema = Schema.obj(
        properties = mapOf(
            "fullName" to Schema.string(description = "Full exact Wikipedia title / well-known football player name"),
            "aliases" to Schema.array(
                items = Schema.string(),
                description = "Common nicknames, short names, or alternative spellings"
            ),
            "nationality" to Schema.string(description = "Player nationality country name"),
            "position" to Schema.string(description = "Primary playing position"),
            "currentOrNotableClub" to Schema.string(description = "Current club as of today, or most iconic club if retired"),
            "era" to Schema.string(description = "Active or Retired decade"),
            "funFact" to Schema.string(description = "One punchy memorable trivia sentence about the player")
        )
    )

    private val yesNoSchema = Schema.obj(
        properties = mapOf(
            "answer" to Schema.enumeration(
                values = listOf("YES", "NO"),
                description = "Strict binary answer ONLY: YES or NO"
            )
        )
    )

    private val clubStepSchema = Schema.obj(
        properties = mapOf(
            "clubName" to Schema.string(description = "Senior club name"),
            "years" to Schema.string(description = "Years at club, e.g. 2017-2021 or 2024-Present"),
            "country" to Schema.string(description = "Country of the club"),
            "isLoan" to Schema.boolean(description = "True if this spell was a loan")
        )
    )

    private val careerChallengeSchema = Schema.obj(
        properties = mapOf(
            "fullName" to Schema.string(description = "Full exact football player name"),
            "aliases" to Schema.array(
                items = Schema.string(),
                description = "Common nicknames, short names, or alternative spellings"
            ),
            "nationality" to Schema.string(description = "Player nationality"),
            "position" to Schema.string(description = "Primary playing position"),
            "currentOrNotableClub" to Schema.string(description = "Current or most iconic club"),
            "era" to Schema.string(description = "Active or Retired decade"),
            "trophyHint" to Schema.string(description = "Short clue mentioning a trophy or achievement without naming the player"),
            "funFact" to Schema.string(description = "One crisp trivia fact revealed after the round"),
            "clubs" to Schema.array(
                items = clubStepSchema,
                description = "Chronological senior club career path (4 to 8 stops, oldest to newest)"
            )
        )
    )

    private val guessJudgeSchema = Schema.obj(
        properties = mapOf(
            "isCorrect" to Schema.boolean(
                description = "True if guess matches secret player with typo, accent, phonetic speech, surname, or nickname tolerance"
            ),
            "acceptedTypo" to Schema.boolean(
                description = "True if accepted despite minor typo or nickname variation"
            ),
            "feedback" to Schema.string(
                description = "Short friendly verdict under 8 words without spoiling name if wrong"
            )
        )
    )

    // --- Lazy Models ---

    private fun jsonModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema,
        systemText: String,
        maxTokens: Int = 4096,
        temp: Float = 0.85f
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = maxTokens
            temperature = temp
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemText) }
    )

    // Player selection & Career generation (gemini-4-hydrogen LOW -> gemini-3.5-flash-lite MINIMAL)
    // Higher temperature prevents defaulting to the exact same top-5 superstars every round.
    private val playerPrimary by lazy {
        jsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, mysteryPlayerSchema, PLAYER_PICKER_SYSTEM, 4096, 1.2f)
    }
    private val playerFallback by lazy {
        jsonModel(FAST_MODEL, ThinkingLevel.MINIMAL, mysteryPlayerSchema, PLAYER_PICKER_SYSTEM, 4096, 1.2f)
    }

    private val careerPrimary by lazy {
        jsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, careerChallengeSchema, CAREER_GENERATOR_SYSTEM, 8192, 1.15f)
    }
    private val careerFallback by lazy {
        jsonModel(FAST_MODEL, ThinkingLevel.MINIMAL, careerChallengeSchema, CAREER_GENERATOR_SYSTEM, 8192, 1.15f)
    }

    // Smart Yes/No referee: gemini-4-hydrogen (LOW) PRIMARY for accurate 2025-2026 transfer/loan reasoning,
    // with automatic failover to gemini-3.5-flash-lite (MINIMAL) on timeout/429/503!
    private val yesNoPrimary by lazy {
        jsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, yesNoSchema, YES_NO_REFEREE_SYSTEM, 2048, 0.0f)
    }
    private val yesNoFallback by lazy {
        jsonModel(FAST_MODEL, ThinkingLevel.MINIMAL, yesNoSchema, YES_NO_REFEREE_SYSTEM, 512, 0.0f)
    }

    private val judgeFast by lazy {
        jsonModel(FAST_MODEL, ThinkingLevel.MINIMAL, guessJudgeSchema, GUESS_JUDGE_SYSTEM, 512, 0.0f)
    }
    private val judgeBackup by lazy {
        jsonModel(PRIMARY_MODEL, ThinkingLevel.LOW, guessJudgeSchema, GUESS_JUDGE_SYSTEM, 1024, 0.0f)
    }

    // --- Failover Helpers ---

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun streamJsonWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        prompt: String,
        primaryTimeout: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeout: Long = FALLBACK_TIMEOUT_MS
    ): String {
        suspend fun runStream(model: GenerativeModel): String {
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val text = chunk.text
                if (!text.isNullOrEmpty()) {
                    buffer.append(text)
                }
            }
            return buffer.toString()
        }

        try {
            return withTimeout(primaryTimeout) { runStream(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary stream timed out after ${primaryTimeout}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary stream transient error; failing over", e)
        }
        return withTimeout(fallbackTimeout) { runStream(fallback) }
    }

    private suspend fun fastUnaryJsonWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        prompt: String
    ): String {
        try {
            return withTimeout(FAST_TIMEOUT_MS) {
                primary.generateContent(prompt).text.orEmpty()
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Fast model timed out after ${FAST_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Fast model transient error; failing over", e)
        }
        return withTimeout(FAST_FALLBACK_TIMEOUT_MS) {
            fallback.generateContent(prompt).text.orEmpty()
        }
    }

    // --- Public API ---

    fun pickRookieCandidate(excludedNames: Set<String>): String =
        pickRookiePlayerFromPool(excludedNames)

    suspend fun pickMysteryPlayer(
        difficulty: Difficulty,
        excludedNames: Set<String>,
        preselectedName: String? = null,
        liveFactCard: String = ""
    ): MysteryPlayer {
        val forcedRookie = preselectedName ?: if (difficulty == Difficulty.ROOKIE) {
            pickRookiePlayerFromPool(excludedNames)
        } else null

        val avoidClause = if (excludedNames.isNotEmpty()) {
            "Do NOT choose any of these recently played players: ${excludedNames.joinToString(", ")}."
        } else {
            "Pick an exciting, iconic choice."
        }
        val prompt = if (forcedRookie != null) {
            buildString {
                appendLine("Current date: ${currentDateLabel()}.")
                appendLine("Return the exact player profile JSON for THIS football player: $forcedRookie.")
                if (liveFactCard.isNotBlank()) {
                    appendLine("=== AUTHORITATIVE LIVE 2025-2026 DATA (OBEY STRICTLY) ===")
                    appendLine(liveFactCard.take(4500))
                    appendLine("=== END LIVE DATA ===")
                }
                appendLine("Set fullName to \"$forcedRookie\" (standard English Wikipedia title), include common aliases/nicknames, nationality, position, current or notable club (strictly from the live data above if provided), era, and a short accurate fun fact.")
            }
        } else {
            buildString {
                appendLine("Current date: ${currentDateLabel()}.")
                appendLine("Select ONE real association football (soccer) player with a standard English Wikipedia page for a 15-question Yes/No guessing game.")
                appendLine("Difficulty: ${difficulty.label} — ${difficultyGuide(difficulty)}")
                appendLine(buildRandomDrawDirective(difficulty))
                appendLine("Entropy token: ${System.nanoTime()}-${(100000..999999).random()}")
                appendLine(avoidClause)
                appendLine("Use their exact current club/retired status as of ${currentDateLabel()}.")
            }
        }

        val rawJson = streamJsonWithFallback(playerPrimary, playerFallback, prompt)
        if (rawJson.isBlank()) throw IllegalStateException("AI returned an empty player response.")
        val json = JSONObject(rawJson)
        return MysteryPlayer(
            fullName = json.getString("fullName").trim(),
            aliases = json.optJSONArray("aliases")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty(),
            nationality = json.getString("nationality").trim(),
            position = json.getString("position").trim(),
            currentOrNotableClub = json.getString("currentOrNotableClub").trim(),
            era = json.getString("era").trim(),
            funFact = json.getString("funFact").trim()
        )
    }

    /**
     * Accurate binary YES/NO referee powered by gemini-4-hydrogen (LOW thinking)
     * with automatic failover to gemini-3.5-flash-lite (MINIMAL thinking),
     * grounded directly in the player's full live multi-source fact card.
     */
    suspend fun answerYesNo(
        player: MysteryPlayer,
        question: String
    ): YesNoAnswer {
        val prompt = buildString {
            appendLine("TODAY: ${currentDateLabel()}")
            if (player.wikiFactCard.isNotBlank()) {
                appendLine("=== AUTHORITATIVE LIVE DATA (ALWAYS OBEY THIS OVER YOUR TRAINING MEMORY) ===")
                appendLine(player.wikiFactCard.take(5200))
                appendLine("=== END LIVE DATA ===")
            } else {
                appendLine("SECRET PLAYER: ${player.fullName} | ${player.nationality} | ${player.position} | Current/Notable Club: ${player.currentOrNotableClub} | Status: ${player.era}")
            }
            appendLine("CRITICAL RULES:")
            appendLine("- Pay special attention to 'RECENT 2025-2026 SPELLS', 'CURRENT PLAYING CLUB RIGHT NOW', 'PARENT CLUB', and 'LIVE BIO SUMMARY'. Your internal training memory may be outdated for 2025-2026 transfers.")
            appendLine("- For 'Does he currently play for X?' or 'Is he at X?', answer YES only if X matches 'CURRENT PLAYING CLUB RIGHT NOW'. If he is RETIRED, a FREE AGENT, or X is in 'FORMER CLUBS' or 'NON-PLAYING / COACHING ROLE', answer NO.")
            appendLine("- If he is currently ON LOAN from a parent club, his current playing club is the club he is loaned TO (not the parent club he is away from). If asked 'Does he belong to / is he contracted to PARENT CLUB?', answer YES.")
            appendLine("- Coaching, managing, or directing a club does NOT count as playing for it.")
            appendLine("- For 'Is he currently on loan?', answer strictly from 'IS CURRENTLY ON LOAN?'. Past loans do NOT count as currently on loan.")
            appendLine("- For 'Did he ever play for X?' / 'Has he played for X?', answer YES if X is in CURRENT PLAYING CLUB, PARENT CLUB, LAST CLUB BEFORE RETIRING, MOST RECENT CLUB, or FORMER CLUBS.")
            appendLine("- For age/status/retired/free-agent questions, obey 'BORN' (Current Age) and 'PLAYING STATUS' strictly. A FREE AGENT is NOT retired.")
            appendLine("USER QUESTION: \"$question\"")
            append("Reply strictly YES or NO.")
        }

        val rawJson = streamJsonWithFallback(yesNoPrimary, yesNoFallback, prompt, primaryTimeout = 14_000L, fallbackTimeout = 14_000L)
        if (rawJson.isBlank()) throw IllegalStateException("Referee returned an empty response.")
        val json = JSONObject(rawJson)
        val rawAnswer = json.optString("answer", "NO").trim().uppercase()
        return if (rawAnswer == "YES") YesNoAnswer.YES else YesNoAnswer.NO
    }

    suspend fun generateCareerChallenge(
        difficulty: Difficulty,
        excludedNames: Set<String>,
        preselectedName: String? = null,
        liveFactCard: String = ""
    ): CareerChallenge {
        val forcedRookie = preselectedName ?: if (difficulty == Difficulty.ROOKIE) {
            pickRookiePlayerFromPool(excludedNames)
        } else null

        val avoidClause = if (excludedNames.isNotEmpty()) {
            "Do NOT choose any of these recently played players: ${excludedNames.joinToString(", ")}."
        } else {
            "Choose a player with a super fun, recognizable transfer journey."
        }
        val prompt = if (forcedRookie != null) {
            buildString {
                appendLine("Current date: ${currentDateLabel()}.")
                appendLine("Generate the accurate up-to-date senior club career path JSON for THIS football player: $forcedRookie.")
                if (liveFactCard.isNotBlank()) {
                    appendLine("=== AUTHORITATIVE LIVE 2025-2026 DATA (OBEY STRICTLY) ===")
                    appendLine(liveFactCard.take(4500))
                    appendLine("=== END LIVE DATA ===")
                }
                appendLine("Set fullName to \"$forcedRookie\". Include latest transfers up to ${currentDateLabel()} matching the live data above. List chronological senior clubs, oldest to newest, with countries.")
                appendLine("Do NOT reveal the player's name or contradict the live 2025-2026 club status in trophyHint or funFact.")
            }
        } else {
            buildString {
                appendLine("Current date: ${currentDateLabel()}.")
                appendLine("Generate ONE real association football (soccer) player's up-to-date senior club career path for 'Guess the Player from Career Path'.")
                appendLine("Difficulty: ${difficulty.label} — ${difficultyGuide(difficulty)}")
                appendLine(buildRandomDrawDirective(difficulty))
                appendLine("Entropy token: ${System.nanoTime()}-${(100000..999999).random()}")
                appendLine(avoidClause)
                appendLine("Include latest transfers up to ${currentDateLabel()}. List 4 to 8 chronological senior clubs, oldest to newest.")
                appendLine("Do NOT reveal the player's name in trophyHint or funFact.")
            }
        }

        val rawJson = streamJsonWithFallback(careerPrimary, careerFallback, prompt)
        if (rawJson.isBlank()) throw IllegalStateException("AI returned an empty career path.")
        val json = JSONObject(rawJson)
        val clubsJson = json.getJSONArray("clubs")
        val clubs = (0 until clubsJson.length()).map { idx ->
            val obj = clubsJson.getJSONObject(idx)
            ClubStep(
                order = idx + 1,
                clubName = obj.getString("clubName").trim(),
                years = obj.getString("years").trim(),
                country = obj.getString("country").trim(),
                isLoan = obj.optBoolean("isLoan", false)
            )
        }
        if (clubs.size < 2) throw IllegalStateException("Career path had too few clubs.")

        val aliases = json.optJSONArray("aliases")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()

        val player = MysteryPlayer(
            fullName = json.getString("fullName").trim(),
            aliases = aliases,
            nationality = json.getString("nationality").trim(),
            position = json.getString("position").trim(),
            currentOrNotableClub = json.getString("currentOrNotableClub").trim(),
            era = json.getString("era").trim(),
            funFact = json.getString("funFact").trim()
        )
        return CareerChallenge(
            player = player,
            clubs = clubs,
            positionHint = player.position,
            nationalityHint = player.nationality,
            trophyHint = json.getString("trophyHint").trim()
        )
    }

    /**
     * Ultra-fast typo/phonetic/nickname VAR judge via gemini-3.5-flash-lite (MINIMAL thinking).
     */
    suspend fun judgeGuess(
        player: MysteryPlayer,
        userGuess: String
    ): GuessEvaluation {
        val prompt = buildString {
            appendLine("Target: ${player.fullName} (aliases: ${player.aliases.joinToString(", ")}; ${player.nationality}; ${player.currentOrNotableClub})")
            appendLine("Guess: \"$userGuess\"")
            append("Accept minor typos, missing accents, phonetic speech transcripts, surnames, or iconic nicknames. Reject different players.")
        }

        val rawJson = fastUnaryJsonWithFallback(judgeFast, judgeBackup, prompt)
        if (rawJson.isBlank()) throw IllegalStateException("VAR judge returned an empty response.")
        val json = JSONObject(rawJson)
        return GuessEvaluation(
            isCorrect = json.getBoolean("isCorrect"),
            acceptedTypo = json.optBoolean("acceptedTypo", false),
            feedback = json.optString("feedback", "").trim()
        )
    }

    private fun pickRookiePlayerFromPool(excludedNames: Set<String>): String {
        val normalizedExcluded = excludedNames.mapTo(HashSet()) { FuzzyPlayerMatcher.normalize(it) }
        val available = ROOKIE_HOUSEHOLD_POOL.filter { candidate ->
            FuzzyPlayerMatcher.normalize(candidate) !in normalizedExcluded
        }
        val source = available.ifEmpty { ROOKIE_HOUSEHOLD_POOL }
        return source[kotlin.random.Random.nextInt(source.size)]
    }

    private fun difficultyGuide(difficulty: Difficulty): String = when (difficulty) {
        Difficulty.ROOKIE -> "Very famous household football superstars that casual fans know instantly."
        Difficulty.PRO -> "Top-5 European league starters, Champions League regulars, or notable retired greats. Avoid the top 15 most obvious global superstars."
        Difficulty.LEGEND -> "Cult heroes, tricky 1990s–2010s icons, underrated internationals, or globe-trotting journeymen."
    }

    /**
     * Generates concrete random draw constraints (region, position, era, and surname letter band)
     * so PRO and LEGEND sample uniformly across the football world instead of repeating a few names.
     */
    private fun buildRandomDrawDirective(difficulty: Difficulty): String {
        val rng = java.util.Random()
        if (rng.nextInt(10) == 0) {
            return "RANDOM DRAW MODE: Open global wildcard! Pick someone surprising and fun across any nation, position, or era."
        }

        val regions = listOf(
            "British Isles (England, Scotland, Wales, or Ireland)",
            "Iberian Peninsula or France (Spain, Portugal, or France)",
            "Italy, Croatia, Serbia, Poland, or Eastern Europe",
            "Germany, Netherlands, Belgium, Austria, Switzerland, or Scandinavia",
            "South America (Brazil, Argentina, Uruguay, Colombia, Chile, or Ecuador)",
            "Africa (Egypt, Senegal, Morocco, Nigeria, Ghana, Cameroon, Ivory Coast, or Algeria)",
            "Asia, Oceania, or North/Central America (Japan, South Korea, USA, Canada, Mexico, or Australia)"
        )
        val positions = listOf(
            "Goalkeeper",
            "Center-Back / Central Defender",
            "Full-Back or Wing-Back",
            "Defensive or Central Midfielder",
            "Attacking Midfielder or Winger",
            "Striker / Center Forward"
        )
        val eras = listOf(
            "Active young player (born 2000 or later)",
            "Active prime-age player (born 1993–1999)",
            "Active veteran player (born 1986–1992)",
            "Retired 2010s–2020s standout",
            "Retired 1990s–2000s icon"
        )
        val letterBands = listOf("A–C", "D–G", "H–L", "M–P", "R–S", "T–Z")

        val chosenRegion = regions[rng.nextInt(regions.size)]
        val chosenPosition = positions[rng.nextInt(positions.size)]
        val chosenEra = eras[rng.nextInt(eras.size)]
        val chosenBand = letterBands[rng.nextInt(letterBands.size)]

        val pairMode = rng.nextInt(3)
        val constraintsText = when (pairMode) {
            0 -> "Region: $chosenRegion | Position: $chosenPosition"
            1 -> "Era: $chosenEra | Position: $chosenPosition | Surname starts with: $chosenBand"
            else -> "Region: $chosenRegion | Era: $chosenEra"
        }

        return buildString {
            appendLine("RANDOM DRAW SLOT (follow closely while keeping the player real & matching difficulty): $constraintsText.")
            append("Avoid the most obvious predictable names for this slot and pick an interesting, accurate choice.")
        }
    }

    private companion object {
        /**
         * Easy, universally recognizable household names for ROOKIE mode.
         * Kotlin samples uniformly from the unplayed subset so every round is both
         * genuinely random and very approachable for casual football fans.
         */
        val ROOKIE_HOUSEHOLD_POOL = listOf(
            // Current Global Superstars
            "Lionel Messi",
            "Cristiano Ronaldo",
            "Kylian Mbappé",
            "Erling Haaland",
            "Jude Bellingham",
            "Lamine Yamal",
            "Vinícius Júnior",
            "Mohamed Salah",
            "Harry Kane",
            "Kevin De Bruyne",
            "Bukayo Saka",
            "Cole Palmer",
            "Phil Foden",
            "Declan Rice",
            "Martin Ødegaard",
            "Pedri",
            "Gavi",
            "Robert Lewandowski",
            "Luka Modrić",
            "Son Heung-min",
            "Neymar",
            "Antoine Griezmann",
            "Ousmane Dembélé",
            "Rodrygo",
            "Federico Valverde",
            "Raphinha",
            "Lautaro Martínez",
            "Julián Álvarez",
            "Victor Osimhen",
            "Achraf Hakimi",
            "Virgil van Dijk",
            "Trent Alexander-Arnold",
            "Bruno Fernandes",
            "Bernardo Silva",
            "Marcus Rashford",
            "Jack Grealish",
            "Alisson Becker",
            "Thibaut Courtois",
            "Gianluigi Donnarumma",
            "Emiliano Martínez",
            "Manuel Neuer",
            "Marc-André ter Stegen",
            "Jamal Musiala",
            "Florian Wirtz",
            "Antonio Rüdiger",
            "William Saliba",
            "Khvicha Kvaratskhelia",
            "Christian Pulisic",
            "Sadio Mané",
            "Riyad Mahrez",
            "N'Golo Kanté",
            "Casemiro",
            "João Cancelo",
            "Rodri",
            "Romelu Lukaku",
            "Álvaro Morata",
            "Paulo Dybala",
            "Ángel Di María",
            "Luis Suárez",
            "Karim Benzema",
            "Sergio Ramos",
            "Paul Pogba",
            "James Rodríguez",
            // Iconic Modern & Classic Legends
            "Ronaldinho",
            "Zinedine Zidane",
            "David Beckham",
            "Thierry Henry",
            "Wayne Rooney",
            "Steven Gerrard",
            "Frank Lampard",
            "Didier Drogba",
            "Zlatan Ibrahimović",
            "Kaká",
            "Ronaldo Nazário",
            "Pelé",
            "Diego Maradona",
            "Andrea Pirlo",
            "Xavi",
            "Andrés Iniesta",
            "Sergio Busquets",
            "Toni Kroos",
            "Gareth Bale",
            "Eden Hazard",
            "Sergio Agüero",
            "Fernando Torres",
            "Samuel Eto'o",
            "Arjen Robben",
            "Franck Ribéry",
            "Iker Casillas",
            "Gianluigi Buffon",
            "Carles Puyol",
            "Paolo Maldini",
            "Roberto Carlos",
            "Marcelo",
            "Cafu",
            "Mesut Özil",
            "Cesc Fàbregas",
            "Robin van Persie",
            "Alexis Sánchez",
            "Gianfranco Zola"
        )

        const val PLAYER_PICKER_SYSTEM =
            "You are an up-to-date football trivia curator who loves variety. Never repeat the same handful of predictable superstars; sample freshly across all positions, nations, and eras while obeying the RANDOM DRAW SLOT."
        const val YES_NO_REFEREE_SYSTEM =
            "You are an instant strict football referee. NEVER rely on stale training memory for a player's current club, loan status, free-agent status, age, or retirement. ALWAYS obey the AUTHORITATIVE LIVE DATA block (CURRENT PLAYING CLUB RIGHT NOW, PARENT CLUB, PLAYING STATUS, NON-PLAYING / COACHING ROLE, LAST CLUB BEFORE RETIRING, MOST RECENT CLUB, IS CURRENTLY ON LOAN?, FORMER CLUBS, BORN). A retired player, free agent, or coach does NOT currently play for any club. A free agent is NOT retired. Return ONLY YES or NO."
        const val CAREER_GENERATOR_SYSTEM =
            "You are an up-to-date football historian who picks diverse, surprising players obeying the RANDOM DRAW SLOT. Output accurate chronological senior club histories including recent transfers."
        const val GUESS_JUDGE_SYSTEM =
            "You are a fast, fair football VAR judge. Accept typos, missing accents, phonetic speech transcripts, surnames, and iconic nicknames."
    }
}
