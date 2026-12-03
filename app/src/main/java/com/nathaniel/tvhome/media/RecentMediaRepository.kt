package com.nathaniel.tvhome.media

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.tv.TvContract
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream

internal const val READ_TV_LISTINGS_PERMISSION = "android.permission.READ_TV_LISTINGS"

internal data class RecentItem(
    val title: String,
    val subtitle: String = "",
    val artwork: ImageBitmap? = null,
    val intentUri: String? = null,
)

internal sealed interface WatchNextState {
    data object PermissionRequired : WatchNextState
    data object Loading : WatchNextState
    data class Ready(val items: List<RecentItem>) : WatchNextState
    data object Unavailable : WatchNextState
}

internal class RecentMediaRepository(
    private val context: Context,
    private val scope: CoroutineScope,
    private val media: MediaRepository,
) {
    private val preferences = context.getSharedPreferences("recent_spotify", Context.MODE_PRIVATE)
    private val _spotify = MutableStateFlow<List<RecentItem>>(emptyList())
    val spotify: StateFlow<List<RecentItem>> = _spotify.asStateFlow()
    private val _netflix = MutableStateFlow<WatchNextState>(WatchNextState.Loading)
    val netflix: StateFlow<WatchNextState> = _netflix.asStateFlow()
    private var observing = false
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshNetflix()
    }

    init {
        scope.launch {
            _spotify.value = withContext(Dispatchers.IO) { readSpotify() }
            media.state.collect { state ->
                val track = (state as? MediaState.Active)?.nowPlaying
                if (track != null && track.isPlaying && track.packageName in SPOTIFY_PACKAGES) {
                    val old = _spotify.value.firstOrNull { it.title == track.title && it.subtitle == track.artist }
                    if (old != null && old == _spotify.value.firstOrNull() && (old.artwork != null || track.artwork == null)) return@collect
                    val item = RecentItem(track.title, track.artist, track.artwork ?: old?.artwork)
                    val next = (listOf(item) + _spotify.value.filterNot { it.title == item.title && it.subtitle == item.subtitle }).take(MAX_ITEMS)
                    _spotify.value = next
                    withContext(Dispatchers.IO) { saveSpotify(next) }
                }
            }
        }
    }

    fun refreshNetflix() {
        if (ContextCompat.checkSelfPermission(context, READ_TV_LISTINGS_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            _netflix.value = WatchNextState.PermissionRequired
            return
        }
        if (!observing) {
            try {
                context.contentResolver.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, observer)
                observing = true
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot observe TV Watch Next", e)
                _netflix.value = WatchNextState.Unavailable
                return
            }
        }
        scope.launch {
            _netflix.value = WatchNextState.Loading
            _netflix.value = withContext(Dispatchers.IO) { readNetflix() }
        }
    }

    private fun readNetflix(): WatchNextState {
        val columns = arrayOf(
            TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME,
            TvContract.WatchNextPrograms.COLUMN_TITLE,
            TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE,
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
        )
        return try {
            val cursor = context.contentResolver.query(TvContract.WatchNextPrograms.CONTENT_URI, columns, null, null, null)
                ?: return WatchNextState.Unavailable
            cursor.use {
                val items = mutableListOf<Pair<Long, RecentItem>>()
                while (it.moveToNext()) {
                    if (it.getString(0) != NETFLIX_PACKAGE) continue
                    val title = it.getString(1)?.takeIf(String::isNotBlank) ?: continue
                    items.add(it.getLong(4) to RecentItem(title, it.getString(2).orEmpty(), intentUri = it.getString(3)))
                }
                WatchNextState.Ready(items.sortedByDescending { it.first }.take(MAX_ITEMS).map { it.second })
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "TV Watch Next is not accessible", e)
            WatchNextState.Unavailable
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "TV Watch Next is not supported", e)
            WatchNextState.Unavailable
        }
    }

    fun openNetflix(item: RecentItem): Boolean {
        val raw = item.intentUri ?: return false
        return try {
            val parsed = Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
            val uri = parsed.data ?: return false
            if (uri.scheme !in setOf("https", "http", "netflix", "nflx")) return false
            val safe = Intent(Intent.ACTION_VIEW, uri).setPackage(NETFLIX_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(safe)
            true
        } catch (e: Exception) {
            if (e !is java.net.URISyntaxException && e !is android.content.ActivityNotFoundException && e !is SecurityException) throw e
            Log.w(TAG, "Unable to open Netflix Watch Next item", e)
            false
        }
    }

    private fun readSpotify(): List<RecentItem> = try {
        val array = JSONArray(preferences.getString("items", "[]"))
        buildList {
            for (i in 0 until minOf(array.length(), MAX_ITEMS)) {
                val item = array.getJSONObject(i)
                val title = item.getString("title").takeIf(String::isNotBlank) ?: continue
                val encoded = item.optString("artwork")
                val art = if (encoded.isEmpty()) null else {
                    val bytes = Base64.decode(encoded, Base64.NO_WRAP)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
                add(RecentItem(title, item.optString("artist"), art))
            }
        }
    } catch (e: JSONException) {
        Log.w(TAG, "Cannot read Spotify history", e)
        emptyList()
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "Cannot decode Spotify history artwork", e)
        emptyList()
    }

    private fun saveSpotify(items: List<RecentItem>) {
        val array = JSONArray()
        items.forEach { item ->
            val entry = JSONObject().put("title", item.title).put("artist", item.subtitle)
            item.artwork?.let { art ->
                val source = art.asAndroidBitmap()
                val scale = minOf(1f, 128f / maxOf(source.width, source.height))
                val thumbnail = Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
                val output = ByteArrayOutputStream()
                if (thumbnail.compress(Bitmap.CompressFormat.JPEG, 80, output)) {
                    entry.put("artwork", Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP))
                } else {
                    Log.w(TAG, "Could not encode Spotify artwork")
                }
                if (thumbnail !== source) thumbnail.recycle()
            }
            array.put(entry)
        }
        if (!preferences.edit().putString("items", array.toString()).commit()) Log.e(TAG, "Cannot save Spotify history")
    }

    companion object {
        private const val TAG = "RecentMediaRepository"
        private const val MAX_ITEMS = 6
        const val NETFLIX_PACKAGE = "com.netflix.ninja"
        val SPOTIFY_PACKAGES = setOf("com.spotify.tv.android", "com.spotify.music")
    }
}
