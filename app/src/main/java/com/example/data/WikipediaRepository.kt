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
 * Fetches live, up-to-date footballer profiles, current playing clubs, loan-from parent clubs,
 * free-agent vs retired status, coaching vs playing distinction, exact ages, portraits, and
 * verified senior career histories in parallel from FOUR independent sources:
 *   1) Wikipedia MediaWiki lead infobox + revision timestamp + bio (~200-350 ms, edited daily)
 *   2) ESPN public soccer API (~100 ms, Akamai CDN, active/inactive status + club + PNG headshot)
 *   3) Transfermarkt live API (when online; auto circuit-breaks 2m on 502/timeout)
 *   4) TheSportsDB live v1 API (~66 ms, R2 CDN cutouts/thumbs + secondary cross-check)
 *
 * IMPORTANT:
 * - Strips HTML comments BEFORE parsing infobox lines (fixes entries preceded by editor notes).
 * - Uses [ \t]* instead of \s* so empty parameters NEVER swallow the next line.
 * - Parses <br>/(on loan from ...) inside current_club cleanly.
 * - Rejects Wikipedia disambiguation pages and resolves exact footballer titles.
 * - Never treats coaching/manager/director roles as active playing clubs.
 * - Arbitrates Wikipedia vs Transfermarkt using the fresher ISO update date.
 */
class WikipediaRepository(
    private val transfermarktRepo: TransfermarktRepository = TransfermarktRepository(),
    private val espnRepo: EspnSportsRepository = EspnSportsRepository()
) {

    private data class CachedProfile(val profile: WikiPlayerProfile, val fetchedAtMs: Long)
    private val client = PitchNetwork.apiClient
    private val profileCache = ConcurrentHashMap<String, CachedProfile>()

    fun clearCache() {
        profileCache.clear()
        transfermarktRepo.clearCache()
        espnRepo.clearCache()
    }

    suspend fun fetchPlayerProfile(
        playerName: String,
        preferredNationality: String? = null,
        includeTransfers: Boolean = false
    ): WikiPlayerProfile? =
        withContext(Dispatchers.IO) {
            val baseKey = FuzzyPlayerMatcher.normalize(playerName)
            val cacheKey = if (includeTransfers) "$baseKey|tr" else baseKey
            val nowMs = System.currentTimeMillis()
            profileCache[cacheKey]?.takeIf { nowMs - it.fetchedAtMs < CACHE_TTL_MS }?.let { cached ->
                Log.d(TAG, "Cache hit (0ms) for ${cached.profile.pageTitle} (transfers=$includeTransfers)")
                return@withContext cached.profile
            }
            if (!includeTransfers) {
                profileCache["$baseKey|tr"]?.takeIf { nowMs - it.fetchedAtMs < CACHE_TTL_MS }?.let { cached ->
                    return@withContext cached.profile
                }
            }

            // Use unambiguous Wikipedia title when a famous name has a disambiguation page
            val wikiLookupTitle = WIKI_TITLE_OVERRIDES[baseKey] ?: playerName

            try {
                coroutineScope {
                    // Fire ALL independent live sources simultaneously!
                    val summaryDeferred = async {
                        withTimeoutOrNull(5_000L) { runCatching { fetchSummary(wikiLookupTitle) }.getOrNull() }
                    }
                    val wikitextDeferred = async {
                        withTimeoutOrNull(6_000L) { runCatching { fetchWikitextExtractAndImage(wikiLookupTitle) }.getOrNull() }
                    }
                    val espnDeferred = async {
                        withTimeoutOrNull(4_500L) {
                            espnRepo.fetchPlayerProfile(playerName, preferredNationality)
                        }
                    }
                    val tmDeferred = async {
                        withTimeoutOrNull(5_000L) {
                            transfermarktRepo.fetchPlayerProfile(playerName, preferredNationality)
                        }
                    }
                    val sportsDbDeferred = async {
                        withTimeoutOrNull(3_500L) { fetchSportsDbProfile(playerName) }
                    }

                    val directSummary = summaryDeferred.await()
                    val directWiki = wikitextDeferred.await()
                    val espn = espnDeferred.await()
                    val tmProfile = tmDeferred.await()
                    val sportsDb = sportsDbDeferred.await()

                    // Resolve disambiguations / missing titles strictly to a REAL footballer infobox page
                    var summaryObj = directSummary?.takeIf { !it.isDisambiguation && isLikelyFootballer(it.description, it.extract) }
                    var wikiData = directWiki?.takeIf {
                        !it.isDisambiguation &&
                            it.wikitext != null &&
                            hasFootballerInfoboxOrBio(it.wikitext, it.introExtract.orEmpty())
                    }

                    if (wikiData == null) {
                        val fallbackTitle = runCatching {
                            searchFootballerTitle(playerName, preferredNationality)
                        }.getOrNull()
                        if (!fallbackTitle.isNullOrBlank()) {
                            val retryWiki = async {
                                withTimeoutOrNull(5_500L) { runCatching { fetchWikitextExtractAndImage(fallbackTitle) }.getOrNull() }
                            }
                            val retrySummary = async {
                                withTimeoutOrNull(4_500L) { runCatching { fetchSummary(fallbackTitle) }.getOrNull() }
                            }
                            wikiData = retryWiki.await()?.takeIf { !it.isDisambiguation && it.wikitext != null }
                            summaryObj = retrySummary.await()?.takeIf { !it.isDisambiguation } ?: summaryObj
                        }
                    }

                    if (wikiData == null && summaryObj != null) {
                        wikiData = withTimeoutOrNull(4_500L) {
                            runCatching { fetchWikitextExtractAndImage(summaryObj.title) }.getOrNull()
                        }?.takeIf { !it.isDisambiguation }
                    }

                    // Optionally fetch Transfermarkt's exact transfer list ONLY if TM is online
                    val tmTransfers = if (includeTransfers && tmProfile != null) {
                        withTimeoutOrNull(6_000L) {
                            transfermarktRepo.fetchTransferHistory(tmProfile.id)
                        }
                    } else null

                    if (wikiData == null && summaryObj == null && espn == null && tmProfile == null && sportsDb == null) {
                        return@coroutineScope null
                    }

                    // Keep clean user-facing name (don't display "(footballer, born 1980)")
                    val rawTitle = summaryObj?.title ?: wikiData?.resolvedTitle ?: tmProfile?.name ?: espn?.displayName ?: sportsDb?.fullName ?: playerName
                    val displayCanonicalName = rawTitle.replace(Regex("\\s*\\([^)]*(?:footballer|soccer)[^)]*\\)$", RegexOption.IGNORE_CASE), "").trim()
                        .ifBlank { playerName }

                    val parsed = wikiData?.wikitext?.let { parseInfobox(it) }
                    val todayLabel = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())
                    val fullExtract = wikiData?.introExtract?.takeIf { it.isNotBlank() }
                        ?: summaryObj?.extract.orEmpty()

                    // --- Guard against coaching / manager / director / executive roles ---
                    val wikiCurrentClubRaw = parsed?.currentClubRaw
                    val wikiCurrentIsNonPlayingRole = !wikiCurrentClubRaw.isNullOrBlank() &&
                        isNonPlayingRoleText(parsed.currentClubRoleNote ?: wikiCurrentClubRaw)
                    val wikiBioSaysRetired = isRetiredBioText(fullExtract) ||
                        (!parsed?.managerClubs.isNullOrEmpty() && parsed?.hasOngoingPlayingSpell != true)
                    val wikiBioSaysFreeAgent = !wikiBioSaysRetired && isFreeAgentBioText(fullExtract)

                    val wikiPlayingClubClean = if (!wikiCurrentIsNonPlayingRole && !wikiBioSaysRetired) {
                        parsed?.currentClub
                    } else null

                    val wikiHasExplicitLoan = !wikiCurrentIsNonPlayingRole && !wikiBioSaysRetired &&
                        (parsed?.isLoanInCurrentClub == true ||
                            (parsed?.clubs?.lastOrNull()?.let { isOngoingYears(it.years) && it.isLoan } == true))
                    val wikiLoanFromClub = parsed?.loanFromClub

                    val sdbStatusLower = sportsDb?.status.orEmpty().lowercase(Locale.US)
                    val sdbIsNonPlaying = listOf("coach", "manager", "retired", "deceased", "referee", "executive", "director")
                        .any { it in sdbStatusLower } ||
                        sportsDb?.currentTeam?.startsWith("_Retired", ignoreCase = true) == true
                    val sdbIsFreeAgent = sdbStatusLower.contains("free agent") ||
                        sportsDb?.currentTeam?.contains("Free Agent", ignoreCase = true) == true
                    val sdbPlayingTeam = sportsDb?.currentTeam
                        ?.takeIf {
                            !sdbIsNonPlaying &&
                                !sdbIsFreeAgent &&
                                it.isNotBlank() &&
                                !it.equals("No team", ignoreCase = true) &&
                                !isNonPlayingRoleText(it)
                        }

                    val espnPlayingClub = espn?.clubTeam?.takeIf {
                        espn.isActive && !espn.isRetired && !isNonPlayingRoleText(it)
                    }

                    // --- Freshness comparison: Wikipedia vs Transfermarkt ---
                    val wikiDate = listOfNotNull(
                        wikiData?.revisionTimestamp?.take(10),
                        summaryObj?.timestamp?.take(10)
                    ).maxOrNull().orEmpty()
                    val tmDate = tmProfile?.updatedAt?.take(10).orEmpty()
                    val preferTmOverWiki = tmProfile != null && tmDate.isNotBlank() &&
                        (wikiDate.isBlank() || tmDate > wikiDate)

                    val isDeceased = tmProfile?.isDeceased == true || !parsed?.deathDate.isNullOrBlank()
                    val currentYear = Calendar.getInstance().get(Calendar.YEAR)
                    val computedLiveAge = parsed?.ageYears ?: tmProfile?.age ?: sportsDb?.birthDate?.let(::parseIsoAge)
                    val lastSpellYear = parsed?.clubs?.mapNotNull { extractLatestYear(it.years) }?.maxOrNull()
                    val playedRecentlyWithoutRetirementText = !wikiBioSaysRetired &&
                        parsed?.managerClubs.isNullOrEmpty() &&
                        !wikiCurrentIsNonPlayingRole &&
                        lastSpellYear != null &&
                        lastSpellYear >= currentYear - 1 &&
                        (computedLiveAge == null || computedLiveAge < 36)

                    val isRetired: Boolean = when {
                        isDeceased -> true
                        // Explicit live Wikipedia "former/retired footballer" or coaching-only status
                        wikiBioSaysRetired && !preferTmOverWiki -> true
                        // Fresh Transfermarkt retired flag
                        tmProfile?.isRetired == true -> true
                        // Explicit free agent on Wikipedia should NEVER be mislabeled Retired!
                        wikiBioSaysFreeAgent -> false
                        // Explicit active current club on Wikipedia
                        !wikiPlayingClubClean.isNullOrBlank() -> false
                        // Active on Transfermarkt
                        tmProfile != null && !tmProfile.isRetired && !tmProfile.currentClub.isNullOrBlank() -> false
                        // ESPN explicitly retired/inactive when Wiki has no ongoing club
                        espn?.isRetired == true -> true
                        sdbStatusLower.contains("retired") || sdbStatusLower.contains("deceased") -> true
                        // Active-aged player who played in 2025/2026 with no retirement text (e.g. Raheem Sterling) is unattached/free agent, NOT retired!
                        playedRecentlyWithoutRetirementText -> false
                        // All senior club spells have closed end years & no active club & not free agent
                        !parsed?.clubs.isNullOrEmpty() && parsed?.hasOngoingPlayingSpell != true -> true
                        espn != null && !espn.isActive -> true
                        sdbIsNonPlaying -> true
                        else -> false
                    }

                    val isFreeAgent: Boolean = !isRetired && when {
                        wikiBioSaysFreeAgent && !preferTmOverWiki -> true
                        tmProfile?.isFreeAgent == true && (preferTmOverWiki || wikiPlayingClubClean.isNullOrBlank()) -> true
                        wikiPlayingClubClean.isNullOrBlank() && parsed?.currentClubRaw.isNullOrBlank() && sdbIsFreeAgent -> true
                        wikiPlayingClubClean.isNullOrBlank() && playedRecentlyWithoutRetirementText -> true
                        else -> false
                    }

                    val liveCurrentClub: String? = when {
                        isRetired || isFreeAgent -> null
                        preferTmOverWiki && !tmProfile?.currentClub.isNullOrBlank() -> tmProfile!!.currentClub
                        // Wikipedia infobox is edited daily and explicitly tracks loans/transfers
                        !wikiPlayingClubClean.isNullOrBlank() -> wikiPlayingClubClean
                        tmProfile != null && !tmProfile.currentClub.isNullOrBlank() -> tmProfile.currentClub
                        !espnPlayingClub.isNullOrBlank() -> espnPlayingClub
                        !sdbPlayingTeam.isNullOrBlank() -> sdbPlayingTeam
                        else -> null
                    }

                    // Determine current loan status & parent club accurately
                    val isCurrentlyOnLoan: Boolean = when {
                        isRetired || isFreeAgent -> false
                        preferTmOverWiki && tmTransfers != null -> tmTransfers.isCurrentlyOnLoan
                        wikiHasExplicitLoan -> true
                        tmTransfers != null -> tmTransfers.isCurrentlyOnLoan
                        else -> false
                    }

                    val parentClubIfLoaned: String? = if (isCurrentlyOnLoan) {
                        wikiLoanFromClub
                    } else null

                    // Verify senior club list: merge Wikipedia's complete senior infobox (including reserve/loans)
                    // with Transfermarkt transfers when fresher and richer, formatting open spells as "YYYY–Present"
                    val rawVerifiedClubs: List<ClubStep> = when {
                        preferTmOverWiki && tmTransfers != null && tmTransfers.seniorClubs.size >= 2 -> tmTransfers.seniorClubs
                        !parsed?.clubs.isNullOrEmpty() -> parsed!!.clubs
                        tmTransfers != null && tmTransfers.seniorClubs.isNotEmpty() -> tmTransfers.seniorClubs
                        else -> emptyList()
                    }
                    val verifiedClubs: List<ClubStep> = rawVerifiedClubs.mapIndexed { idx, step ->
                        val displayYears = if (step.years.endsWith("–") || step.years.endsWith("-")) {
                            "${step.years.dropLast(1)}–Present"
                        } else step.years
                        step.copy(order = idx + 1, years = displayYears)
                    }

                    val lastClubBeforeRetiring: String? = when {
                        !isRetired && !isFreeAgent -> null
                        !tmProfile?.lastClubBeforeRetirement.isNullOrBlank() -> tmProfile!!.lastClubBeforeRetirement
                        !parsed?.clubs.isNullOrEmpty() -> parsed!!.clubs.last().clubName
                        !espn?.clubTeam.isNullOrBlank() -> espn!!.clubTeam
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

                    val derivedEra = when {
                        isDeceased -> "Deceased / Historic"
                        isRetired -> {
                            val since = tmProfile?.retiredSince?.take(4)
                            if (!since.isNullOrBlank()) "Retired (since $since)" else "Retired"
                        }
                        isFreeAgent -> "Free Agent (as of $todayLabel)"
                        !liveCurrentClub.isNullOrBlank() -> "Active (as of $todayLabel)"
                        else -> null
                    }

                    // Separate CURRENT playing club vs FORMER clubs cleanly
                    val formerClubs = verifiedClubs.filter { step ->
                        val isOngoingCurrent = !isRetired && !isFreeAgent &&
                            isOngoingYears(step.years) &&
                            !liveCurrentClub.isNullOrBlank() &&
                            clubsRoughlyMatch(step.clubName, liveCurrentClub)
                        !isOngoingCurrent
                    }

                    val livePosition = parsed?.position ?: tmProfile?.positionMain ?: espn?.position ?: sportsDb?.position
                    val liveBirthDate = parsed?.birthDate ?: tmProfile?.dateOfBirth ?: sportsDb?.birthDate
                    val liveAge = parsed?.ageYears ?: tmProfile?.age ?: sportsDb?.birthDate?.let(::parseIsoAge)
                    val liveNationality = tmProfile?.citizenships?.joinToString(" / ")?.takeIf { it.isNotBlank() }
                        ?: sportsDb?.nationality
                        ?: espn?.citizenship
                    val liveHeight = parsed?.height ?: tmProfile?.heightCm?.let { "$it cm" }

                    val sourcesList = buildList {
                        if (parsed != null || summaryObj != null) add("Wikipedia")
                        if (espn != null) add("ESPN")
                        if (tmProfile != null) add("Transfermarkt")
                        if (sportsDb != null) add("TheSportsDB")
                    }
                    val sourcesUsed = sourcesList.joinToString(" + ")

                    val latestDate = listOfNotNull(
                        wikiDate.takeIf { it.isNotBlank() },
                        tmDate.takeIf { it.isNotBlank() }
                    ).maxOrNull() ?: todayLabel

                    // Collect ALL distinct exact portrait URLs across independent CDNs
                    val candidateImages = buildList {
                        sportsDb?.thumbUrl?.let(::add)
                        sportsDb?.cutoutUrl?.let(::add)
                        espn?.headshotUrl?.let(::add)
                        tmProfile?.imageUrl?.let(::add)
                        wikiData?.imageUrl?.let(::add)
                        summaryObj?.thumbnailUrl?.let(::add)
                        summaryObj?.originalUrl?.let(::add)
                    }
                        .map { it.trim() }
                        .filter { isSupportedImageUrl(it) }
                        .distinct()

                    val factCard = buildString {
                        appendLine("VERIFIED LIVE SOURCES ($sourcesUsed | updated $latestDate | today $todayLabel):")
                        appendLine("NAME: $displayCanonicalName")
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
                                appendLine("CURRENT PLAYING CLUB RIGHT NOW: NONE (CURRENTLY A FREE AGENT / UNATTACHED)")
                                if (!lastClubBeforeRetiring.isNullOrBlank()) {
                                    appendLine("MOST RECENT CLUB: $lastClubBeforeRetiring")
                                }
                                appendLine("IS CURRENTLY ON LOAN?: NO")
                            }
                            !liveCurrentClub.isNullOrBlank() -> {
                                val loanTag = if (isCurrentlyOnLoan) {
                                    if (!parentClubIfLoaned.isNullOrBlank()) " (ON LOAN from $parentClubIfLoaned)"
                                    else " (ON LOAN)"
                                } else " (PERMANENT — NOT on loan)"
                                appendLine("CURRENT PLAYING CLUB RIGHT NOW: $liveCurrentClub$loanTag")
                                if (!parentClubIfLoaned.isNullOrBlank()) {
                                    appendLine("PARENT CLUB (contracted to while on loan): $parentClubIfLoaned")
                                }
                                if (!tmProfile?.clubJoined.isNullOrBlank()) {
                                    appendLine("JOINED CURRENT CLUB: ${tmProfile.clubJoined}")
                                }
                                if (!tmProfile?.contractExpires.isNullOrBlank()) {
                                    appendLine("CONTRACT EXPIRES: ${tmProfile.contractExpires}")
                                }
                                appendLine("IS CURRENTLY ON LOAN?: ${if (isCurrentlyOnLoan) "YES" else "NO"}")
                                if (!espnPlayingClub.isNullOrBlank() && clubsRoughlyMatch(espnPlayingClub, liveCurrentClub)) {
                                    appendLine("ESPN CROSS-CHECK: Confirmed at $espnPlayingClub")
                                }
                            }
                        }
                        if (!coachingRoleNote.isNullOrBlank()) {
                            appendLine("NON-PLAYING / COACHING ROLE (NOT his playing club! Do NOT answer YES to 'Does he play for this club?'): $coachingRoleNote")
                        }
                        val shirtNo = parsed?.clubNumber ?: tmProfile?.shirtNumber ?: espn?.jersey
                        if (!shirtNo.isNullOrBlank() && !isRetired && !isFreeAgent) {
                            appendLine("CURRENT SHIRT NUMBER: $shirtNo")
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
                        val recentSpells = verifiedClubs.filter {
                            it.years.contains("2025") || it.years.contains("2026") || it.years.contains("Present", ignoreCase = true)
                        }
                        if (recentSpells.isNotEmpty()) {
                            append("RECENT 2025-2026 SPELLS: ")
                            appendLine(
                                recentSpells.joinToString(" -> ") {
                                    "${it.clubName} (${it.years}${if (it.isLoan) ", loan" else ""})"
                                }
                            )
                        }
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
                            append(fullExtract.take(1600))
                        }
                    }.trim()

                    Log.d(
                        TAG,
                        "Verified $displayCanonicalName | club=$liveCurrentClub | loan=$isCurrentlyOnLoan (from=$parentClubIfLoaned) | freeAgent=$isFreeAgent | retired=$isRetired | clubs=${verifiedClubs.size} | sources=$sourcesUsed | rev=$latestDate"
                    )

                    val displayClub = when {
                        isRetired -> if (!lastClubBeforeRetiring.isNullOrBlank()) "Retired (Last: $lastClubBeforeRetiring)" else "Retired"
                        isFreeAgent -> if (!lastClubBeforeRetiring.isNullOrBlank()) "Free Agent (Last: $lastClubBeforeRetiring)" else "Free Agent"
                        isCurrentlyOnLoan && !liveCurrentClub.isNullOrBlank() ->
                            if (!parentClubIfLoaned.isNullOrBlank()) "$liveCurrentClub (loan from $parentClubIfLoaned)"
                            else "$liveCurrentClub (on loan)"
                        !liveCurrentClub.isNullOrBlank() -> liveCurrentClub
                        else -> null
                    }

                    val profile = WikiPlayerProfile(
                        pageTitle = displayCanonicalName,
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

                    val entry = CachedProfile(profile, System.currentTimeMillis())
                    profileCache[cacheKey] = entry
                    val canonicalKey = FuzzyPlayerMatcher.normalize(displayCanonicalName)
                    if (canonicalKey.isNotBlank()) {
                        profileCache[if (includeTransfers) "$canonicalKey|tr" else canonicalKey] = entry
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
            val baseKey = FuzzyPlayerMatcher.normalize(playerName)
            val wikiTitle = WIKI_TITLE_OVERRIDES[baseKey] ?: playerName
            coroutineScope {
                val sdb = async {
                    withTimeoutOrNull(3_500L) { fetchSportsDbProfile(playerName) }
                }
                val espn = async {
                    withTimeoutOrNull(3_500L) { espnRepo.fetchPlayerProfile(playerName)?.headshotUrl }
                }
                val tm = async {
                    withTimeoutOrNull(4_000L) { transfermarktRepo.fetchPlayerProfile(playerName)?.imageUrl }
                }
                val wiki = async {
                    withTimeoutOrNull(4_500L) {
                        val direct = runCatching { fetchSummary(wikiTitle) }.getOrNull()
                        val resolved = if (direct != null && !direct.isDisambiguation && isLikelyFootballer(direct.description, direct.extract)) {
                            direct
                        } else {
                            val title = runCatching { searchFootballerTitle(playerName, null) }.getOrNull()
                            if (title != null) runCatching { fetchSummary(title) }.getOrNull() ?: direct else direct
                        }
                        listOfNotNull(resolved?.thumbnailUrl, resolved?.originalUrl)
                    }.orEmpty()
                }
                val sdbProfile = sdb.await()
                val espnImg = espn.await()
                val tmImg = tm.await()
                (listOfNotNull(sdbProfile?.thumbUrl, sdbProfile?.cutoutUrl, espnImg, tmImg) + wiki.await())
                    .map { it.trim() }
                    .filter { isSupportedImageUrl(it) }
                    .distinct()
            }
        }

    private fun isOngoingYears(years: String): Boolean {
        val trimmed = years.trim()
        return trimmed.endsWith("–") ||
            trimmed.endsWith("-") ||
            trimmed.endsWith("Present", ignoreCase = true)
    }

    private fun extractLatestYear(years: String): Int? =
        Regex("(19|20)\\d{2}").findAll(years).mapNotNull { it.value.toIntOrNull() }.maxOrNull()

    private fun clubsRoughlyMatch(a: String, b: String): Boolean {
        val na = FuzzyPlayerMatcher.normalize(a)
        val nb = FuzzyPlayerMatcher.normalize(b)
        if (na.isBlank() || nb.isBlank()) return false
        return na == nb || na.contains(nb) || nb.contains(na)
    }

    private fun isNonPlayingRoleText(raw: String): Boolean {
        val lower = raw.lowercase(Locale.US)
        if (NON_PLAYING_ROLE_KEYWORDS.any { it in lower }) return true
        // Catch parenthetical non-playing titles like "(Director of ...)" or "(Ambassador)"
        val parenMatches = Regex("\\(([^)]+)\\)").findAll(lower)
        for (m in parenMatches) {
            val inner = m.groupValues[1].trim()
            val isPlayingNote = inner.contains("loan") || inner.contains("captain") || inner.contains("player")
            if (!isPlayingNote && listOf("coach", "manager", "director", "president", "scout", "advisor", "relations", "executive", "owner", "chair", "interim", "caretaker", "youth", "academy", "head of").any { it in inner }) {
                return true
            }
        }
        return false
    }

    private fun isRetiredBioText(extract: String): Boolean {
        val lead = extract.lowercase(Locale.US).take(420)
        return listOf(
            "former professional footballer",
            "former footballer",
            "former soccer player",
            "former professional soccer player",
            "retired professional footballer",
            "retired footballer",
            "retired soccer player",
            "is a former ",
            "and former player",
            "football manager and former",
            "football coach and former",
            "football pundit and former",
            "football executive and former"
        ).any { it in lead }
    }

    private fun isFreeAgentBioText(extract: String): Boolean {
        val lead = extract.lowercase(Locale.US).take(420)
        return listOf(
            "currently a free agent",
            "is a free agent",
            "currently without a club",
            "is currently unattached",
            "unattached professional footballer"
        ).any { it in lead }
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
        val timestamp: String?,
        val isDisambiguation: Boolean
    )

    private fun fetchSummary(title: String): SummaryResult? {
        val encoded = URLEncoder.encode(title.trim().replace(' ', '_'), "UTF-8")
        val url = "https://en.wikipedia.org/api/rest_v1/page/summary/$encoded"
        val body = executeGet(url) ?: return null
        val json = JSONObject(body)
        val isDisambig = json.optString("type") == "disambiguation" ||
            json.optString("extract").contains("may refer to:", ignoreCase = true)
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
            timestamp = timestamp,
            isDisambiguation = isDisambig
        )
    }

    private fun searchFootballerTitle(playerName: String, preferredNationality: String?): String? {
        val natPart = preferredNationality?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        val query = URLEncoder.encode("$playerName$natPart footballer", "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$query&format=json&srlimit=5"
        val body = executeGet(url) ?: return null
        val arr = JSONObject(body)
            .optJSONObject("query")
            ?.optJSONArray("search") ?: return null
        val normTarget = FuzzyPlayerMatcher.normalize(playerName)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title")
            val snippet = item.optString("snippet").lowercase(Locale.US)
            if (snippet.contains("may refer to:")) continue
            val normTitle = FuzzyPlayerMatcher.normalize(title)
            val looksRelevant = normTitle.contains(normTarget) || normTarget.contains(normTitle)
            if (looksRelevant && isLikelyFootballer(snippet, snippet)) return title
        }
        return arr.optJSONObject(0)?.optString("title")?.takeIf { it.isNotBlank() }
    }

    private data class WikitextExtractImageResult(
        val resolvedTitle: String?,
        val wikitext: String?,
        val introExtract: String?,
        val imageUrl: String?,
        val revisionTimestamp: String?,
        val isDisambiguation: Boolean
    )

    private fun fetchWikitextExtractAndImage(title: String): WikitextExtractImageResult? {
        val encoded = URLEncoder.encode(title, "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query" +
            "&prop=revisions%7Cpageimages%7Cextracts%7Cpageprops" +
            "&ppprop=disambiguation" +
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
        val pageProps = page.optJSONObject("pageprops")
        val imageUrl = page.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }
        val introExtract = page.optString("extract").takeIf { it.isNotBlank() }
        val rev = page.optJSONArray("revisions")?.optJSONObject(0)
        val revisionTimestamp = rev?.optString("timestamp")?.takeIf { it.isNotBlank() }
        val wikitext = rev
            ?.optJSONObject("slots")
            ?.optJSONObject("main")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
        val isDisambig = (pageProps != null && pageProps.has("disambiguation")) ||
            introExtract?.contains("may refer to:", ignoreCase = true) == true ||
            wikitext?.contains("{{disambig", ignoreCase = true) == true
        return WikitextExtractImageResult(resolvedTitle, wikitext, introExtract, imageUrl, revisionTimestamp, isDisambig)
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
        if (combined.contains("may refer to:") || combined.contains("given name")) return false
        return listOf("football", "soccer", "striker", "midfielder", "defender", "goalkeeper", "winger", "forward")
            .any { it in combined }
    }

    private fun hasFootballerInfoboxOrBio(wikitext: String, extract: String): Boolean {
        val wtLower = wikitext.lowercase(Locale.US)
        if (wtLower.contains("{{infobox football")) return true
        if (extract.contains("may refer to:", ignoreCase = true) || extract.contains("given name", ignoreCase = true)) {
            return false
        }
        return isLikelyFootballer(wtLower.take(1200), extract)
    }

    // --- Modern + Legacy Wikipedia Infobox Parser ---

    data class ParsedInfobox(
        val currentClubRaw: String?,
        val currentClub: String?,
        val currentClubRoleNote: String?,
        val isLoanInCurrentClub: Boolean,
        val loanFromClub: String?,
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
        // CRITICAL: Strip HTML comments FIRST so editor notes before `| years5 =` never break line matching!
        val cleanWikitext = wikitext
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

        val params = mutableMapOf<String, String>()
        // CRITICAL: Use [ \t]* (NOT \s*) so blank `| current_club =` lines NEVER swallow the next line!
        val paramRegex = Regex("^[ \\t]*\\|[ \\t]*([a-zA-Z0-9_]+)[ \\t]*=[ \\t]*(.*)$", RegexOption.MULTILINE)
        for (match in paramRegex.findAll(cleanWikitext)) {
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
        for (i in 1..30) {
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

        val hasOngoingPlayingSpell = clubs.any { isOngoingYears(it.years) }

        // Parse current_club cleanly handling `<br>(on loan from X)` and `(manager)` / `(Director of ...)`
        val cleanedCurrentFull = currentClubRaw?.let(::cleanWikiValue).orEmpty()
        val isLoanInCurrentClub = cleanedCurrentFull.contains("on loan", ignoreCase = true)
        val loanFromMatch = Regex("on\\s+loan\\s+from\\s+([^)]+)", RegexOption.IGNORE_CASE)
            .find(cleanedCurrentFull)
        val loanFromClub = loanFromMatch?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

        val currentClubRoleNote = if (isNonPlayingRoleText(cleanedCurrentFull)) cleanedCurrentFull else null

        val primaryCurrentClubName = cleanedCurrentFull
            .replace(Regex("\\s*\\(on\\s+loan[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(loan\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(captain\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(vice-captain\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        val parsedCurrentClub = primaryCurrentClubName
            .takeIf {
                it.isNotBlank() &&
                    !it.equals("None", ignoreCase = true) &&
                    !it.equals("Free agent", ignoreCase = true) &&
                    !it.equals("Unattached", ignoreCase = true) &&
                    !it.equals("Retired", ignoreCase = true) &&
                    !isNonPlayingRoleText(cleanedCurrentFull)
            }
            ?: clubs.lastOrNull { isOngoingYears(it.years) }?.clubName

        val computedAge = if (birthInfo != null && deathInfo == null) {
            calculateAge(birthInfo.year, birthInfo.month, birthInfo.day)
        } else null

        return ParsedInfobox(
            currentClubRaw = currentClubRaw,
            currentClub = parsedCurrentClub,
            currentClubRoleNote = currentClubRoleNote,
            isLoanInCurrentClub = isLoanInCurrentClub,
            loanFromClub = loanFromClub,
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
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\{\\{nowrap\\|([^}]+)}}", RegexOption.IGNORE_CASE), "$1")
            .replace(Regex("\\{\\{flagicon\\|[^}]+}}", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\{\\{[^}]*}}"), "")
            .replace(Regex("\\[\\[:?[a-z]{2}:[^|\\]]*\\|([^\\]]+)]]"), "$1")
            .replace(Regex("\\[\\[[^|\\]]*\\|([^\\]]+)]]"), "$1")
            .replace(Regex("\\[\\[([^\\]]+)]]"), "$1")
            .replace("'''", "")
            .replace("''", "")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private companion object {
        const val CACHE_TTL_MS = 10L * 60L * 1_000L

        /** Explicit Wikipedia page overrides for globally famous names that hit disambiguation pages. */
        val WIKI_TITLE_OVERRIDES = mapOf(
            "xavi" to "Xavi (footballer, born 1980)",
            "gavi" to "Gavi (footballer)",
            "luis suarez" to "Luis Suárez (Uruguayan footballer)",
            "marcelo" to "Marcelo (footballer, born 1988)",
            "rodri" to "Rodri (footballer, born 1996)",
            "ronaldo nazario" to "Ronaldo (Brazilian footballer)",
            "kaka" to "Kaká",
            "pele" to "Pelé",
            "cafu" to "Cafu"
        )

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
            "director of relations",
            "international football",
            "club director",
            "(director",
            "president",
            "chairman",
            "owner",
            "ambassador",
            "scout",
            "analyst",
            "executive",
            "pundit",
            "advisor",
            "consultant",
            "commentator",
            "head of"
        )
    }
}
