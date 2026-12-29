package com.example.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "TransfermarktRepo"
private const val TM_BASE_URL = "https://transfermarkt-api.fly.dev"

data class TransfermarktProfile(
    val id: String,
    val name: String,
    val fullName: String,
    val imageUrl: String?,
    val dateOfBirth: String?,
    val dateOfDeath: String?,
    val age: Int?,
    val heightCm: Int?,
    val citizenships: List<String>,
    val isRetired: Boolean,
    val retiredSince: String?,
    val isDeceased: Boolean,
    val isFreeAgent: Boolean,
    val currentClub: String?,
    val lastClubBeforeRetirement: String?,
    val clubJoined: String?,
    val contractExpires: String?,
    val isCaptain: Boolean,
    val positionMain: String?,
    val positionGroup: String?,
    val preferredFoot: String?,
    val shirtNumber: String?,
    val nationalTeam: String?,
    val updatedAt: String?
)

data class TransfermarktTransferHistory(
    val seniorClubs: List<ClubStep>,
    val isCurrentlyOnLoan: Boolean,
    val latestTransferSummary: String?
)

/**
 * Live client for Transfermarkt data via https://transfermarkt-api.fly.dev.
 * Provides up-to-date current clubs, retirement status, last club before retiring,
 * contract dates, exact loan vs permanent status, high-res portraits, and transfer histories.
 *
 * Uses a lightweight sliding-window guard so we stay within the public API's burst limit
 * (~2 requests per 2s) and automatically honors Retry-After once if a 429 occurs.
 */
class TransfermarktRepository {

    private val client by lazy {
        PitchNetwork.apiClient.newBuilder()
            .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
    private val profileCache = ConcurrentHashMap<String, TransfermarktProfile>()
    private val transferCache = ConcurrentHashMap<String, TransfermarktTransferHistory>()

    @Volatile
    private var circuitOpenUntilMs: Long = 0L

    private val rateMutex = Mutex()
    private val requestTimestamps = ArrayDeque<Long>()

    fun clearCache() {
        profileCache.clear()
        transferCache.clear()
        circuitOpenUntilMs = 0L
    }

    suspend fun fetchPlayerProfile(
        playerName: String,
        preferredNationality: String? = null
    ): TransfermarktProfile? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < circuitOpenUntilMs) {
            return@withContext null
        }
        val cacheKey = FuzzyPlayerMatcher.normalize(playerName)
        if (cacheKey.isBlank()) return@withContext null

        profileCache[cacheKey]?.let { cached ->
            Log.d(TAG, "Cache hit (0ms) for ${cached.name}")
            return@withContext cached
        }

        try {
            val encoded = URLEncoder.encode(playerName.trim(), "UTF-8")
            val searchBody = executeRateLimitedGet("$TM_BASE_URL/players/search/$encoded") ?: return@withContext null
            val results = JSONObject(searchBody).optJSONArray("results") ?: return@withContext null

            val bestMatch = pickBestSearchResult(results, playerName, preferredNationality) ?: return@withContext null
            val playerId = bestMatch.optString("id").takeIf { it.isNotBlank() } ?: return@withContext null

            val profileBody = executeRateLimitedGet("$TM_BASE_URL/players/$playerId/profile")
            val profile = if (!profileBody.isNullOrBlank()) {
                parseProfileJson(JSONObject(profileBody), bestMatch)
            } else {
                parseSearchFallback(bestMatch)
            } ?: return@withContext null

            profileCache[cacheKey] = profile
            val canonicalKey = FuzzyPlayerMatcher.normalize(profile.name)
            if (canonicalKey.isNotBlank()) profileCache[canonicalKey] = profile

            Log.d(
                TAG,
                "Resolved ${profile.name} (id=${profile.id}) | club=${profile.currentClub} | retired=${profile.isRetired} | lastClub=${profile.lastClubBeforeRetirement}"
            )
            profile
        } catch (e: Exception) {
            Log.w(TAG, "Transfermarkt lookup failed for $playerName: ${e.message}")
            circuitOpenUntilMs = System.currentTimeMillis() + 300_000L
            null
        }
    }

    suspend fun fetchTransferHistory(playerId: String): TransfermarktTransferHistory? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < circuitOpenUntilMs) {
            return@withContext null
        }
        transferCache[playerId]?.let { return@withContext it }

        try {
            val body = executeRateLimitedGet("$TM_BASE_URL/players/$playerId/transfers") ?: return@withContext null
            val arr = JSONObject(body).optJSONArray("transfers") ?: return@withContext null
            val parsed = parseTransferHistory(arr)
            transferCache[playerId] = parsed
            parsed
        } catch (e: Exception) {
            Log.w(TAG, "Transfermarkt transfers failed for id=$playerId: ${e.message}")
            circuitOpenUntilMs = System.currentTimeMillis() + 300_000L
            null
        }
    }

    private suspend fun awaitRateSlot() {
        val waitMs = rateMutex.withLock {
            val now = System.currentTimeMillis()
            while (requestTimestamps.isNotEmpty() && now - requestTimestamps.first() > 2_300L) {
                requestTimestamps.removeFirst()
            }
            if (requestTimestamps.size >= 2) {
                val targetTime = requestTimestamps.first() + 2_350L
                val delayNeeded = (targetTime - now).coerceAtLeast(100L)
                requestTimestamps.addLast(targetTime)
                delayNeeded
            } else {
                requestTimestamps.addLast(now)
                0L
            }
        }
        if (waitMs > 0L) delay(waitMs)
    }

    private suspend fun executeRateLimitedGet(url: String): String? {
        if (System.currentTimeMillis() < circuitOpenUntilMs) return null
        repeat(2) { attempt ->
            awaitRateSlot()
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            val (code, body, retryAfterSec) = try {
                client.newCall(req).execute().use { resp ->
                    Triple(
                        resp.code,
                        if (resp.isSuccessful) resp.body?.string() else null,
                        resp.header("Retry-After")?.toLongOrNull()
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Transfermarkt network error ($url): ${e.message}; opening circuit breaker 5m")
                circuitOpenUntilMs = System.currentTimeMillis() + 300_000L
                return null
            }
            if (code in 200..299 && body != null) return body
            if (code in 500..599) {
                Log.w(TAG, "Transfermarkt HTTP $code ($url); opening circuit breaker 5m")
                circuitOpenUntilMs = System.currentTimeMillis() + 300_000L
                return null
            }
            if (code == 429 && attempt == 0) {
                val backoffMs = ((retryAfterSec ?: 2L).coerceIn(1L, 4L) * 1_000L) + 250L
                Log.w(TAG, "HTTP 429 from Transfermarkt; backing off ${backoffMs}ms")
                delay(backoffMs)
            } else {
                Log.w(TAG, "HTTP $code for $url")
                return null
            }
        }
        return null
    }

    private fun pickBestSearchResult(
        results: JSONArray,
        targetName: String,
        preferredNationality: String?
    ): JSONObject? {
        val normTarget = FuzzyPlayerMatcher.normalize(targetName)
        val targetTokens = normTarget.split(" ").filter { it.isNotBlank() }.sorted()
        val normNat = preferredNationality?.let(FuzzyPlayerMatcher::normalize).orEmpty()

        data class Scored(val obj: JSONObject, val score: Double)
        val candidates = mutableListOf<Scored>()

        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val candName = obj.optString("name")
            val normCand = FuzzyPlayerMatcher.normalize(candName)
            if (normCand.isBlank()) continue
            val candTokens = normCand.split(" ").filter { it.isNotBlank() }.sorted()

            val baseScore = when {
                normCand == normTarget -> 100.0
                candTokens == targetTokens -> 96.0
                else -> {
                    val sim = FuzzyPlayerMatcher.normalizedSimilarity(normCand, normTarget)
                    if (sim >= 0.86) sim * 90.0 else continue
                }
            }

            // Nationality bonus helps disambiguate mononyms (e.g. Rodri, Pedri, Ronaldo)
            var natBonus = 0.0
            if (normNat.isNotBlank()) {
                val natArr = obj.optJSONArray("nationalities")
                if (natArr != null) {
                    for (j in 0 until natArr.length()) {
                        val n = FuzzyPlayerMatcher.normalize(natArr.optString(j))
                        if (n == normNat || n.contains(normNat) || normNat.contains(n)) {
                            natBonus = 20.0
                            break
                        }
                    }
                }
            }

            // Prefer higher profile / first result on ties
            val mv = obj.optLong("marketValue", 0L)
            val mvBonus = if (mv > 0L) 5.0 + (mv.toDouble() / 200_000_000.0).coerceAtMost(5.0) else 0.0
            val orderBonus = (results.length() - i) * 0.05

            candidates.add(Scored(obj, baseScore + natBonus + mvBonus + orderBonus))
        }

        return candidates.maxByOrNull { it.score }?.obj
    }

    private fun parseProfileJson(json: JSONObject, fallbackSearch: JSONObject): TransfermarktProfile? {
        fun JSONObject.optClean(key: String): String? =
            optString(key).takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

        val id = json.optClean("id") ?: fallbackSearch.optClean("id") ?: return null
        val name = json.optClean("name") ?: fallbackSearch.optClean("name") ?: return null
        val fullName = json.optClean("fullName") ?: name
        val clubObj = json.optJSONObject("club")
        val rawClubName = clubObj?.optClean("name")
        val lastClubName = clubObj?.optClean("lastClubName")
        val clubJoined = clubObj?.optClean("joined")
        val contractExpires = clubObj?.optClean("contractExpires")
        val isCaptain = clubObj?.optBoolean("isCaptain", false) ?: false

        val dateOfDeath = json.optClean("dateOfDeath")
        val isDeceased = !dateOfDeath.isNullOrBlank() ||
            (rawClubName == "---" && (json.optInt("age", 0) >= 60))

        val isRetired = isDeceased ||
            json.optBoolean("isRetired", false) ||
            rawClubName.equals("Retired", ignoreCase = true) ||
            rawClubName == "---" ||
            !json.optClean("retiredSince").isNullOrBlank()

        val isFreeAgent = !isRetired && (
            rawClubName.equals("Without Club", ignoreCase = true) ||
                rawClubName.equals("Free Agent", ignoreCase = true)
            )

        val currentClub = when {
            isRetired || isFreeAgent -> null
            !rawClubName.isNullOrBlank() -> rawClubName
            else -> null
        }

        val citizenships = json.optJSONArray("citizenship")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()

        val posObj = json.optJSONObject("position")
        val positionMain = posObj?.optClean("main")
        val positionGroup = posObj?.optClean("group")

        return TransfermarktProfile(
            id = id,
            name = name,
            fullName = fullName,
            imageUrl = json.optClean("imageUrl"),
            dateOfBirth = json.optClean("dateOfBirth"),
            dateOfDeath = dateOfDeath,
            age = json.optInt("age", -1).takeIf { it > 0 },
            heightCm = json.optInt("height", -1).takeIf { it > 100 },
            citizenships = citizenships,
            isRetired = isRetired,
            retiredSince = json.optClean("retiredSince"),
            isDeceased = isDeceased,
            isFreeAgent = isFreeAgent,
            currentClub = currentClub,
            lastClubBeforeRetirement = lastClubName,
            clubJoined = clubJoined,
            contractExpires = contractExpires,
            isCaptain = isCaptain,
            positionMain = positionMain,
            positionGroup = positionGroup,
            preferredFoot = json.optClean("foot"),
            shirtNumber = json.optClean("shirtNumber"),
            nationalTeam = json.optClean("nationalTeam"),
            updatedAt = json.optClean("updatedAt")
        )
    }

    private fun parseSearchFallback(obj: JSONObject): TransfermarktProfile? {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
        val rawClubName = obj.optJSONObject("club")?.optString("name")?.takeIf { it.isNotBlank() }
        val isRetired = rawClubName.equals("Retired", ignoreCase = true) || rawClubName == "---"
        val isFreeAgent = !isRetired && rawClubName.equals("Without Club", ignoreCase = true)
        val nats = obj.optJSONArray("nationalities")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        return TransfermarktProfile(
            id = id,
            name = name,
            fullName = name,
            imageUrl = null,
            dateOfBirth = null,
            dateOfDeath = null,
            age = obj.optInt("age", -1).takeIf { it > 0 },
            heightCm = null,
            citizenships = nats,
            isRetired = isRetired,
            retiredSince = null,
            isDeceased = false,
            isFreeAgent = isFreeAgent,
            currentClub = if (isRetired || isFreeAgent) null else rawClubName,
            lastClubBeforeRetirement = null,
            clubJoined = null,
            contractExpires = null,
            isCaptain = false,
            positionMain = obj.optString("position").takeIf { it.isNotBlank() && it != "null" },
            positionGroup = null,
            preferredFoot = null,
            shirtNumber = null,
            nationalTeam = null,
            updatedAt = null
        )
    }

    private data class RawTransfer(
        val date: String,
        val clubFrom: String,
        val clubTo: String,
        val countryTo: String,
        val transferType: String,
        val upcoming: Boolean
    )

    private fun parseTransferHistory(arr: JSONArray): TransfermarktTransferHistory {
        val rows = mutableListOf<RawTransfer>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val upcoming = obj.optBoolean("upcoming", false)
            if (upcoming) continue
            val fromObj = obj.optJSONObject("clubFrom")
            val toObj = obj.optJSONObject("clubTo")
            val fromName = fromObj?.optString("name").orEmpty().trim()
            val toName = toObj?.optString("name").orEmpty().trim()
            val toCountry = toObj?.optString("countryName").orEmpty().trim()
            val date = obj.optString("date").orEmpty().trim()
            val transferType = obj.optString("transferType").orEmpty().trim()
            if (date.isNotBlank() && toName.isNotBlank()) {
                rows.add(RawTransfer(date, fromName, toName, toCountry, transferType, upcoming))
            }
        }

        // Oldest -> newest for building senior career spells
        val chronological = rows.sortedBy { it.date }

        val latestReal = chronological.lastOrNull {
            !it.transferType.equals("endOfLoan", ignoreCase = true)
        }
        val latestAny = chronological.lastOrNull()
        val isCurrentlyOnLoan = latestAny != null && latestAny.transferType.equals("loan", ignoreCase = true)
        val latestSummary = latestReal?.let {
            "${it.clubFrom} -> ${it.clubTo} (${it.date}, ${formatTransferType(it.transferType)})"
        }

        // Build clean senior club spells (skipping Youth/U17/U18/U19/Academy, Retired, Without Club, and endOfLoan duplicates)
        val spells = mutableListOf<ClubStep>()
        var openSpellStartYear: String? = null
        var openClub: String? = null
        var openCountry = ""
        var openIsLoan = false

        fun flushSpell(endYear: String) {
            val club = openClub ?: return
            val start = openSpellStartYear ?: endYear
            val years = if (start == endYear) start else "$start–$endYear"
            val isDuplicatePrev = spells.lastOrNull()?.let {
                FuzzyPlayerMatcher.normalize(it.clubName) == FuzzyPlayerMatcher.normalize(club) &&
                    it.isLoan == openIsLoan &&
                    it.years == years
            } == true
            if (!isDuplicatePrev && isSeniorClubName(club)) {
                spells.add(
                    ClubStep(
                        order = spells.size + 1,
                        clubName = club,
                        years = years,
                        country = openCountry,
                        isLoan = openIsLoan
                    )
                )
            }
            openClub = null
            openSpellStartYear = null
            openCountry = ""
            openIsLoan = false
        }

        for (t in chronological) {
            val year = t.date.take(4)
            if (t.transferType.equals("endOfLoan", ignoreCase = true)) {
                flushSpell(year)
                continue
            }
            if (!isSeniorClubName(t.clubTo)) {
                // e.g. player retired ("Retired") or became free agent ("Without Club")
                flushSpell(year)
                continue
            }
            // Skip pure youth-to-youth noise
            if (isYouthOnlyName(t.clubFrom) && isYouthOnlyName(t.clubTo)) continue

            // Close previous senior spell before opening the next one
            if (openClub != null) {
                flushSpell(year)
            }
            openClub = t.clubTo
            openSpellStartYear = year
            openCountry = t.countryTo
            openIsLoan = t.transferType.equals("loan", ignoreCase = true)
        }

        // Remaining open spell means player is still at that club today
        if (openClub != null && isSeniorClubName(openClub!!)) {
            val start = openSpellStartYear.orEmpty()
            spells.add(
                ClubStep(
                    order = spells.size + 1,
                    clubName = openClub!!,
                    years = if (start.isNotBlank()) "$start–" else "Present",
                    country = openCountry,
                    isLoan = openIsLoan
                )
            )
        }

        // Remove duplicate adjacent non-loan entries for the same club (e.g., internal reserve promotion weirdness)
        val deduped = mutableListOf<ClubStep>()
        for (step in spells) {
            val prev = deduped.lastOrNull()
            if (prev != null &&
                FuzzyPlayerMatcher.normalize(prev.clubName) == FuzzyPlayerMatcher.normalize(step.clubName) &&
                !prev.isLoan && !step.isLoan
            ) {
                val startYear = prev.years.substringBefore('–').substringBefore('-')
                val endPart = step.years.substringAfter('–', step.years.substringAfter('-', ""))
                val mergedYears = if (step.years.endsWith("–")) "$startYear–" else "$startYear–$endPart"
                deduped[deduped.lastIndex] = prev.copy(years = mergedYears)
            } else {
                deduped.add(step.copy(order = deduped.size + 1))
            }
        }

        return TransfermarktTransferHistory(
            seniorClubs = deduped,
            isCurrentlyOnLoan = isCurrentlyOnLoan,
            latestTransferSummary = latestSummary
        )
    }

    private fun isSeniorClubName(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.US)
        if (lower.isBlank() || lower == "---" || lower == "unknown" || lower == "career break") return false
        if (lower == "retired" || lower == "without club" || lower == "free agent") return false
        return !isYouthOnlyName(name)
    }

    private fun isYouthOnlyName(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.US)
        return listOf("youth", "academy", "u15", "u16", "u17", "u18", "u19", "u20", "u21", "u23", "juvenil", "primavera")
            .any { lower.contains(it) }
    }

    private fun formatTransferType(type: String): String = when (type.lowercase(Locale.US)) {
        "loan" -> "loan"
        "freetransfer" -> "free transfer"
        "transfer" -> "permanent transfer"
        "endofloan" -> "end of loan"
        else -> type
    }
}
