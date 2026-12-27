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
 * Fetches live, up-to-date footballer profiles, current playing clubs, retirement status,
 * coaching vs playing distinction, exact ages, portraits, and senior career histories in
 * parallel from FOUR independent sources:
 *   1) Transfermarkt live API (PRIMARY authority for current club, retirement, last club,
 *      contract dates, transfers, and portraits)
 *   2) Wikipedia REST Summary API (~55 ms, bio + timestamp + photo)
 *   3) Wikipedia MediaWiki lead infobox (~300 ms, national teams + senior clubs + coaching roles)
 *   4) TheSportsDB live v1 API (~66 ms, R2 CDN cutouts/thumbs + secondary cross-check)
 *
 * IMPORTANT: Never treats a coaching/assistant-manager/executive role as an active playing club,
 * and never rewrites thumb.wikimedia.org width paths (arbitrary widths return HTTP 400).
 */
class WikipediaRepository(
    private val transfermarktRepo: TransfermarktRepository = TransfermarktRepository()
) {

    private val client = PitchNetwork.apiClient
    private val profileCache = ConcurrentHashMap<String, WikiPlayerProfile>()

    fun clearCache() {
        profileCache.clear()
        transfermarktRepo.clearCache()
    }

    suspend fun fetchPlayerProfile(
        playerName: String,
        preferredNationality: String? = null,
        includeTransfers: Boolean = false
    ): WikiPlayerProfile? =
        withContext(Dispatchers.IO) {
            val baseKey = FuzzyPlayerMatcher.normalize(playerName)
            val cacheKey = if (includeTransfers) "$baseKey|tr" else baseKey
            profileCache[cacheKey]?.let { cached ->
                Log.d(TAG, "Cache hit (0ms) for ${cached.pageTitle} (transfers=$includeTransfers)")
                return@withContext cached
            }
            if (!includeTransfers) {
                profileCache["$baseKey|tr"]?.let { cached ->
                    return@withContext cached
                }
            }

            try {
                coroutineScope {
                    // Fire ALL independent live references simultaneously!
                    val tmDeferred = async {
                        withTimeoutOrNull(6_000L) {
                            transfermarktRepo.fetchPlayerProfile(playerName, preferredNationality)
                        }
                    }
                    val summaryDeferred = async {
                        withTimeoutOrNull(4_500L) { runCatching { fetchSummary(playerName) }.getOrNull() }
                    }
                    val wikitextDeferred = async {
                        withTimeoutOrNull(5_500L) { runCatching { fetchWikitextExtractAndImage(playerName) }.getOrNull() }
                    }
                    val sportsDbDeferred = async {
                        withTimeoutOrNull(4_000L) { fetchSportsDbProfile(playerName) }
                    }

                    val tmProfile = tmDeferred.await()
                    val directSummary = summaryDeferred.await()
                    val directWiki = wikitextDeferred.await()
                    val sportsDb = sportsDbDeferred.await()

                    // Optionally fetch Transfermarkt's exact senior transfer list for Career Path mode
                    val tmTransfers = if (includeTransfers && tmProfile != null) {
                        withTimeoutOrNull(6_500L) {
                            transfermarktRepo.fetchTransferHistory(tmProfile.id)
                        }
                    } else null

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

                    val canonicalTitle = tmProfile?.name
                        ?: summaryObj?.title
                        ?: wikiData?.resolvedTitle
                        ?: sportsDb?.fullName
                        ?: playerName

                    if (wikiData == null && summaryObj != null) {
                        wikiData = withTimeoutOrNull(4_500L) {
                            runCatching { fetchWikitextExtractAndImage(summaryObj.title) }.getOrNull()
                        }
                    }

                    if (tmProfile == null && summaryObj == null && wikiData == null && sportsDb == null) {
                        return@coroutineScope null
                    }

                    val parsed = wikiData?.wikitext?.let { parseInfobox(it) }
                    val todayLabel = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())
                    val fullExtract = wikiData?.introExtract?.takeIf { it.isNotBlank() }
                        ?: summaryObj?.extract.orEmpty()

                    // --- Guard against coaching / manager / executive roles disguised as current_club ---
                    val wikiCurrentClubRaw = parsed?.currentClubRaw
                    val wikiCurrentIsNonPlayingRole = !wikiCurrentClubRaw.isNullOrBlank() &&
                        isNonPlayingRoleText(wikiCurrentClubRaw)
                    val wikiBioSaysRetired = isRetiredBioText(fullExtract) ||
                        !parsed?.managerClubs.isNullOrEmpty() && !parsed?.hasOngoingPlayingSpell.orFalse()
                    val wikiPlayingClubClean = if (!wikiCurrentIsNonPlayingRole && !wikiBioSaysRetired) {
                        parsed?.currentClub
                    } else null

                    val sdbStatusLower = sportsDb?.status.orEmpty().lowercase(Locale.US)
                    val sdbIsNonPlaying = listOf("coach", "manager", "retired", "deceased", "referee", "executive", "director")
                        .any { it in sdbStatusLower } ||
                        sportsDb?.currentTeam?.startsWith("_Retired", ignoreCase = true) == true
                    val sdbPlayingTeam = sportsDb?.currentTeam
                        ?.takeIf {
                            !sdbIsNonPlaying &&
                                it.isNotBlank() &&
                                !it.equals("Free Agent", ignoreCase = true) &&
                                !it.equals("No team", ignoreCase = true) &&
                                !isNonPlayingRoleText(it)
                        }

                    val latestWikiSpell = parsed?.clubs?.lastOrNull()
                    val latestWikiSpellActive = latestWikiSpell != null &&
                        (latestWikiSpell.years.endsWith("–") || latestWikiSpell.years.endsWith("-"))

                    // --- Authoritative playing status & current club (Transfermarkt FIRST!) ---
                    val isDeceased = tmProfile?.isDeceased == true || !parsed?.deathDate.isNullOrBlank()

                    val isRetired: Boolean = when {
                        isDeceased -> true
                        tmProfile != null -> tmProfile.isRetired
                        wikiBioSaysRetired -> true
                        !wikiPlayingClubClean.isNullOrBlank() -> false
                        latestWikiSpellActive -> false
                        sdbStatusLower.contains("retired") || sdbStatusLower.contains("deceased") -> true
                        !parsed?.clubs.isNullOrEmpty() && !latestWikiSpellActive -> true
                        sdbIsNonPlaying -> true
                        else -> false
                    }

                    val isFreeAgent: Boolean = !isRetired && (tmProfile?.isFreeAgent == true)

                    val liveCurrentClub: String? = when {
                        isRetired || isFreeAgent -> null
                        // Transfermarkt is #1 authoritative source for current playing club!
                        tmProfile != null && !tmProfile.currentClub.isNullOrBlank() -> tmProfile.currentClub
                        !wikiPlayingClubClean.isNullOrBlank() -> wikiPlayingClubClean
                        latestWikiSpellActive -> latestWikiSpell!!.clubName
                        !sdbPlayingTeam.isNullOrBlank() -> sdbPlayingTeam
                        else -> null
                    }

                    val lastClubBeforeRetiring: String? = when {
                        !isRetired -> null
                        !tmProfile?.lastClubBeforeRetirement.isNullOrBlank() -> tmProfile!!.lastClubBeforeRetirement
                        !parsed?.clubs.isNullOrEmpty() -> parsed!!.clubs.last().clubName
                        else -> null
                    }

                    val coachingRoleNote: String? = when {
                        wikiCurrentIsNonPlayingRole -> cleanWikiValue(wikiCurrentClubRaw!!)
                        !parsed?.managerClubs.isNullOrEmpty() -> parsed!!.managerClubs.last()
                        sdbIsNonPlaying && !sportsDb?.currentTeam.isNullOrBlank() &&
                            !sportsDb!!.currentTeam!!.startsWith("_Retired", ignoreCase = true) ->
                            "${sportsDb.currentTeam} (${sportsDb.status ?: "coaching/staff"})"
                        else -> null
                    }

                    // Loan check: prefer Transfermarkt's live transferType over Wikipedia text
                    val isCurrentlyOnLoan: Boolean = when {
                        isRetired || isFreeAgent -> false
                        tmTransfers != null -> tmTransfers.isCurrentlyOnLoan
                        tmProfile != null -> {
                            // If TM shows player permanently at a club different from an old wiki loan, NEVER mark on loan
                            val latestMatchesTm = latestWikiSpellActive &&
                                clubsRoughlyMatch(latestWikiSpell!!.clubName, tmProfile.currentClub.orEmpty())
                            latestMatchesTm && latestWikiSpell!!.isLoan
                        }
                        latestWikiSpellActive -> latestWikiSpell!!.isLoan
                        else -> false
                    }

                    val derivedEra = when {
                        isDeceased -> "Deceased / Historic"
                        isRetired -> {
                            val since = tmProfile?.retiredSince?.take(4)
                            if (!since.isNullOrBlank()) "Retired (since $since)" else "Retired"
                        }
                        isFreeAgent -> "Free Agent (unattached as of $todayLabel)"
                        !liveCurrentClub.isNullOrBlank() -> "Active (as of $todayLabel)"
                        else -> null
                    }

                    // Senior club list: prefer Transfermarkt transfers if available and >= 2 clubs, else Wikipedia infobox
                    val verifiedClubs: List<ClubStep> = when {
                        tmTransfers != null && tmTransfers.seniorClubs.size >= 2 -> tmTransfers.seniorClubs
                        !parsed?.clubs.isNullOrEmpty() -> parsed!!.clubs
                        tmTransfers != null -> tmTransfers.seniorClubs
                        else -> emptyList()
                    }

                    // Separate CURRENT playing club vs FORMER clubs cleanly
                    val normCurrent = liveCurrentClub?.let(FuzzyPlayerMatcher::normalize).orEmpty()
                    val formerClubs = verifiedClubs.filter { step ->
                        val isOngoingCurrent = !isRetired &&
                            (step.years.endsWith("–") || step.years.endsWith("-")) &&
                            normCurrent.isNotBlank() &&
                            clubsRoughlyMatch(step.clubName, liveCurrentClub.orEmpty())
                        !isOngoingCurrent
                    }

                    val livePosition = tmProfile?.positionMain ?: parsed?.position ?: sportsDb?.position
                    val liveBirthDate = tmProfile?.dateOfBirth ?: parsed?.birthDate ?: sportsDb?.birthDate
                    val liveAge = tmProfile?.age ?: parsed?.ageYears ?: sportsDb?.birthDate?.let(::parseIsoAge)
                    val liveNationality = tmProfile?.citizenships?.joinToString(" / ")
                        ?.takeIf { it.isNotBlank() }
                        ?: sportsDb?.nationality
                    val liveHeight = tmProfile?.heightCm?.let { "$it cm" } ?: parsed?.height

                    val sourcesList = buildList {
                        if (tmProfile != null) add("Transfermarkt")
                        if (parsed != null || summaryObj != null) add("Wikipedia")
                        if (sportsDb != null) add("TheSportsDB")
                    }
                    val sourcesUsed = sourcesList.joinToString(" + ")

                    val lastUpdated = listOfNotNull(
                        tmProfile?.updatedAt?.take(10),
                        wikiData?.revisionTimestamp?.take(10),
                        summaryObj?.timestamp?.take(10)
                    ).maxOrNull() ?: todayLabel

                    // Collect ALL distinct exact portrait URLs across independent CDNs
                    val candidateImages = buildList {
                        sportsDb?.thumbUrl?.let(::add)
                        sportsDb?.cutoutUrl?.let(::add)
                        tmProfile?.imageUrl?.let(::add)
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
                        when {
                            isRetired -> {
                                appendLine("CURRENT PLAYING CLUB RIGHT NOW: NONE (RETIRED AS A PLAYER)")
                                if (!lastClubBeforeRetiring.isNullOrBlank()) {
                                    appendLine("LAST CLUB BEFORE RETIRING: $lastClubBeforeRetiring")
                                }
                                appendLine("IS CURRENTLY ON LOAN?: NO")
                            }
                            isFreeAgent -> {
                                appendLine("CURRENT PLAYING CLUB RIGHT NOW: NONE (FREE AGENT / WITHOUT CLUB)")
                                appendLine("IS CURRENTLY ON LOAN?: NO")
                            }
                            !liveCurrentClub.isNullOrBlank() -> {
                                val tmTag = if (tmProfile?.currentClub != null) " [Confirmed by Transfermarkt]" else ""
                                val loanTag = if (isCurrentlyOnLoan) " (ON LOAN)" else " (PERMANENT — NOT on loan)"
                                appendLine("CURRENT PLAYING CLUB RIGHT NOW: $liveCurrentClub$loanTag$tmTag")
                                if (!tmProfile?.clubJoined.isNullOrBlank()) {
                                    appendLine("JOINED CURRENT CLUB: ${tmProfile.clubJoined}")
                                }
                                if (!tmProfile?.contractExpires.isNullOrBlank()) {
                                    appendLine("CONTRACT EXPIRES: ${tmProfile.contractExpires}")
                                }
                                appendLine("IS CURRENTLY ON LOAN?: ${if (isCurrentlyOnLoan) "YES" else "NO"}")
                            }
                        }
                        if (!coachingRoleNote.isNullOrBlank()) {
                            appendLine("NON-PLAYING / COACHING ROLE (NOT his playing club! Do NOT answer YES to 'Does he play for this club?'): $coachingRoleNote")
                        }
                        if (!tmProfile?.shirtNumber.isNullOrBlank() && !isRetired) {
                            appendLine("CURRENT SHIRT NUMBER: ${tmProfile!!.shirtNumber}")
                        }
                        if (!liveNationality.isNullOrBlank()) appendLine("NATIONALITY: $liveNationality")
                        if (!livePosition.isNullOrBlank()) appendLine("POSITION: $livePosition")
                        if (!tmProfile?.preferredFoot.isNullOrBlank()) appendLine("PREFERRED FOOT: ${tmProfile!!.preferredFoot}")
                        if (!liveBirthDate.isNullOrBlank()) {
                            val ageStr = liveAge?.let { " (Current Age: $it)" }.orEmpty()
                            appendLine("BORN: $liveBirthDate$ageStr")
                        }
                        val deathDate = tmProfile?.dateOfDeath ?: parsed?.deathDate
                        if (!deathDate.isNullOrBlank()) appendLine("DIED: $deathDate")
                        if (!liveHeight.isNullOrBlank()) appendLine("HEIGHT: $liveHeight")
                        if (formerClubs.isNotEmpty()) {
                            append("FORMER CLUBS / PAST SPELLS (no longer current playing club): ")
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
                            append(fullExtract.take(850))
                        }
                    }.trim()

                    Log.d(
                        TAG,
                        "Verified $canonicalTitle | club=$liveCurrentClub | retired=$isRetired | lastClub=$lastClubBeforeRetiring | onLoan=$isCurrentlyOnLoan | sources=$sourcesUsed | imgs=${candidateImages.size}"
                    )

                    val displayClub = when {
                        isRetired -> if (!lastClubBeforeRetiring.isNullOrBlank()) "Retired (Last: $lastClubBeforeRetiring)" else "Retired"
                        isFreeAgent -> "Free Agent"
                        !liveCurrentClub.isNullOrBlank() -> liveCurrentClub
                        else -> null
                    }

                    val profile = WikiPlayerProfile(
                        pageTitle = canonicalTitle,
                        summary = fullExtract,
                        imageUrl = candidateImages.firstOrNull(),
                        fallbackImageUrl = candidateImages.getOrNull(1),
                        imageUrls = candidateImages,
                        pageUrl = summaryObj?.pageUrl.orEmpty(),
                        infoboxFactCard = factCard,
                        currentClub = displayClub,
                        position = livePosition,
                        era = derivedEra,
                        verifiedClubs = verifiedClubs,
                        sourceLabel = "Live Verified • $sourcesUsed",
                        isRetired = isRetired,
                        lastClub = lastClubBeforeRetiring
                    )

                    profileCache[cacheKey] = profile
                    val canonicalKey = FuzzyPlayerMatcher.normalize(canonicalTitle)
                    if (canonicalKey.isNotBlank()) {
                        profileCache[if (includeTransfers) "$canonicalKey|tr" else canonicalKey] = profile
                    }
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
                val tm = async {
                    withTimeoutOrNull(4_500L) { transfermarktRepo.fetchPlayerProfile(playerName)?.imageUrl }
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
                val tmImg = tm.await()
                (listOfNotNull(sdbProfile?.thumbUrl, sdbProfile?.cutoutUrl, tmImg) + wiki.await())
                    .map { it.trim() }
                    .filter { isSupportedImageUrl(it) }
                    .distinct()
            }
        }

    private fun Boolean?.orFalse(): Boolean = this == true

    private fun clubsRoughlyMatch(a: String, b: String): Boolean {
        val na = FuzzyPlayerMatcher.normalize(a)
        val nb = FuzzyPlayerMatcher.normalize(b)
        if (na.isBlank() || nb.isBlank()) return false
        return na == nb || na.contains(nb) || nb.contains(na)
    }

    private fun isNonPlayingRoleText(raw: String): Boolean {
        val lower = raw.lowercase(Locale.US)
        return NON_PLAYING_ROLE_KEYWORDS.any { it in lower }
    }

    private fun isRetiredBioText(extract: String): Boolean {
        val firstSentence = extract.lowercase(Locale.US).take(220)
        return listOf(
            "former professional footballer",
            "former footballer",
            "former soccer player",
            "retired professional footballer",
            "retired footballer",
            "retired soccer player"
        ).any { it in firstSentence }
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
        val path = url.substringBefore('?').lowercase(Locale.US)
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp")
    }

    private fun isLikelyFootballer(description: String, extract: String): Boolean {
        val combined = "$description $extract".lowercase(Locale.US)
        return listOf("football", "soccer", "striker", "midfielder", "defender", "goalkeeper", "winger", "forward")
            .any { it in combined }
    }

    // --- Modern + Legacy Wikipedia Infobox Parser ---

    data class ParsedInfobox(
        val currentClubRaw: String?,
        val currentClub: String?,
        val clubNumber: String?,
        val birthDate: String?,
        val ageYears: Int?,
        val deathDate: String?,
        val position: String?,
        val height: String?,
        val nationalTeams: List<String>,
        val managerClubs: List<String>,
        val hasOngoingPlayingSpell: Boolean,
        val clubs: List<ClubStep>
    )

    private fun parseInfobox(wikitext: String): ParsedInfobox {
        val params = mutableMapOf<String, String>()
        val paramRegex = Regex("^\\s*\\|\\s*([a-zA-Z0-9_]+)\\s*=\\s*(.*)$", RegexOption.MULTILINE)
        for (match in paramRegex.findAll(wikitext)) {
            val key = match.groupValues[1].lowercase(Locale.US)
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

        val managerClubs = mutableListOf<String>()
        for (i in 1..10) {
            val rawMgr = params["manager_clubs$i"] ?: params["managerclubs$i"] ?: continue
            val clean = cleanWikiValue(rawMgr)
            if (clean.isNotBlank()) managerClubs.add(clean)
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

        val hasOngoingPlayingSpell = clubs.any { it.years.endsWith("–") || it.years.endsWith("-") }

        val parsedCurrentClub = currentClubRaw?.let(::cleanWikiValue)
            ?.takeIf {
                it.isNotBlank() &&
                    !it.equals("None", ignoreCase = true) &&
                    !it.equals("Retired", ignoreCase = true) &&
                    !isNonPlayingRoleText(it)
            }
            ?: clubs.lastOrNull { it.years.endsWith("–") || it.years.endsWith("-") }?.clubName

        val computedAge = if (birthInfo != null && deathInfo == null) {
            calculateAge(birthInfo.year, birthInfo.month, birthInfo.day)
        } else null

        return ParsedInfobox(
            currentClubRaw = currentClubRaw,
            currentClub = parsedCurrentClub,
            clubNumber = clubNumberRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() },
            birthDate = birthInfo?.formatted,
            ageYears = computedAge,
            deathDate = deathInfo?.formatted,
            position = positionRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() },
            height = heightRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() },
            nationalTeams = nationalTeams,
            managerClubs = managerClubs,
            hasOngoingPlayingSpell = hasOngoingPlayingSpell,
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

    private companion object {
        val NON_PLAYING_ROLE_KEYWORDS = listOf(
            "assistant manager",
            "head coach",
            "assistant coach",
            "goalkeeping coach",
            "youth coach",
            "first-team coach",
            "coach)",
            "(coach",
            "manager)",
            "(manager",
            "caretaker",
            "interim",
            "sporting director",
            "technical director",
            "director of football",
            "club director",
            "(director",
            "president",
            "owner",
            "ambassador",
            "scout",
            "analyst",
            "executive",
            "pundit",
            "advisor",
            "commentator"
        )
    }
}
