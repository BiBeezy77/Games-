package com.example.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "EspnSportsRepo"
private const val ESPN_SEARCH_URL = "https://site.web.api.espn.com/apis/common/v3/search"
private const val ESPN_ATHLETE_URL = "https://site.web.api.espn.com/apis/common/v3/sports/soccer/athletes"

data class EspnPlayerProfile(
    val id: String,
    val displayName: String,
    val clubTeam: String?,
    val isActive: Boolean,
    val isRetired: Boolean,
    val position: String?,
    val jersey: String?,
    val headshotUrl: String?,
    val citizenship: String?
)

/**
 * Fast, reliable backup & cross-check client backed by ESPN's public soccer API (Akamai CDN).
 * Provides real-time active/inactive status, current club team (filtering out national teams),
 * position, jersey number, and clean PNG headshots with ~100ms latency.
 */
class EspnSportsRepository {

    private val client = PitchNetwork.apiClient
    private val cache = ConcurrentHashMap<String, EspnPlayerProfile>()

    fun clearCache() {
        cache.clear()
    }

    suspend fun fetchPlayerProfile(
        playerName: String,
        preferredNationality: String? = null
    ): EspnPlayerProfile? = withContext(Dispatchers.IO) {
        val cacheKey = FuzzyPlayerMatcher.normalize(playerName)
        if (cacheKey.isBlank()) return@withContext null
        cache[cacheKey]?.let { return@withContext it }

        try {
            val encoded = URLEncoder.encode(playerName.trim(), "UTF-8")
            val searchUrl = "$ESPN_SEARCH_URL?query=$encoded&limit=5&type=player&sport=soccer"
            val searchBody = executeGet(searchUrl) ?: return@withContext null
            val items = JSONObject(searchBody).optJSONArray("items") ?: return@withContext null

            val normTarget = FuzzyPlayerMatcher.normalize(playerName)
            val targetTokens = normTarget.split(" ").filter { it.isNotBlank() }.sorted()
            val normNat = preferredNationality?.let(FuzzyPlayerMatcher::normalize).orEmpty()

            var bestItem: JSONObject? = null
            var bestScore = -1.0

            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val candName = item.optString("displayName")
                val normCand = FuzzyPlayerMatcher.normalize(candName)
                if (normCand.isBlank()) continue
                val candTokens = normCand.split(" ").filter { it.isNotBlank() }.sorted()

                val baseScore = when {
                    normCand == normTarget -> 100.0
                    candTokens == targetTokens -> 96.0
                    else -> {
                        val sim = FuzzyPlayerMatcher.normalizedSimilarity(normCand, normTarget)
                        if (sim >= 0.87) sim * 90.0 else continue
                    }
                }

                var natBonus = 0.0
                if (normNat.isNotBlank()) {
                    val country = item.optJSONObject("citizenshipCountry")?.optString("alternateId").orEmpty()
                    val normC = FuzzyPlayerMatcher.normalize(country)
                    if (normC.isNotBlank() && (normC == normNat || normC.contains(normNat) || normNat.contains(normC))) {
                        natBonus = 20.0
                    }
                }

                val activeBonus = if (item.optBoolean("isActive", false)) 2.0 else 0.0
                val score = baseScore + natBonus + activeBonus - (i * 0.1)
                if (score > bestScore) {
                    bestScore = score
                    bestItem = item
                }
            }

            val matched = bestItem ?: return@withContext null
            val id = matched.optString("id").takeIf { it.isNotBlank() } ?: return@withContext null
            val displayName = matched.optString("displayName").ifBlank { playerName }
            val headshot = matched.optJSONObject("headshot")
                ?.optString("href")
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val searchJersey = matched.optString("jersey").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val searchNat = matched.optJSONObject("citizenshipCountry")?.optString("alternateId")
                ?.replace('-', ' ')
                ?.replaceFirstChar { it.titlecase(Locale.US) }
                ?.takeIf { it.isNotBlank() }

            var isActive = matched.optBoolean("isActive", true)
            var isRetired = matched.optBoolean("isRetired", false)
            var clubTeam: String? = null
            var position: String? = null
            var jersey: String? = searchJersey

            // Extract non-national club from search payload first
            val rels = matched.optJSONArray("teamRelationships")
            if (rels != null) {
                for (j in 0 until rels.length()) {
                    val core = rels.optJSONObject(j)?.optJSONObject("core") ?: continue
                    val isNational = core.optBoolean("isNational", false)
                    val teamName = core.optString("displayName").takeIf { it.isNotBlank() } ?: continue
                    if (!isNational) {
                        clubTeam = teamName
                        break
                    }
                }
            }

            // Hydrate exact live club + active/inactive status from athlete endpoint
            val detailBody = runCatching { executeGet("$ESPN_ATHLETE_URL/$id") }.getOrNull()
            if (!detailBody.isNullOrBlank()) {
                val ath = JSONObject(detailBody).optJSONObject("athlete")
                if (ath != null) {
                    if (ath.has("active")) isActive = ath.optBoolean("active", isActive)
                    val statusType = ath.optJSONObject("status")?.optString("type").orEmpty().lowercase(Locale.US)
                    if (statusType == "inactive" || statusType == "retired") {
                        isActive = false
                    }
                    if (statusType == "retired") isRetired = true

                    val teamObj = ath.optJSONObject("team")
                    if (teamObj != null) {
                        val isNatTeam = teamObj.optBoolean("isNational", false)
                        val tName = teamObj.optString("displayName").takeIf { it.isNotBlank() }
                        if (!isNatTeam && !tName.isNullOrBlank()) {
                            clubTeam = tName
                        }
                    }

                    val posName = ath.optJSONObject("position")?.optString("displayName")
                    if (!posName.isNullOrBlank()) position = posName

                    val athJersey = ath.optString("jersey").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    if (athJersey != null) jersey = athJersey
                }
            }

            val profile = EspnPlayerProfile(
                id = id,
                displayName = displayName,
                clubTeam = clubTeam,
                isActive = isActive,
                isRetired = isRetired,
                position = position,
                jersey = jersey,
                headshotUrl = headshot,
                citizenship = searchNat
            )

            cache[cacheKey] = profile
            Log.d(TAG, "ESPN resolved $displayName | club=$clubTeam | active=$isActive | retired=$isRetired")
            profile
        } catch (e: Exception) {
            Log.w(TAG, "ESPN lookup failed for $playerName: ${e.message}")
            null
        }
    }

    private fun executeGet(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "HTTP ${resp.code} for $url")
                return null
            }
            return resp.body?.string()
        }
    }
}
