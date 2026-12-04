package com.nathaniel.tvhome.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.nathaniel.tvhome.BuildConfig
import com.nathaniel.tvhome.lyrics.LyricsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.max

/**
 * Turns whatever artwork a music app publishes into a bitmap, quickly and reliably:
 *  - remembers recent covers in memory, so replays and skipping back show art instantly;
 *  - upgrades `http://` links to HTTPS and asks image CDNs for a large size instead of a thumbnail;
 *  - when the app publishes no usable art, looks the song up in the iTunes Search and Deezer
 *    catalogues (only the title, artist and album are sent) and accepts a cover only when both
 *    the title and the artist match.
 */
internal class ArtworkFetcher(private val context: Context) {

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val onlineMisses = LinkedHashSet<String>()

    fun cached(trackKey: String): Bitmap? = cache.get(trackKey)

    fun remember(trackKey: String, bitmap: Bitmap) {
        cache.put(trackKey, bitmap)
    }

    /** Scales an app-supplied bitmap down to the size the UI uses. */
    fun normalise(source: Bitmap): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= TARGET_PX) return source
        val s = TARGET_PX.toFloat() / longest
        return Bitmap.createScaledBitmap(source, (source.width * s).toInt(), (source.height * s).toInt(), true)
    }

    /** Tries each URI in turn; returns the first one that decodes. */
    suspend fun loadFirst(uris: List<String>): Bitmap? = withContext(Dispatchers.IO) {
        for (raw in uris) {
            for (candidate in candidatesFor(raw)) {
                val bitmap = runCatching { load(candidate) }
                    .onFailure { Log.w(TAG, "Artwork URI failed: ${it.message}") }
                    .getOrNull()
                if (bitmap != null) return@withContext normalise(bitmap)
            }
        }
        null
    }

    /** Finds a cover in public catalogues. Results, including misses, are remembered for the session. */
    suspend fun lookUpOnline(trackKey: String, title: String, artist: String, album: String?): Bitmap? {
        if (title.isBlank() || artist.isBlank() || trackKey in onlineMisses) return null
        var networkError = false
        val found = withContext(Dispatchers.IO) {
            val url = runCatching { itunesCover(title, artist, album) }.onFailure { networkError = true; Log.w(TAG, "iTunes lookup failed: ${it.message}") }.getOrNull()
                ?: runCatching { deezerCover(title, artist, album) }.onFailure { networkError = true; Log.w(TAG, "Deezer lookup failed: ${it.message}") }.getOrNull()
            url?.let { runCatching { load(it) }.onFailure { networkError = true }.getOrNull() }?.let(::normalise)
        }
        // Only remember genuine "not in the catalogues" answers; network errors are retried next time.
        if (found == null && !networkError) {
            onlineMisses += trackKey
            if (onlineMisses.size > 200) onlineMisses.remove(onlineMisses.first())
        }
        return found
    }

    private fun itunesCover(title: String, artist: String, album: String?): String? {
        val term = "${LyricsRepository.primaryArtist(artist)} ${LyricsRepository.cleanTitle(title)}"
        val body = getText("https://itunes.apple.com/search?media=music&entity=song&limit=15&term=${enc(term)}") ?: return null
        val results = JSONObject(body).optJSONArray("results") ?: return null
        val matches = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.filter {
            matches(title, artist, it.optString("trackName"), it.optString("artistName"))
        }
        val best = matches.firstOrNull { album != null && sameText(album, it.optString("collectionName")) } ?: matches.firstOrNull() ?: return null
        val small = best.optString("artworkUrl100").takeIf { it.startsWith("https://") } ?: return null
        return small.replace(Regex("""/\d+x\d+bb\."""), "/${TARGET_PX}x${TARGET_PX}bb.")
    }

    private fun deezerCover(title: String, artist: String, album: String?): String? {
        val q = "artist:\"${LyricsRepository.primaryArtist(artist)}\" track:\"${LyricsRepository.cleanTitle(title)}\""
        val body = getText("https://api.deezer.com/search?limit=15&q=${enc(q)}") ?: return null
        val data = JSONObject(body).optJSONArray("data") ?: return null
        val matches = (0 until data.length()).mapNotNull { data.optJSONObject(it) }.filter {
            matches(title, artist, it.optString("title"), it.optJSONObject("artist")?.optString("name").orEmpty())
        }
        val best = matches.firstOrNull { album != null && sameText(album, it.optJSONObject("album")?.optString("title").orEmpty()) } ?: matches.firstOrNull() ?: return null
        val albumObj = best.optJSONObject("album") ?: return null
        return listOf("cover_xl", "cover_big", "cover_medium").map { albumObj.optString(it) }.firstOrNull { it.startsWith("https://") }
    }

    private fun getText(url: String): String? {
        val connection = open(url)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            return connection.inputStream.use { readCapped(it, MAX_JSON_BYTES) }?.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Loads one artwork URI. Only HTTPS and content URIs are accepted, downloads are size-capped,
     * and images are downsampled while decoding so a huge image can't exhaust memory.
     */
    private fun load(raw: String): Bitmap? {
        val uri = Uri.parse(raw)
        val bytes: ByteArray = when (uri.scheme?.lowercase()) {
            "https" -> {
                val connection = open(uri.toString())
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                    if (connection.contentLengthLong > MAX_ART_BYTES) return null
                    connection.inputStream.use { readCapped(it, MAX_ART_BYTES) } ?: return null
                } finally {
                    connection.disconnect()
                }
            }
            "content", "android.resource", "file" -> context.contentResolver.openInputStream(uri)?.use { readCapped(it, MAX_ART_BYTES) } ?: return null
            else -> return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= TARGET_PX) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 5_000
        readTimeout = 8_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", USER_AGENT)
    }

    private fun readCapped(input: InputStream, limit: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private const val TAG = "ArtworkFetcher"
        const val TARGET_PX = 640
        private const val MAX_ART_BYTES = 8L * 1024 * 1024
        private const val MAX_JSON_BYTES = 512L * 1024
        private const val CACHE_BYTES = 24 * 1024 * 1024
        private val USER_AGENT = "PersonalTVHome/${BuildConfig.VERSION_NAME}"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /**
         * The URLs worth trying for one published artwork URI, best first: Spotify image ids are
         * mapped to its CDN, `http` is upgraded to `https` (cleartext is blocked), and Google/YouTube
         * thumbnails are asked for at full size.
         */
        fun candidatesFor(raw: String): List<String> {
            val trimmed = raw.trim()
            spotifyImageUrl(trimmed)?.let { return listOf(it) }
            val https = if (trimmed.startsWith("http://", ignoreCase = true)) "https://" + trimmed.substring(7) else trimmed
            val upsized = upsize(https)
            return listOfNotNull(upsized, https).distinct()
        }

        /** Spotify publishes artwork as `spotify:image:<id>`, which maps to its public image CDN. */
        private fun spotifyImageUrl(raw: String): String? {
            val prefix = "spotify:image:"
            if (!raw.startsWith(prefix)) return null
            val id = raw.removePrefix(prefix)
            return if (id.matches(Regex("[A-Za-z0-9]{16,64}"))) "https://i.scdn.co/image/$id" else null
        }

        private val googleSize = Regex("""=([wsh]\d+[^/?#]*)$""")
        private val ytThumb = Regex("""/(default|mqdefault|hqdefault|sddefault)\.jpg""")

        /** YouTube Music publishes 60–120 px thumbnails; ask the same CDN for a large one. */
        private fun upsize(url: String): String? {
            val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
            return when {
                host.endsWith("googleusercontent.com") || host.endsWith("ggpht.com") ->
                    if (googleSize.containsMatchIn(url)) url.replace(googleSize, "=w${TARGET_PX}-h$TARGET_PX-l90-rj") else "$url=w${TARGET_PX}-h$TARGET_PX-l90-rj"
                host.endsWith("ytimg.com") && ytThumb.containsMatchIn(url) -> url.replace(ytThumb, "/hqdefault.jpg")
                else -> null
            }
        }

        private fun normalise(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("""\p{M}+"""), "").lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), "")

        private fun sameText(a: String, b: String): Boolean {
            val x = normalise(LyricsRepository.cleanTitle(a))
            val y = normalise(LyricsRepository.cleanTitle(b))
            return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.startsWith(y) || y.startsWith(x))
        }

        /** A catalogue result counts only when both its title and its artist match the playing track. */
        fun matches(title: String, artist: String, resultTitle: String, resultArtist: String): Boolean {
            if (!sameText(title, resultTitle)) return false
            val want = normalise(LyricsRepository.primaryArtist(artist))
            val got = normalise(resultArtist)
            return want.isNotEmpty() && got.isNotEmpty() && (got.contains(want) || want.contains(got))
        }
    }
}
