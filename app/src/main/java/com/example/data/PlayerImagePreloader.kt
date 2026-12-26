package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

const val WIKIMEDIA_USER_AGENT =
    "PitchGuessAndroid/1.3 (https://pitchguess.app; contact@pitchguess.app)"

object PitchNetwork {
    /** Client for Wikipedia / TheSportsDB JSON API calls. */
    val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", WIKIMEDIA_USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    /**
     * Dedicated client for portrait image downloads.
     * Deliberately requests JPEG/PNG instead of WebP so Wikimedia returns clean baseline JPEGs
     * compatible with every Android API 24-37 BitmapFactory decoder.
     */
    val imageClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", WIKIMEDIA_USER_AGENT)
                    .header("Accept", "image/jpeg,image/png,*/*;q=0.5")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    /** HTTP/1.1 fallback client in case a proxy or CDN glitches on HTTP/2. */
    val imageHttp1Client: OkHttpClient by lazy {
        imageClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
    }
}

object PlayerImagePreloader {
    private const val TAG = "PlayerImagePreloader"
    private const val MAX_DECODED_PX = 800

    @Volatile
    private var loader: ImageLoader? = null

    fun getLoader(context: Context): ImageLoader {
        return loader ?: synchronized(this) {
            loader ?: ImageLoader.Builder(context.applicationContext)
                .okHttpClient(PitchNetwork.imageClient)
                .memoryCache {
                    MemoryCache.Builder(context.applicationContext)
                        .maxSizePercent(0.25)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(context.applicationContext.cacheDir.resolve("player_portraits"))
                        .maxSizeBytes(48L * 1024L * 1024L)
                        .build()
                }
                .respectCacheHeaders(false)
                .allowHardware(false)
                .crossfade(false)
                .build()
                .also { loader = it }
        }
    }

    /**
     * Eagerly downloads and decodes the player's portrait directly into a software Bitmap
     * at round start so reveal renders instantaneously with zero network lag.
     * Tries every candidate URL across independent CDNs (TheSportsDB R2 + Wikimedia Upload/Thumb),
     * falling back from OkHttp H2 -> OkHttp H1.1 -> HttpURLConnection if needed.
     */
    suspend fun fetchPortraitBitmap(
        candidateUrls: List<String>
    ): Bitmap? = withContext(Dispatchers.IO) {
        val urls = candidateUrls
            .map { normalizeUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()

        if (urls.isEmpty()) {
            Log.w(TAG, "fetchPortraitBitmap called with empty candidate list")
            return@withContext null
        }

        // Pass 1: try every candidate URL cleanly via primary OkHttp client
        for (url in urls) {
            val bytes = fetchBytesOkHttp(PitchNetwork.imageClient, url)
            if (bytes != null) {
                decodeBitmap(bytes, url)?.let { bmp ->
                    Log.d(TAG, "Portrait decoded (${bmp.width}x${bmp.height}) via H2 from $url")
                    return@withContext bmp
                }
            }
        }

        // Pass 2: brief pause then retry with HTTP/1.1 client & HttpURLConnection fallback
        delay(350L)
        for (url in urls) {
            val bytes = fetchBytesOkHttp(PitchNetwork.imageHttp1Client, url)
                ?: fetchBytesHttpUrlConnection(url)
            if (bytes != null) {
                decodeBitmap(bytes, url)?.let { bmp ->
                    Log.d(TAG, "Portrait decoded (${bmp.width}x${bmp.height}) via fallback from $url")
                    return@withContext bmp
                }
            }
        }

        Log.w(TAG, "All portrait download attempts failed for $urls")
        null
    }

    /** Convenience overload for legacy two-URL callers. */
    suspend fun fetchPortraitBitmap(
        imageUrl: String?,
        fallbackImageUrl: String? = null
    ): Bitmap? = fetchPortraitBitmap(listOfNotNull(imageUrl, fallbackImageUrl))

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> "https://${trimmed.removePrefix("http://")}"
            else -> trimmed
        }
    }

    private fun fetchBytesOkHttp(client: OkHttpClient, url: String): ByteArray? {
        return try {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "OkHttp HTTP ${resp.code} (${resp.header("Content-Type")}) for $url")
                    return null
                }
                val bytes = resp.body?.bytes()
                if (bytes == null || bytes.isEmpty()) {
                    Log.w(TAG, "OkHttp empty body for $url")
                    null
                } else {
                    bytes
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "OkHttp error for $url: ${e.message}")
            null
        }
    }

    private fun fetchBytesHttpUrlConnection(urlStr: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", WIKIMEDIA_USER_AGENT)
                setRequestProperty("Accept", "image/jpeg,image/png,*/*;q=0.5")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "HttpURLConnection HTTP $code for $urlStr")
                return null
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    out.write(buf, 0, read)
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "HttpURLConnection error for $urlStr: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeBitmap(bytes: ByteArray, url: String): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxSide > 0) {
                while (maxSide / sampleSize > MAX_DECODED_PX) {
                    sampleSize *= 2
                }
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            if (decoded == null) {
                Log.w(TAG, "BitmapFactory returned null for ${bytes.size} bytes from $url")
            }
            decoded
        } catch (e: Exception) {
            Log.w(TAG, "Bitmap decode exception for $url", e)
            null
        }
    }

    /** Optional Coil cache warm as a secondary layer. */
    fun preload(context: Context, candidateUrls: List<String>) {
        val urls = candidateUrls
            .map { normalizeUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
        val imageLoader = getLoader(context)
        urls.forEach { url ->
            val request = ImageRequest.Builder(context.applicationContext)
                .data(url)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .allowHardware(false)
                .build()
            imageLoader.enqueue(request)
        }
    }

    fun preload(context: Context, imageUrl: String?, fallbackImageUrl: String? = null) {
        preload(context, listOfNotNull(imageUrl, fallbackImageUrl))
    }
}
