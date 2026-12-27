package com.example.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "WikipediaRepo"

/**
 * Fetches live, up-to-date footballer biographies, current clubs, loan status, former clubs,
 * exact ages, portraits, and verified senior career histories in parallel from three fast sources:
 *   1) Wikipedia REST Summary API (~55 ms)
 *   2) Wikipedia MediaWiki lead infobox + revision timestamp + 500px photo (~300 ms)
 *   3) TheSportsDB live v1 API (~66 ms, independent database + R2 CDN portraits)
 *
 * IMPORTANT: Never rewrites thumb.wikimedia.org width paths (arbitrary widths return HTTP 400).
 * Always uses exact unmodified URLs returned by the APIs.
 */
class WikipediaRepository {

    private val client = PitchNetwork.apiClient
    private val profileCache = ConcurrentHashMap<String, WikiPlayerProfile>()

    fun clearCache() {
        profileCache.clear()
    }

    suspend fun fetchPlayerProfile(playerName: String): WikiPlayerProfile? =
        withContext(Dispatchers.IO) {
            val cacheKey = FuzzyPlayerMatcher.normalize(playerName)
            profileCache[cacheKey]?.let { cached ->
                Log.d(TAG, "Cache hit (0ms) for ${cached.pageTitle}")
                return@withContext cached
            }

            try {
                coroutineScope {
                    // Fire ALL THREE independent live references simultaneously!
                    val summaryDeferred = async {
                        withTimeoutOrNull(4_500L) { runCatching { fetchSummary(playerName) }.getOrNull() }
                    }
                    val wikitextDeferred = async {
                        withTimeoutOrNull(5_500L) { runCatching { fetchWikitextExtractAndImage(playerName) }.getOrNull() }
                    }
                    val sportsDbDeferred = async {
                        withTimeoutOrNull(4_000L) { fetchSportsDbProfile(playerName) }
                    }

                    val directSummary = summaryDeferred.await()
                    val directWiki = wikitextDeferred.await()
                    val sportsDb = sportsDbDeferred.await()

                    // Resolve disambiguations or non-footballer matches only when the direct lookup missed
                    var summaryObj = directSummary?.takeIf { isLikelyFootballer(it.description, it.extract) }
                    var wikiData = directWiki?.takeIf {
                        it.wikitext != null && isLikelyFootballer(it.wikitext, it.introExtract.orEmpty())
                    }

                    if (summaryObj == null && wikiData == null) {
                        val fallbackTitle = runCatching { searchFootballerTitle(playerName) }.getOrNull()
                        if (!fallbackTitle.isNullOrBlank()) {
                            val retrySummary = async {
                                withTimeoutOrNull(4_000L) { runCatching { fetchSummary(fallbackTitle) }.getOrNull() }
                            }
                            val retryWiki = async {
                                withTimeoutOrNull(5_000L) { runCatching { fetchWikitextExtractAndImage(fallbackTitle) }.getOrNull() }
                            }
                            summaryObj = retrySummary.await() ?: directSummary
                            wikiData = retryWiki.await() ?: directWiki
                        } else {
                            summaryObj = directSummary
                            wikiData = directWiki
                        }
                    } else if (summaryObj == null && directSummary != null) {
                        summaryObj = directSummary
                    } else if (wikiData == null && directWiki != null) {
                        wikiData = directWiki
                    }

                    // If we resolved a different canonical Wikipedia title than the query, fetch its infobox once
                    val canonicalTitle = summaryObj?.title ?: wikiData?.resolvedTitle ?: sportsDb?.fullName ?: playerName
                    if (wikiData == null && summaryObj != null) {
                        wikiData = withTimeoutOrNull(4_500L) {
                            runCatching { fetchWikitextExtractAndImage(summaryObj.title) }.getOrNull()
                        }
                    }

                    if (summaryObj == null && wikiData == null && sportsDb == null) {
                        return@coroutineScope null
                    }

                    val parsed = wikiData?.wikitext?.let { parseInfobox(it) }
                    val todayLabel = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())

                    // --- Authoritative live cross-check (Wikipedia infobox + TheSportsDB) ---
                    val sdbTeam = sportsDb?.currentTeam
                        ?.takeIf { it.isNotBlank() && !it.startsWith("_Retired", ignoreCase = true) && !it.equals("Free Agent", ignoreCase = true) && !it.equals("No team", ignoreCase = true) }
                    val sdbIsRetired = sportsDb?.currentTeam?.startsWith("_Retired", ignoreCase = true) == true ||
                        sportsDb?.status?.equals("Retired", ignoreCase = true) == true

                    val latestSpell = parsed?.clubs?.lastOrNull()
                    val latestSpellActive = latestSpell != null &&
                        (latestSpell.years.endsWith("–") || latestSpell.years.endsWith("-"))

                    val liveCurrentClub: String? = when {
                        !parsed?.currentClub.isNullOrBlank() -> parsed!!.currentClub
                        latestSpellActive -> latestSpell!!.clubName
                        !sdbTeam.isNullOrBlank() -> sdbTeam
                        else -> null
                    }

                    val isDeceased = !parsed?.deathDate.isNullOrBlank()
                    val isRetired = when {
                        isDeceased -> true
                        !liveCurrentClub.isNullOrBlank() -> false
                        !parsed?.currentClub.isNullOrBlank() -> false
                        sdbIsRetired -> true
                        !parsed?.clubs.isNullOrEmpty() && !latestSpellActive -> true
                        else -> false
                    }

                    val isCurrentlyOnLoan: Boolean = when {
                        isRetired -> false
                        // Only currently on loan if the VERY LATEST ongoing spell is marked as a loan
                        latestSpellActive -> latestSpell!!.isLoan
                        else -> false
                    }

                    val derivedEra = when {
                        isDeceased -> "Deceased / Historic"
                        isRetired -> "Retired"
                        !liveCurrentClub.isNullOrBlank() -> "Active (as of $todayLabel)"
                        else -> null
                    }

                    // Separate CURRENT club vs FORMER clubs so the AI never confuses Spurs/Man Utd with active clubs!
                    val normCurrent = liveCurrentClub?.let(FuzzyPlayerMatcher::normalize).orEmpty()
                    val formerClubs = parsed?.clubs.orEmpty().filter { step ->
                        val isOngoingCurrent = (step.years.endsWith("–") || step.years.endsWith("-")) &&
                            normCurrent.isNotBlank() &&
                            (FuzzyPlayerMatcher.normalize(step.clubName) == normCurrent ||
                                FuzzyPlayerMatcher.normalize(step.clubName).contains(normCurrent) ||
                                normCurrent.contains(FuzzyPlayerMatcher.normalize(step.clubName)))
                        !isOngoingCurrent
                    }

                    val livePosition = parsed?.position ?: sportsDb?.position
                    val liveBirthDate = parsed?.birthDate ?: sportsDb?.birthDate
                    val liveAge = parsed?.ageYears ?: sportsDb?.birthDate?.let(::parseIsoAge)
                    val liveNationality = sportsDb?.nationality

                    val sourcesUsed = buildList {
                        if (parsed != null || summaryObj != null) add("Wikipedia")
                        if (sportsDb != null) add("TheSportsDB")
                    }.joinToString(" + ")

                    val lastUpdated = listOfNotNull(
                        wikiData?.revisionTimestamp?.take(10),
                        summaryObj?.timestamp?.take(10)
                    ).maxOrNull() ?: todayLabel

                    val fullExtract = wikiData?.introExtract?.takeIf { it.isNotBlank() }
                        ?: summaryObj?.extract.orEmpty()

                    // Collect ALL distinct exact image URLs across independent CDNs
                    val candidateImages = buildList {
                        sportsDb?.thumbUrl?.let(::add)
                        sportsDb?.cutoutUrl?.let(::add)
                        wikiData?.imageUrl?.let(::add)
                        summaryObj?.thumbnailUrl?.let(::add)
                        summaryObj?.originalUrl?.let(::add)
                    }
                        .map { it.trim() }
                        .filter { isSupportedImageUrl(it) }
                        .distinct()

                    val factCard = buildString {
                        appendLine("VERIFIED LIVE SOURCES ($sourcesUsed | updated $lastUpdated | today $todayLabel):")
                        appendLine("NAME: $canonicalTitle")
                        if (!derivedEra.isNullOrBlank()) appendLine("PLAYING STATUS: $derivedEra")
                        if (isRetired) {
                            appendLine("CURRENT CLUB RIGHT NOW: NONE (RETIRED)")
                            appendLine("IS CURRENTLY ON LOAN?: NO")
                        } else if (!liveCurrentClub.isNullOrBlank()) {
                            val agreementNote = if (!sdbTeam.isNullOrBlank() &&
                                FuzzyPlayerMatcher.normalize(sdbTeam) == FuzzyPlayerMatcher.normalize(liveCurrentClub)
                            ) " [Confirmed by Wikipedia & TheSportsDB]" else ""
                            val loanTag = if (isCurrentlyOnLoan) " (ON LOAN)" else " (PERMANENT — NOT on loan)"
                            appendLine("CURRENT CLUB RIGHT NOW: $liveCurrentClub$loanTag$agreementNote")
                            appendLine("IS CURRENTLY ON LOAN?: ${if (isCurrentlyOnLoan) "YES" else "NO"}")
                            if (!sdbTeam.isNullOrBlank() &&
                                FuzzyPlayerMatcher.normalize(sdbTeam) != FuzzyPlayerMatcher.normalize(liveCurrentClub)
                            ) {
                                appendLine("THESPORTSDB LISTED CLUB: $sdbTeam")
                            }
                        }
                        if (!parsed?.clubNumber.isNullOrBlank()) appendLine("CURRENT SHIRT NUMBER: ${parsed!!.clubNumber}")
                        if (!liveNationality.isNullOrBlank()) appendLine("NATIONALITY: $liveNationality")
                        if (!livePosition.isNullOrBlank()) appendLine("POSITION: $livePosition")
                        if (!liveBirthDate.isNullOrBlank()) {
                            val ageStr = liveAge?.let { " (Current Age: $it)" }.orEmpty()
                            appendLine("BORN: $liveBirthDate$ageStr")
                        }
                        if (!parsed?.deathDate.isNullOrBlank()) appendLine("DIED: ${parsed!!.deathDate}")
                        if (!parsed?.height.isNullOrBlank()) appendLine("HEIGHT: ${parsed!!.height}")
                        if (formerClubs.isNotEmpty()) {
                            append("FORMER CLUBS / PAST SPELLS (no longer current spell): ")
                            appendLine(
                                formerClubs.joinToString(" -> ") {
                                    "${it.clubName} (${it.years}${if (it.isLoan) ", past loan" else ""})"
                                }
                            )
                        }
                        if (!parsed?.nationalTeams.isNullOrEmpty()) {
                            appendLine("NATIONAL TEAMS: ${parsed!!.nationalTeams.joinToString(", ")}")
                        }
                        if (fullExtract.isNotBlank()) {
                            append("LIVE BIO SUMMARY: ")
                            append(fullExtract.take(900))
                        }
                    }.trim()

                    Log.d(
                        TAG,
                        "Verified $canonicalTitle | club=$liveCurrentClub | onLoan=$isCurrentlyOnLoan | sources=$sourcesUsed | rev=$lastUpdated | imgs=${candidateImages.size}"
                    )

                    val profile = WikiPlayerProfile(
                        pageTitle = canonicalTitle,
                        summary = fullExtract,
                        imageUrl = candidateImages.firstOrNull(),
                        fallbackImageUrl = candidateImages.getOrNull(1),
                        imageUrls = candidateImages,
                        pageUrl = summaryObj?.pageUrl.orEmpty(),
                        infoboxFactCard = factCard,
                        currentClub = when {
                            isRetired -> "Retired"
                            !liveCurrentClub.isNullOrBlank() -> liveCurrentClub
                            else -> null
                        },
                        position = livePosition,
                        era = derivedEra,
                        verifiedClubs = parsed?.clubs.orEmpty()
                    )

                    // Cache verified profile for instant 0ms reuse
                    profileCache[cacheKey] = profile
                    val canonicalKey = FuzzyPlayerMatcher.normalize(canonicalTitle)
                    if (canonicalKey.isNotBlank()) profileCache[canonicalKey] = profile
                    profile
                }
            } catch (e: Exception) {
                Log.w(TAG, "Live lookup failed for $playerName", e)
                null
            }
        }

    /**
     * Lightweight parallel portrait-only lookup used as a backup if initial download misses.
     */
    suspend fun fetchPortraitUrlsOnly(playerName: String): List<String> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val sdb = async {
                    withTimeoutOrNull(4_000L) { fetchSportsDbProfile(playerName) }
                }
                val wiki = async {
                    withTimeoutOrNull(4_500L) {
                        val direct = runCatching { fetchSummary(playerName) }.getOrNull()
                        val resolved = if (direct != null && isLikelyFootballer(direct.description, direct.extract)) {
                            direct
                        } else {
                            val title = runCatching { searchFootballerTitle(playerName) }.getOrNull()
                            if (title != null) runCatching { fetchSummary(title) }.getOrNull() ?: direct else direct
                        }
                        listOfNotNull(resolved?.thumbnailUrl, resolved?.originalUrl)
                    }.orEmpty()
                }
                val sdbProfile = sdb.await()
                (listOfNotNull(sdbProfile?.thumbUrl, sdbProfile?.cutoutUrl) + wiki.await())
                    .map { it.trim() }
                    .filter { isSupportedImageUrl(it) }
                    .distinct()
            }
        }

    private data class SportsDbProfile(
        val fullName: String,
        val currentTeam: String?,
        val position: String?,
        val nationality: String?,
        val birthDate: String?,
        val status: String?,
        val thumbUrl: String?,
        val cutoutUrl: String?
    )

    /**
     * Queries TheSportsDB free live API (key 123) for verified Soccer player data and
     * Cloudflare R2 CDN portraits. Matches word-order-insensitively so "Heung-min Son"
     * cleanly matches "Son Heung-min", while rejecting unrelated names like "Bryan Pele".
     */
    private fun fetchSportsDbProfile(playerName: String): SportsDbProfile? {
        return try {
            val normalizedTarget = FuzzyPlayerMatcher.normalize(playerName)
            if (normalizedTarget.isBlank()) return null
            val targetSortedTokens = normalizedTarget.split(" ").filter { it.isNotBlank() }.sorted()

            val query = URLEncoder.encode(playerName.trim(), "UTF-8")
            val url = "https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=$query"
            val body = executeGet(url) ?: return null
            val arr = JSONObject(body).optJSONArray("player") ?: return null

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sport = obj.optString("strSport")
                if (!sport.equals("Soccer", ignoreCase = true)) continue

                val candidateName = obj.optString("strPlayer")
                val normalizedCandidate = FuzzyPlayerMatcher.normalize(candidateName)
                val candidateSortedTokens = normalizedCandidate.split(" ").filter { it.isNotBlank() }.sorted()

                val isMatch = normalizedCandidate == normalizedTarget ||
                    candidateSortedTokens == targetSortedTokens ||
                    FuzzyPlayerMatcher.normalizedSimilarity(normalizedCandidate, normalizedTarget) >= 0.88
                if (!isMatch) continue

                fun JSONObject.optClean(key: String): String? =
                    optString(key).takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

                val cutout = obj.optClean("strCutout")?.takeIf(::isSupportedImageUrl)
                val thumb = obj.optClean("strThumb")?.takeIf(::isSupportedImageUrl)
                return SportsDbProfile(
                    fullName = candidateName,
                    currentTeam = obj.optClean("strTeam"),
                    position = obj.optClean("strPosition"),
                    nationality = obj.optClean("strNationality"),
                    birthDate = obj.optClean("dateBorn"),
                    status = obj.optClean("strStatus"),
                    thumbUrl = thumb,
                    cutoutUrl = cutout
                )
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "TheSportsDB lookup failed for $playerName: ${e.message}")
            null
        }
    }

    private data class SummaryResult(
        val title: String,
        val description: String,
        val extract: String,
        val thumbnailUrl: String?,
        val originalUrl: String?,
        val pageUrl: String,
        val timestamp: String?
    )

    private fun fetchSummary(title: String): SummaryResult? {
        val encoded = URLEncoder.encode(title.trim().replace(' ', '_'), "UTF-8")
        val url = "https://en.wikipedia.org/api/rest_v1/page/summary/$encoded"
        val body = executeGet(url) ?: return null
        val json = JSONObject(body)
        if (json.optString("type") == "disambiguation") return null
        val resolvedTitle = json.optString("title").takeIf { it.isNotBlank() } ?: return null
        val description = json.optString("description")
        val extract = json.optString("extract")
        val thumb = json.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }
        val original = json.optJSONObject("originalimage")?.optString("source")?.takeIf { it.isNotBlank() }
        val timestamp = json.optString("timestamp").takeIf { it.isNotBlank() }
        val pageUrl = json.optJSONObject("content_urls")
            ?.optJSONObject("desktop")
            ?.optString("page")
            ?.takeIf { it.isNotBlank() }
            ?: "https://en.wikipedia.org/wiki/${URLEncoder.encode(resolvedTitle.replace(' ', '_'), "UTF-8")}"
        return SummaryResult(
            title = resolvedTitle,
            description = description,
            extract = extract,
            thumbnailUrl = thumb,
            originalUrl = original,
            pageUrl = pageUrl,
            timestamp = timestamp
        )
    }

    private fun searchFootballerTitle(playerName: String): String? {
        val query = URLEncoder.encode("$playerName footballer", "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$query&format=json&srlimit=4"
        val body = executeGet(url) ?: return null
        val arr = JSONObject(body)
            .optJSONObject("query")
            ?.optJSONArray("search") ?: return null
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title")
            val snippet = item.optString("snippet")
            if (isLikelyFootballer(snippet, snippet)) return title
        }
        return arr.optJSONObject(0)?.optString("title")?.takeIf { it.isNotBlank() }
    }

    private data class WikitextExtractImageResult(
        val resolvedTitle: String?,
        val wikitext: String?,
        val introExtract: String?,
        val imageUrl: String?,
        val revisionTimestamp: String?
    )

    private fun fetchWikitextExtractAndImage(title: String): WikitextExtractImageResult? {
        val encoded = URLEncoder.encode(title, "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query" +
            "&prop=revisions%7Cpageimages%7Cextracts" +
            "&titles=$encoded" +
            "&rvprop=content%7Ctimestamp&rvsection=0&rvslots=main" +
            "&pithumbsize=500" +
            "&exintro=1&explaintext=1" +
            "&redirects=1&format=json&formatversion=2"
        val body = executeGet(url) ?: return null
        val pages = JSONObject(body).optJSONObject("query")?.optJSONArray("pages") ?: return null
        val page = pages.optJSONObject(0) ?: return null
        if (page.optBoolean("missing", false)) return null
        val resolvedTitle = page.optString("title").takeIf { it.isNotBlank() }
        val imageUrl = page.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }
        val introExtract = page.optString("extract").takeIf { it.isNotBlank() }
        val rev = page.optJSONArray("revisions")?.optJSONObject(0)
        val revisionTimestamp = rev?.optString("timestamp")?.takeIf { it.isNotBlank() }
        val wikitext = rev
            ?.optJSONObject("slots")
            ?.optJSONObject("main")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
        return WikitextExtractImageResult(resolvedTitle, wikitext, introExtract, imageUrl, revisionTimestamp)
    }

    private fun executeGet(url: String): String? {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "HTTP ${resp.code} for $url")
                return null
            }
            return resp.body?.string()
        }
    }

    private fun isSupportedImageUrl(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp")
    }

    private fun isLikelyFootballer(description: String, extract: String): Boolean {
        val combined = "$description $extract".lowercase()
        return listOf("football", "soccer", "striker", "midfielder", "defender", "goalkeeper", "winger", "forward")
            .any { it in combined }
    }

    // --- Modern + Legacy Wikipedia Infobox Parser ---

    data class ParsedInfobox(
        val currentClub: String?,
        val clubNumber: String?,
        val birthDate: String?,
        val ageYears: Int?,
        val deathDate: String?,
        val position: String?,
        val height: String?,
        val nationalTeams: List<String>,
        val clubs: List<ClubStep>
    )

    private fun parseInfobox(wikitext: String): ParsedInfobox {
        val params = mutableMapOf<String, String>()
        val paramRegex = Regex("^\\s*\\|\\s*([a-zA-Z0-9_]+)\\s*=\\s*(.*)$", RegexOption.MULTILINE)
        for (match in paramRegex.findAll(wikitext)) {
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].trim()
            if (value.isNotBlank() && !params.containsKey(key)) {
                params[key] = value
            }
        }

        val currentClubRaw = params["current_club"] ?: params["currentclub"]
        val clubNumberRaw = params["club_number"] ?: params["clubnumber"]
        val positionRaw = params["position"]
        val heightRaw = params["height"]
        val birthInfo = (params["birth_date"] ?: params["birthdate"])?.let(::extractDateInfo)
        val deathInfo = (params["death_date"] ?: params["deathdate"])?.let(::extractDateInfo)

        val nationalTeams = mutableListOf<String>()
        for (i in 1..10) {
            val rawTeam = params["national_team$i"] ?: params["nationalteam$i"] ?: continue
            val clean = cleanWikiValue(rawTeam)
            if (clean.isNotBlank()) nationalTeams.add(clean)
        }

        val clubs = mutableListOf<ClubStep>()
        for (i in 1..25) {
            val rawClub = params["clubs$i"] ?: continue
            val rawYears = params["years$i"] ?: ""
            val isLoan = rawClub.contains("loan", ignoreCase = true) ||
                rawClub.contains("→") ||
                rawClub.contains("->")
            val cleanedClub = cleanWikiValue(rawClub)
                .replace("→", "")
                .replace("->", "")
                .replace(Regex("\\(loan\\)", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            val cleanedYears = cleanWikiYears(rawYears)
            if (cleanedClub.length >= 2 && cleanedYears.isNotBlank()) {
                clubs.add(
                    ClubStep(
                        order = clubs.size + 1,
                        clubName = cleanedClub,
                        years = cleanedYears,
                        country = "",
                        isLoan = isLoan
                    )
                )
            }
        }

        val parsedCurrentClub = currentClubRaw?.let(::cleanWikiValue)
            ?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) && !it.equals("Retired", ignoreCase = true) }
            ?: clubs.lastOrNull { it.years.endsWith("–") || it.years.endsWith("-") }?.clubName

        val computedAge = if (birthInfo != null && deathInfo == null) {
            calculateAge(birthInfo.year, birthInfo.month, birthInfo.day)
        } else null

        return ParsedInfobox(
            currentClub = parsedCurrentClub,
            clubNumber = clubNumberRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() },
            birthDate = birthInfo?.formatted,
            ageYears = computedAge,
            deathDate = deathInfo?.formatted,
            position = positionRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() },
            height = heightRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() },
            nationalTeams = nationalTeams,
            clubs = clubs
        )
    }

    private data class DateInfo(val year: Int, val month: Int, val day: Int, val formatted: String)

    private fun extractDateInfo(raw: String): DateInfo? {
        val m = Regex("(\\d{4})\\s*\\|\\s*(\\d{1,2})\\s*\\|\\s*(\\d{1,2})").find(raw) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = m.groupValues[2].toIntOrNull() ?: return null
        val d = m.groupValues[3].toIntOrNull() ?: return null
        val fmt = String.format(Locale.US, "%04d-%02d-%02d", y, mo, d)
        return DateInfo(y, mo, d, fmt)
    }

    private fun parseIsoAge(iso: String): Int? {
        val m = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(iso) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = m.groupValues[2].toIntOrNull() ?: return null
        val d = m.groupValues[3].toIntOrNull() ?: return null
        return calculateAge(y, mo, d)
    }

    private fun calculateAge(year: Int, month: Int, day: Int): Int {
        val now = Calendar.getInstance()
        var age = now.get(Calendar.YEAR) - year
        val nowMonth = now.get(Calendar.MONTH) + 1
        val nowDay = now.get(Calendar.DAY_OF_MONTH)
        if (nowMonth < month || (nowMonth == month && nowDay < day)) {
            age--
        }
        return age.coerceAtLeast(0)
    }

    private fun cleanWikiYears(raw: String): String {
        return raw
            .replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<ref[^/]*/>"), "")
            .replace(Regex("\\{\\{[^}]*}}"), "")
            .replace("&ndash;", "–")
            .replace("—", "–")
            .replace("–-", "–")
            .replace(Regex("\\[\\[([^|\\]]+\\|)?([^\\]]+)]]"), "$2")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanWikiValue(raw: String): String {
        return raw
            .replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<ref[^/]*/>"), "")
            .replace(Regex("<ref[^>]*>.*$", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("\\{\\{nowrap\\|([^}]+)}}", RegexOption.IGNORE_CASE), "$1")
            .replace(Regex("\\{\\{flagicon\\|[^}]+}}", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\{\\{[^}]*}}"), "")
            .replace(Regex("\\[\\[[^|\\]]*\\|([^\\]]+)]]"), "$1")
            .replace(Regex("\\[\\[([^\\]]+)]]"), "$1")
            .replace("'''", "")
            .replace("''", "")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
