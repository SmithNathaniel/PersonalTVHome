package com.nathaniel.tvhome.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun mediaTitle(metadata: MediaMetadata): String? =
    listOf(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        .firstNotNullOfOrNull { metadata.getString(it)?.trim()?.takeIf(String::isNotEmpty) }

internal fun mediaArtist(metadata: MediaMetadata): String =
    listOf(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        .firstNotNullOfOrNull { metadata.getString(it)?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()

/**
 * Reads real playback metadata from other apps' MediaSessions. Requires notification-listener
 * access; without it the state is [MediaState.PermissionRequired].
 */
class MediaRepository(private val context: Context, private val scope: CoroutineScope) {

    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, MediaListenerService::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<MediaState>(MediaState.Idle)
    val state: StateFlow<MediaState> = _state.asStateFlow()

    private var sessionsListenerRegistered = false
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var controllers: List<MediaController> = emptyList()
    private var activeController: MediaController? = null

    /** Artwork is loaded once per track and then reused, so metadata refreshes never make it blink. */
    private data class Art(val trackKey: String, val artwork: ImageBitmap?)
    private var art: Art? = null
    private var artJob: Job? = null
    private var artLoadingFor: String? = null
    private var artRetryRunnable: Runnable? = null
    private var artRetryTrackKey: String? = null
    private var artRetryCount = 0
    private var artSourceSignature: ArtworkSignature? = null
    private val artwork = ArtworkFetcher(context)
    private var onlineJob: Job? = null
    private var onlineLookupFor: String? = null

    /** Short gaps between tracks shouldn't make the widget disappear and reappear. */
    private val goIdle = Runnable { _state.value = MediaState.Idle }

    /**
     * Some apps (gapless/crossfade playback) publish the next track's metadata a moment before
     * it's actually audible. Holding a track-identity change for a beat before adopting it stops
     * the widget from flashing the upcoming track's art while the current one is still playing.
     */
    private var pendingTrackKey: String? = null
    private var trackSwitchRunnable: Runnable? = null
    private var confirmedTrackKey: String? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        updateControllers(list.orEmpty())
    }

    val hasPermission: Boolean
        get() = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** (Re)connects to media sessions; safe to call repeatedly, e.g. on every resume. */
    fun refresh() {
        mainHandler.post {
            if (!hasPermission) {
                unregisterAll()
                _state.value = MediaState.PermissionRequired
                return@post
            }
            try {
                if (!sessionsListenerRegistered) {
                    sessionManager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, mainHandler)
                    sessionsListenerRegistered = true
                }
                updateControllers(sessionManager.getActiveSessions(listenerComponent))
            } catch (e: SecurityException) {
                Log.w(TAG, "Media session access denied", e)
                unregisterAll()
                _state.value = MediaState.PermissionRequired
            }
        }
    }

    fun playPause() {
        val c = activeController ?: return
        val playing = c.playbackState?.state?.let(::isPlayingState) == true
        if (playing) c.transportControls.pause() else c.transportControls.play()
    }

    fun seekTo(positionMs: Long) {
        val controller = activeController ?: return
        val playback = controller.playbackState ?: return
        if (playback.actions and PlaybackState.ACTION_SEEK_TO != 0L) {
            controller.transportControls.seekTo(positionMs.coerceAtLeast(0L))
        }
    }

    fun skipNext() { activeController?.transportControls?.skipToNext() }
    fun skipPrevious() { activeController?.transportControls?.skipToPrevious() }

    /** Opens the music app that owns the current session. */
    fun openSourceApp(): Boolean {
        val c = activeController ?: return false
        c.sessionActivity?.let { pending ->
            if (runCatching { pending.send() }.isSuccess) return true
        }
        val intent = context.packageManager.getLeanbackLaunchIntentForPackage(c.packageName)
            ?: context.packageManager.getLaunchIntentForPackage(c.packageName)
            ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
    }

    private fun updateControllers(list: List<MediaController>) {
        val music = list.filter { MusicSources.isMusic(it.packageName) }
        callbacks.keys.filter { old -> music.none { it.sessionToken == old.sessionToken } }.forEach { old ->
            callbacks.remove(old)?.let(old::unregisterCallback)
        }
        music.forEach { controller ->
            if (callbacks.keys.none { it.sessionToken == controller.sessionToken }) {
                val callback = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) = recompute()
                    override fun onMetadataChanged(metadata: MediaMetadata?) = recompute()
                    override fun onSessionDestroyed() = refresh()
                }
                controller.registerCallback(callback, mainHandler)
                callbacks[controller] = callback
            }
        }
        controllers = music
        recompute()
    }

    private fun recompute() {
        val withMetadata = controllers.filter { it.metadata?.let(::mediaTitle) != null }
        val chosen = withMetadata.firstOrNull { isPlayingState(it.playbackState?.state) }
            ?: withMetadata.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
        activeController = chosen
        if (chosen == null) {
            cancelPendingTrackSwitch()
            if (_state.value is MediaState.Active) {
                mainHandler.removeCallbacks(goIdle)
                mainHandler.postDelayed(goIdle, IDLE_GRACE_MS)
            } else {
                _state.value = MediaState.Idle
            }
            return
        }
        mainHandler.removeCallbacks(goIdle)
        val metadata = chosen.metadata!!
        val title = mediaTitle(metadata) ?: return
        val artist = mediaArtist(metadata)
        val trackKey = "${chosen.packageName}|$title|$artist"
        val displayedKey = (_state.value as? MediaState.Active)?.nowPlaying?.trackKey

        if (displayedKey != null && trackKey != displayedKey && trackKey != confirmedTrackKey) {
            // Don't adopt a different track's identity (and its art) until it holds for a beat.
            if (pendingTrackKey != trackKey) {
                cancelPendingTrackSwitch()
                pendingTrackKey = trackKey
                trackSwitchRunnable = Runnable {
                    trackSwitchRunnable = null
                    pendingTrackKey = null
                    confirmedTrackKey = trackKey
                    recompute()
                }.also { mainHandler.postDelayed(it, TRACK_CHANGE_DEBOUNCE_MS) }
            }
            return
        }
        confirmedTrackKey = null
        cancelPendingTrackSwitch()

        if (art?.trackKey != trackKey) {
            artJob?.cancel()
            artJob = null
            artLoadingFor = null
            cancelArtworkRetry()
            onlineJob?.cancel()
            onlineJob = null
            onlineLookupFor = null
            // A cover seen earlier this session (replay, skip back) shows instantly.
            art = Art(trackKey, artwork.cached(trackKey)?.asImageBitmap())
            artSourceSignature = null
        }
        val signature = artworkSignature(metadata)
        if (art?.artwork == null && signature != artSourceSignature) {
            artJob?.cancel()
            artJob = null
            artLoadingFor = null
            cancelArtworkRetry()
            artSourceSignature = signature
        }
        val currentArt = art?.artwork
        if (currentArt == null && artLoadingFor != trackKey && artRetryRunnable == null && artRetryCount < MAX_ART_RETRIES) {
            loadArtwork(trackKey, metadata)
        }

        val playback = chosen.playbackState
        val actions = playback?.actions ?: 0L
        val advancing = isAdvancingState(playback?.state)
        // Some apps report a speed of 0 while playing; only then assume normal speed.
        val reportedSpeed = playback?.playbackSpeed ?: 0f
        val speed = if (reportedSpeed != 0f) kotlin.math.abs(reportedSpeed) else 1f
        val next = NowPlaying(
                packageName = chosen.packageName,
                platform = MusicSources.nameOf(chosen.packageName) ?: chosen.packageName,
                title = title,
                artist = artist,
                album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
                artwork = currentArt,
                durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
                positionMs = playback?.position ?: 0L,
                positionUpdatedAt = playback?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                speed = speed,
                isPlaying = isPlayingState(playback?.state),
                canPlayPause = actions and (PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE) != 0L,
                canSkipNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
                canSkipPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                isAdvancing = advancing,
        )
        val previous = (_state.value as? MediaState.Active)?.nowPlaying
        if (previous != null && isSameDisplay(previous, next)) return
        _state.value = MediaState.Active(next)
    }

    private fun cancelPendingTrackSwitch() {
        trackSwitchRunnable?.let(mainHandler::removeCallbacks)
        trackSwitchRunnable = null
        pendingTrackKey = null
    }

    /**
     * Some apps (e.g. SoundCloud) re-report playback every second. If only the position moved,
     * and it matches where we already extrapolated it to be, keep the existing state untouched.
     */
    private fun isSameDisplay(a: NowPlaying, b: NowPlaying): Boolean {
        val now = SystemClock.elapsedRealtime()
        return a.copy(positionMs = 0, positionUpdatedAt = 0) == b.copy(positionMs = 0, positionUpdatedAt = 0) &&
            kotlin.math.abs(a.positionAt(now) - b.positionAt(now)) < POSITION_TOLERANCE_MS
    }

    private fun artBitmap(metadata: MediaMetadata): Bitmap? =
        listOf(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            .asSequence().mapNotNull(metadata::getBitmap).firstOrNull { !it.isRecycled && it.width > 0 && it.height > 0 }

    private fun artUris(metadata: MediaMetadata): List<String> = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
        MediaMetadata.METADATA_KEY_ART_URI,
        MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
    ).mapNotNull { metadata.getString(it)?.takeIf(String::isNotBlank) }.distinct()

    private fun loadArtwork(trackKey: String, metadata: MediaMetadata) {
        val bitmap = artBitmap(metadata)
        val uris = artUris(metadata)
        if (bitmap == null && uris.isEmpty()) {
            // Many apps publish art a moment after the title. Give them about a second, then look it up.
            if (artRetryCount >= ONLINE_LOOKUP_AFTER_RETRIES) lookUpOnline(trackKey, metadata)
            scheduleArtworkRetry(trackKey)
            return
        }
        artRetryRunnable?.let(mainHandler::removeCallbacks)
        artRetryRunnable = null
        artJob?.cancel()
        artLoadingFor = trackKey
        artJob = scope.launch {
            val loaded = runCatching {
                if (bitmap != null) withContext(Dispatchers.Default) { artwork.normalise(bitmap) } else artwork.loadFirst(uris)
            }.onFailure { Log.w(TAG, "Artwork processing failed", it) }.getOrNull()
            if (artLoadingFor == trackKey) artLoadingFor = null
            if (art?.trackKey != trackKey || art?.artwork != null) return@launch
            if (loaded != null) {
                showArtwork(trackKey, loaded)
            } else {
                // The app's link was broken or unreachable: don't wait, try the catalogues straight away.
                lookUpOnline(trackKey, metadata)
                scheduleArtworkRetry(trackKey)
            }
        }
    }

    private fun lookUpOnline(trackKey: String, metadata: MediaMetadata) {
        if (onlineLookupFor == trackKey) return
        onlineLookupFor = trackKey
        val title = mediaTitle(metadata) ?: return
        val artist = mediaArtist(metadata)
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
        onlineJob?.cancel()
        onlineJob = scope.launch {
            val found = runCatching { artwork.lookUpOnline(trackKey, title, artist, album) }
                .onFailure { Log.w(TAG, "Online artwork lookup failed", it) }.getOrNull()
            if (found != null && art?.trackKey == trackKey && art?.artwork == null) showArtwork(trackKey, found)
        }
    }

    private fun showArtwork(trackKey: String, bitmap: Bitmap) {
        artwork.remember(trackKey, bitmap)
        art = Art(trackKey, bitmap.asImageBitmap())
        artJob?.cancel()
        artLoadingFor = null
        cancelArtworkRetry()
        recompute()
    }

    private fun scheduleArtworkRetry(trackKey: String) {
        if (art?.trackKey != trackKey || art?.artwork != null || artRetryRunnable != null) return
        if (artRetryTrackKey != trackKey) {
            cancelArtworkRetry()
            artRetryTrackKey = trackKey
        }
        if (artRetryCount >= MAX_ART_RETRIES) return
        artRetryCount++
        artRetryRunnable = Runnable {
            artRetryRunnable = null
            if (art?.trackKey != trackKey || art?.artwork != null) return@Runnable
            val controller = activeController ?: return@Runnable
            val metadata = controller.metadata ?: return@Runnable
            val title = mediaTitle(metadata) ?: return@Runnable
            val artist = mediaArtist(metadata)
            if ("${controller.packageName}|$title|$artist" == trackKey) loadArtwork(trackKey, metadata)
        }.also { mainHandler.postDelayed(it, ART_RETRY_DELAY_MS) }
    }

    private fun cancelArtworkRetry() {
        artRetryRunnable?.let(mainHandler::removeCallbacks)
        artRetryRunnable = null
        artRetryTrackKey = null
        artRetryCount = 0
    }

    private fun artworkSignature(metadata: MediaMetadata): ArtworkSignature {
        val bitmap = artBitmap(metadata)
        return ArtworkSignature(artUris(metadata), bitmap?.generationId, bitmap?.width, bitmap?.height)
    }

    private data class ArtworkSignature(val uris: List<String>, val generationId: Int?, val width: Int?, val height: Int?)

    private fun unregisterAll() {
        mainHandler.removeCallbacks(goIdle)
        cancelPendingTrackSwitch()
        cancelArtworkRetry()
        artJob?.cancel()
        artJob = null
        artLoadingFor = null
        onlineJob?.cancel()
        onlineJob = null
        onlineLookupFor = null
        if (sessionsListenerRegistered) {
            runCatching { sessionManager.removeOnActiveSessionsChangedListener(sessionsListener) }
            sessionsListenerRegistered = false
        }
        callbacks.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        callbacks.clear()
        controllers = emptyList()
        activeController = null
    }

    /** States in which the playback position actually moves; buffering and connecting hold still. */
    private fun isAdvancingState(state: Int?): Boolean = when (state) {
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING -> true
        else -> false
    }

    private fun isPlayingState(state: Int?): Boolean = when (state) {
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
        PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true
        else -> false
    }

    private companion object {
        const val TAG = "MediaRepository"
        const val IDLE_GRACE_MS = 3_000L
        const val TRACK_CHANGE_DEBOUNCE_MS = 450L
        const val ART_RETRY_DELAY_MS = 500L
        const val MAX_ART_RETRIES = 10
        /** Retries (×[ART_RETRY_DELAY_MS]) to wait for the app's own art before searching online. */
        const val ONLINE_LOOKUP_AFTER_RETRIES = 2
        /**
         * Position reports that differ from our extrapolation by more than this are adopted. Kept
         * small so the lyrics re-sync to the app's real position instead of drifting ahead.
         */
        const val POSITION_TOLERANCE_MS = 250L
    }
}
