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

private const val TAG = "WikipediaRepo"

/**
 * Fetches live, up-to-date footballer biographies, portraits, exact ages, current clubs,
 * and verified senior career histories from Wikipedia's REST/MediaWiki APIs plus
 * TheSportsDB R2 CDN portraits as an independent high-reliability photo source.
 *
 * IMPORTANT: Never rewrites thumb.wikimedia.org width paths (arbitrary widths return HTTP 400).
 * Always uses exact unmodified URLs returned by the APIs.
 */
class WikipediaRepository {

    private val client = PitchNetwork.apiClient

    suspend fun fetchPlayerProfile(playerName: String): WikiPlayerProfile? =
        withContext(Dispatchers.IO) {
            try {
                // Run TheSportsDB portrait lookup in parallel with Wikipedia lookup so we have
                // an independent Cloudflare R2 CDN photo ready alongside Wikimedia URLs.
                coroutineScope {
                    val sportsDbDeferred = async {
                        withTimeoutOrNull(4_000L) {
                            fetchSportsDbPortraitUrls(playerName)
                        }.orEmpty()
                    }

                    // 1. Direct summary lookup with footballer search fallback for aliases/disambiguations
                    val direct = runCatching { fetchSummary(playerName) }.getOrNull()
                    val resolvedTitle = when {
                        direct != null && isLikelyFootballer(direct.description, direct.extract) -> direct.title
                        else -> runCatching { searchFootballerTitle(playerName) }.getOrNull() ?: direct?.title
                    }

                    val summaryObj = if (resolvedTitle != null) {
                        if (direct != null && direct.title.equals(resolvedTitle, ignoreCase = true)) {
                            direct
                        } else {
                            runCatching { fetchSummary(resolvedTitle) }.getOrNull() ?: direct
                        }
                    } else {
                        null
                    }

                    // If Wikipedia completely failed/timed out, still check if TheSportsDB returned portraits!
                    if (summaryObj == null) {
                        val sdbUrls = sportsDbDeferred.await()
                        if (sdbUrls.isEmpty()) return@coroutineScope null
                        return@coroutineScope WikiPlayerProfile(
                            pageTitle = playerName,
                            summary = "",
                            imageUrl = sdbUrls.firstOrNull(),
                            fallbackImageUrl = sdbUrls.getOrNull(1),
                            imageUrls = sdbUrls,
                            pageUrl = "",
                            infoboxFactCard = "",
                            currentClub = null,
                            position = null,
                            era = null,
                            verifiedClubs = emptyList()
                        )
                    }

                    // 2. Fetch live lead wikitext (infobox with current_club, birth_date, clubs1..20) + 500px exact thumbnail
                    val wikiData = runCatching { fetchWikitextExtractAndImage(summaryObj.title) }.getOrNull()
                    val parsed = wikiData?.wikitext?.let { parseInfobox(it) }

                    // Also wait (briefly) for TheSportsDB cutout/thumb URLs
                    val sportsDbUrls = sportsDbDeferred.await()

                    // Collect ALL distinct valid exact image URLs across independent CDNs:
                    // 1) TheSportsDB R2 CDN (cutout PNG / thumb JPEG — zero Wikimedia bot/IP blocking!)
                    // 2) Wikipedia 500px thumbnail (thumb.wikimedia.org)
                    // 3) Wikipedia 330px summary thumbnail (thumb.wikimedia.org)
                    // 4) Wikipedia unscaled original (upload.wikimedia.org — different host!)
                    val candidateImages = buildList {
                        addAll(sportsDbUrls)
                        wikiData?.imageUrl?.let(::add)
                        summaryObj.thumbnailUrl?.let(::add)
                        summaryObj.originalUrl?.let(::add)
                    }
                        .map { it.trim() }
                        .filter { isSupportedImageUrl(it) }
                        .distinct()

                    val primaryImage = candidateImages.firstOrNull()
                    val fallbackImage = candidateImages.getOrNull(1)

                    val fullExtract = wikiData?.introExtract?.takeIf { it.isNotBlank() } ?: summaryObj.extract
                    val todayLabel = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())

                    val derivedEra = when {
                        !parsed?.deathDate.isNullOrBlank() -> "Deceased / Historic"
                        !parsed?.currentClub.isNullOrBlank() -> "Active ($todayLabel)"
                        parsed?.clubs?.lastOrNull()?.years?.let { it.endsWith("–") || it.endsWith("-") } == true -> "Active ($todayLabel)"
                        parsed?.clubs?.isNotEmpty() == true -> "Retired"
                        else -> null
                    }

                    val factCard = buildString {
                        appendLine("LIVE WIKIPEDIA (${summaryObj.title}, checked $todayLabel):")
                        if (!parsed?.birthDate.isNullOrBlank()) {
                            val ageStr = parsed?.ageYears?.let { " (Age: $it)" }.orEmpty()
                            appendLine("Born: ${parsed?.birthDate}$ageStr")
                        }
                        if (!parsed?.deathDate.isNullOrBlank()) {
                            appendLine("Died: ${parsed?.deathDate}")
                        }
                        if (!derivedEra.isNullOrBlank()) appendLine("Status: $derivedEra")
                        if (!parsed?.currentClub.isNullOrBlank()) appendLine("Current club: ${parsed?.currentClub}")
                        if (!parsed?.clubNumber.isNullOrBlank()) appendLine("Shirt number: ${parsed?.clubNumber}")
                        if (!parsed?.position.isNullOrBlank()) appendLine("Position: ${parsed?.position}")
                        if (!parsed?.height.isNullOrBlank()) appendLine("Height: ${parsed?.height}")
                        if (!parsed?.clubs.isNullOrEmpty()) {
                            append("Senior clubs: ")
                            appendLine(
                                parsed!!.clubs.joinToString(" -> ") {
                                    "${it.clubName} (${it.years}${if (it.isLoan) ", loan" else ""})"
                                }
                            )
                        }
                        if (!parsed?.nationalTeams.isNullOrEmpty()) {
                            appendLine("National teams: ${parsed!!.nationalTeams.joinToString(", ")}")
                        }
                        if (fullExtract.isNotBlank()) {
                            append("Intro: ")
                            append(fullExtract.take(1400))
                        }
                    }.trim()

                    Log.d(
                        TAG,
                        "Loaded ${summaryObj.title} | club=${parsed?.currentClub} | imgs=${candidateImages.size} (sdb=${sportsDbUrls.size}) | clubs=${parsed?.clubs?.size ?: 0}"
                    )

                    WikiPlayerProfile(
                        pageTitle = summaryObj.title,
                        summary = fullExtract,
                        imageUrl = primaryImage,
                        fallbackImageUrl = fallbackImage,
                        imageUrls = candidateImages,
                        pageUrl = summaryObj.pageUrl,
                        infoboxFactCard = factCard,
                        currentClub = parsed?.currentClub,
                        position = parsed?.position,
                        era = derivedEra,
                        verifiedClubs = parsed?.clubs.orEmpty()
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Wikipedia lookup failed for $playerName", e)
                null
            }
        }

    /**
     * Lightweight parallel portrait-only lookup used as a fast backup if the initial
     * profile lookup timed out or returned no image URLs.
     */
    suspend fun fetchPortraitUrlsOnly(playerName: String): List<String> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val sdb = async {
                    withTimeoutOrNull(4_500L) { fetchSportsDbPortraitUrls(playerName) }.orEmpty()
                }
                val wiki = async {
                    withTimeoutOrNull(5_500L) {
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
                (sdb.await() + wiki.await())
                    .map { it.trim() }
                    .filter { isSupportedImageUrl(it) }
                    .distinct()
            }
        }

    /**
     * Queries TheSportsDB free public v1 API (key 123) for verified Soccer player cutouts/photos
     * hosted on Cloudflare R2 CDN (r2.thesportsdb.com). Strictly matches sport == "Soccer"
     * and normalized player name to avoid false matches (e.g. "Bryan Pele" for "Pelé").
     */
    private fun fetchSportsDbPortraitUrls(playerName: String): List<String> {
        return try {
            val normalizedTarget = FuzzyPlayerMatcher.normalize(playerName)
            if (normalizedTarget.isBlank()) return emptyList()
            val query = URLEncoder.encode(playerName.trim(), "UTF-8")
            val url = "https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=$query"
            val body = executeGet(url) ?: return emptyList()
            val arr = JSONObject(body).optJSONArray("player") ?: return emptyList()

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sport = obj.optString("strSport")
                if (!sport.equals("Soccer", ignoreCase = true)) continue
                val candidateName = obj.optString("strPlayer")
                val normalizedCandidate = FuzzyPlayerMatcher.normalize(candidateName)
                val isExactOrClose = normalizedCandidate == normalizedTarget ||
                    FuzzyPlayerMatcher.normalizedSimilarity(normalizedCandidate, normalizedTarget) >= 0.88
                if (!isExactOrClose) continue

                val cutout = obj.optString("strCutout").takeIf { it.isNotBlank() && it != "null" }
                val thumb = obj.optString("strThumb").takeIf { it.isNotBlank() && it != "null" }
                val found = listOfNotNull(thumb, cutout).filter { isSupportedImageUrl(it) }
                if (found.isNotEmpty()) {
                    Log.d(TAG, "TheSportsDB matched $candidateName -> ${found.size} R2 image(s)")
                    return found
                }
            }
            emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "TheSportsDB lookup failed for $playerName: ${e.message}")
            emptyList()
        }
    }

    private data class SummaryResult(
        val title: String,
        val description: String,
        val extract: String,
        val thumbnailUrl: String?,
        val originalUrl: String?,
        val pageUrl: String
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
            pageUrl = pageUrl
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
        val wikitext: String?,
        val introExtract: String?,
        val imageUrl: String?
    )

    private fun fetchWikitextExtractAndImage(title: String): WikitextExtractImageResult? {
        val encoded = URLEncoder.encode(title, "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query" +
            "&prop=revisions%7Cpageimages%7Cextracts" +
            "&titles=$encoded" +
            "&rvprop=content&rvsection=0&rvslots=main" +
            "&pithumbsize=500" +
            "&exintro=1&explaintext=1" +
            "&redirects=1&format=json&formatversion=2"
        val body = executeGet(url) ?: return null
        val pages = JSONObject(body).optJSONObject("query")?.optJSONArray("pages") ?: return null
        val page = pages.optJSONObject(0) ?: return null
        if (page.optBoolean("missing", false)) return null
        val imageUrl = page.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }
        val introExtract = page.optString("extract").takeIf { it.isNotBlank() }
        val wikitext = page.optJSONArray("revisions")
            ?.optJSONObject(0)
            ?.optJSONObject("slots")
            ?.optJSONObject("main")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
        return WikitextExtractImageResult(wikitext, introExtract, imageUrl)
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

    // --- Modern + Legacy Wikipedia Infobox Parser (handles underscores like current_club & national_team1) ---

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
        for (i in 1..6) {
            val rawTeam = params["national_team$i"] ?: params["nationalteam$i"] ?: continue
            val clean = cleanWikiValue(rawTeam)
            if (clean.isNotBlank()) nationalTeams.add(clean)
        }

        val clubs = mutableListOf<ClubStep>()
        for (i in 1..20) {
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

        val parsedCurrentClub = currentClubRaw?.let(::cleanWikiValue)?.takeIf { it.isNotBlank() }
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
