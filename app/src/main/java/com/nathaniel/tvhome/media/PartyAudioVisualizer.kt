package com.nathaniel.tvhome.media

import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Reads a low-resolution spectrum from Android's output mix for the Party Mode animation.
 * Some devices or audio sources do not permit output-mix visualization; callers can keep
 * their regular animation when [bands] remains null.
 */
class PartyAudioVisualizer internal constructor(
    private val createVisualizer: () -> Visualizer,
    private val reportInitializationFailure: (RuntimeException) -> Unit = {
        Log.w(TAG, "Cannot initialize Party Mode audio visualization", it)
    },
) {
    constructor() : this(createVisualizer = { Visualizer(0) })

    companion object {
        private const val TAG = "PartyAudioVisualizer"
        private const val BAND_COUNT = 36
    }

    private val _bands = MutableStateFlow<AudioSpectrum?>(null)
    internal val bands: StateFlow<AudioSpectrum?> = _bands.asStateFlow()

    private var visualizer: Visualizer? = null
    private val snareTracker = SnareTransientTracker()
    private val beatTracker = BeatTracker()
    private val normalizer = SpectrumNormalizer()
    private var lastCaptureNanos = 0L

    @Synchronized
    fun start(): Boolean {
        if (visualizer != null) return true
        val created = try {
            createVisualizer()
        } catch (e: RuntimeException) {
            // Android's Visualizer constructor reports native initialization errors as RuntimeException.
            reportInitializationFailure(e)
            return false
        }
        try {
            created.captureSize = Visualizer.getCaptureSizeRange()[1]
            val listenerStatus = created.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer,
                        waveform: ByteArray,
                        samplingRate: Int,
                    ) = Unit

                    override fun onFftDataCapture(
                        visualizer: Visualizer,
                        fft: ByteArray,
                        samplingRate: Int,
                    ) {
                        synchronized(this@PartyAudioVisualizer) {
                            if (this@PartyAudioVisualizer.visualizer === visualizer) {
                                if (samplingRate > 0) {
                                    val spectrum = analyzeSpectrum(fft, samplingRate, BAND_COUNT)
                                    val now = SystemClock.elapsedRealtimeNanos()
                                    val elapsedNanos = if (lastCaptureNanos == 0L) 0L else now - lastCaptureNanos
                                    val elapsed = elapsedNanos / 1_000_000_000f
                                    lastCaptureNanos = now
                                    _bands.value = spectrum.copy(
                                        bands = normalizer.normalize(spectrum.bands, elapsed),
                                        snare = snareTracker.update(spectrum.bands, fft.size, samplingRate, elapsed),
                                        // The hit happened somewhere since the previous capture; the middle is the best guess.
                                        beat = beatTracker.update(spectrum.bands, spectrum.bass, now - elapsedNanos / 2),
                                    )
                                } else {
                                    Log.w(TAG, "Audio visualization returned an invalid sample rate: $samplingRate")
                                    resetTrackers()
                                    _bands.value = null
                                }
                            }
                        }
                    }
                },
                Visualizer.getMaxCaptureRate(),
                false,
                true,
            )
            if (listenerStatus != Visualizer.SUCCESS) {
                created.release()
                Log.w(TAG, "Device rejected Party Mode audio visualization callback: status=$listenerStatus")
                return false
            }
            val status = created.setEnabled(true)
            if (status != Visualizer.SUCCESS) {
                created.release()
                Log.w(TAG, "Could not enable Party Mode audio visualization: status=$status")
                return false
            }
            visualizer = created
            return true
        } catch (e: IllegalStateException) {
            created.release()
            Log.w(TAG, "Party Mode audio visualization is unavailable", e)
        } catch (e: SecurityException) {
            created.release()
            Log.w(TAG, "Party Mode audio visualization permission was denied", e)
        } catch (e: UnsupportedOperationException) {
            created.release()
            Log.w(TAG, "Device does not support Party Mode audio visualization", e)
        } catch (e: IllegalArgumentException) {
            created.release()
            Log.w(TAG, "Invalid Party Mode audio visualization configuration", e)
        }
        return false
    }

    @Synchronized
    fun stop() {
        val current = visualizer ?: return
        visualizer = null
        _bands.value = null
        resetTrackers()
        try {
            current.setEnabled(false)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not disable Party Mode audio visualization cleanly", e)
        } finally {
            current.release()
        }
    }

    private fun resetTrackers() {
        snareTracker.reset()
        beatTracker.reset()
        normalizer.reset()
        lastCaptureNanos = 0L
    }
}

internal data class AudioSpectrum(val bands: FloatArray, val bass: Float, val snare: Float = 0f, val beat: BeatInfo = BeatInfo.None)

/**
 * The most recent kick and the tempo it implies. Times use [SystemClock.elapsedRealtimeNanos].
 * When [confidence] is high the UI keeps pulsing on the predicted beat grid between captures,
 * so the pulse stays locked to the music even though the spectrum only arrives ~20 times a second.
 */
internal data class BeatInfo(val lastBeatNanos: Long, val intervalNanos: Long, val confidence: Float) {
    companion object {
        val None = BeatInfo(0L, 0L, 0f)
    }
}

/**
 * Detects kicks with an adaptive threshold on low-frequency spectral flux, and estimates the
 * tempo from the spacing of recent kicks (folded into 70–180 BPM so half/double time agree).
 */
internal class BeatTracker {
    private var previous = FloatArray(0)
    private var previousBass = 0f
    private val history = FloatArray(HISTORY)
    private var historySize = 0
    private var historyIndex = 0
    private var lastOnsetNanos = 0L
    private val intervals = ArrayDeque<Long>()
    private var info = BeatInfo.None

    fun reset() {
        previous = FloatArray(0)
        previousBass = 0f
        historySize = 0
        historyIndex = 0
        lastOnsetNanos = 0L
        intervals.clear()
        info = BeatInfo.None
    }

    fun update(bands: FloatArray, bass: Float, nowNanos: Long): BeatInfo {
        if (previous.size != bands.size) previous = FloatArray(bands.size)
        // Positive change only (energy arriving), weighted towards the low end where kicks live.
        val lowCount = (bands.size / 3).coerceAtLeast(1)
        var flux = 0f
        for (i in bands.indices) {
            val rise = (bands[i] - previous[i]).coerceAtLeast(0f)
            flux += rise * if (i < lowCount) 1f else 0.25f
        }
        flux = flux / lowCount + (bass - previousBass).coerceAtLeast(0f) * 1.5f
        bands.copyInto(previous)
        previousBass = bass

        var mean = 0f
        for (i in 0 until historySize) mean += history[i]
        mean = if (historySize > 0) mean / historySize else 0f
        var variance = 0f
        for (i in 0 until historySize) variance += (history[i] - mean) * (history[i] - mean)
        val deviation = if (historySize > 0) kotlin.math.sqrt(variance / historySize) else 0f
        history[historyIndex] = flux
        historyIndex = (historyIndex + 1) % HISTORY
        if (historySize < HISTORY) historySize++

        val threshold = maxOf(MIN_FLUX, mean + deviation * 1.35f)
        val sinceLast = nowNanos - lastOnsetNanos
        val isOnset = historySize >= MIN_HISTORY && flux > threshold && (lastOnsetNanos == 0L || sinceLast >= MIN_INTERVAL_NANOS)
        if (isOnset) {
            if (lastOnsetNanos != 0L && sinceLast <= MAX_INTERVAL_NANOS) {
                intervals.addLast(sinceLast)
                if (intervals.size > MAX_INTERVALS) intervals.removeFirst()
            }
            lastOnsetNanos = nowNanos
            val (interval, confidence) = estimateTempo(intervals)
            info = BeatInfo(nowNanos, interval, confidence)
        } else if (lastOnsetNanos != 0L && nowNanos - lastOnsetNanos > SILENCE_NANOS) {
            // Breakdown or silence: stop predicting beats until the kicks come back.
            intervals.clear()
            info = info.copy(confidence = 0f)
        }
        return info
    }

    companion object {
        private const val HISTORY = 24 // ≈1.2 s of captures at 20 Hz
        private const val MIN_HISTORY = 6
        private const val MIN_FLUX = 0.045f
        private const val MIN_INTERVAL_NANOS = 280_000_000L // ≤ 214 BPM
        private const val MAX_INTERVAL_NANOS = 2_000_000_000L
        private const val SILENCE_NANOS = 2_500_000_000L
        private const val MAX_INTERVALS = 12
        private const val MIN_BEAT_NANOS = 333_333_333L // 180 BPM
        private const val MAX_BEAT_NANOS = 857_142_857L // 70 BPM

        /** Median inter-onset interval folded into 70–180 BPM, and the share of intervals that agree with it. */
        fun estimateTempo(intervals: Collection<Long>): Pair<Long, Float> {
            if (intervals.size < 3) return 0L to 0f
            val folded = intervals.map { fold(it) }.sorted()
            val median = folded[folded.size / 2]
            val agreeing = folded.count { kotlin.math.abs(it - median) <= median * 0.08 }
            return median to agreeing.toFloat() / folded.size
        }

        private fun fold(interval: Long): Long {
            var i = interval
            while (i > MAX_BEAT_NANOS) i /= 2
            while (i < MIN_BEAT_NANOS) i *= 2
            return i
        }
    }
}

/**
 * Automatic gain: loud, heavily mastered songs no longer pin every bar at full height, and quiet
 * songs still move. Each band is measured against its own recent peak and the loudest band's peak,
 * so bars stay lively while the overall shape of the spectrum survives.
 */
internal class SpectrumNormalizer {
    private var peaks = FloatArray(0)
    private var globalPeak = FLOOR

    fun reset() {
        peaks = FloatArray(0)
        globalPeak = FLOOR
    }

    fun normalize(bands: FloatArray, elapsedSeconds: Float): FloatArray {
        if (peaks.size != bands.size) peaks = FloatArray(bands.size) { FLOOR }
        val decay = exp(-elapsedSeconds.coerceIn(0f, 1f) / PEAK_DECAY_SECONDS)
        globalPeak = maxOf(FLOOR, globalPeak * decay, bands.maxOrNull() ?: 0f)
        return FloatArray(bands.size) { i ->
            peaks[i] = maxOf(FLOOR, peaks[i] * decay, bands[i])
            val level = 0.5f * bands[i] / peaks[i] + 0.5f * bands[i] / globalPeak
            // A gentle curve keeps quiet parts low so the loud hits stand out.
            level.coerceIn(0f, 1f).let { it * it * (1.6f - 0.6f * it) }
        }
    }

    private companion object {
        const val FLOOR = 0.2f
        const val PEAK_DECAY_SECONDS = 3f
    }
}

/**
 * How strongly the bars should kick right now (1 on the beat, decaying quickly). With a confident
 * tempo the pulse repeats on the predicted grid, so a missed or late capture doesn't drop a beat.
 */
internal fun beatPulse(
    nowNanos: Long,
    beat: BeatInfo?,
    decaySeconds: Float = PULSE_DECAY_SECONDS,
    riseSeconds: Float = 0f,
): Float {
    if (beat == null || beat.lastBeatNanos == 0L) return 0f
    val since = (nowNanos - beat.lastBeatNanos).coerceAtLeast(0L)
    val predicting = beat.confidence >= 0.5f && beat.intervalNanos > 0 && since < beat.intervalNanos * 8
    val t = (if (predicting) since % beat.intervalNanos else since) / 1_000_000_000f
    // An optional short swell into the beat softens the hit; the decay then sets how long it lingers.
    if (riseSeconds > 0f && t < riseSeconds) return t / riseSeconds
    return exp(-(t - riseSeconds).coerceAtLeast(0f) / decaySeconds)
}

private const val PULSE_DECAY_SECONDS = 0.11f

/** Bar level: the band's own movement, a kick on every beat (strongest in the bass), and a snare accent. */
internal fun beatSyncedLevel(bandLevel: Float, pulse: Float, snareLevel: Float, position: Float): Float {
    val p = position.coerceIn(0f, 1f)
    val band = bandLevel.coerceIn(0f, 1f)
    val kick = pulse.coerceIn(0f, 1f) * (0.55f - 0.35f * p)
    val base = band + (1f - band) * kick
    val weight = (1f - kotlin.math.abs(p - 0.68f) / 0.32f).coerceIn(0f, 1f)
    return (base + (1f - base) * snareLevel.coerceIn(0f, 1f) * weight * 0.4f).coerceIn(0f, 1f)
}

internal class SnareTransientTracker {
    private var previousBody = 0f
    private var previousSnap = 0f
    private var transient = 0f

    fun reset() {
        previousBody = 0f
        previousSnap = 0f
        transient = 0f
    }

    fun update(bands: FloatArray, fftSize: Int, samplingRateMilliHz: Int, elapsedSeconds: Float): Float {
        if (bands.isEmpty() || fftSize < 4 || samplingRateMilliHz <= 0) {
            reset()
            return 0f
        }
        val highestHz = minOf(12_000.0, (fftSize / 2 - 1) * (samplingRateMilliHz / 1000.0 / fftSize))
        val lowestHz = minOf(40.0, highestHz)
        val logRange = ln(highestHz / lowestHz)
        var body = 0f
        var snap = 0f
        var bodyCount = 0
        var snapCount = 0
        bands.forEachIndexed { index, level ->
            val hz = lowestHz * exp((index + 0.5) / bands.size * logRange)
            when {
                hz in 300.0..2500.0 -> { body += level; bodyCount++ }
                hz > 2500.0 && hz <= 8000.0 -> { snap += level; snapCount++ }
            }
        }
        if (bodyCount == 0 || snapCount == 0) {
            reset()
            return 0f
        }
        body /= bodyCount
        snap /= snapCount
        // A snare-like hit has a simultaneous rise in its body and bright noise.
        val onset = ((minOf(body - previousBody, snap - previousSnap) - 0.035f) * 2.5f).coerceIn(0f, 1f)
        previousBody = body
        previousSnap = snap
        transient = maxOf(onset, transient * exp(-elapsedSeconds.coerceIn(0f, 1f) / 0.09f))
        return transient
    }
}

internal fun analyzeSpectrum(fft: ByteArray, samplingRateMilliHz: Int, count: Int): AudioSpectrum {
    require(count > 0)
    require(samplingRateMilliHz > 0)
    val lastBin = fft.size / 2 - 1
    if (lastBin < 1) return AudioSpectrum(FloatArray(count), 0f)

    val binHz = samplingRateMilliHz / 1000.0 / fft.size
    val highestHz = minOf(12_000.0, lastBin * binHz)
    val lowestHz = minOf(40.0, highestHz)
    val logRange = ln(highestHz / lowestHz)

    fun normalizedMagnitude(rawMagnitude: Double): Float {
        val magnitude = (rawMagnitude - 2.0).coerceAtLeast(0.0)
        return sqrt((magnitude / 178.0).coerceIn(0.0, 1.0)).toFloat()
    }

    fun magnitudeAt(bin: Int): Float {
        val real = fft[bin * 2].toInt()
        val imaginary = fft[bin * 2 + 1].toInt()
        return normalizedMagnitude(sqrt((real * real + imaginary * imaginary).toDouble()))
    }

    val bands = FloatArray(count) { band ->
        val lowerHz = lowestHz * exp(band.toDouble() / count * logRange)
        val upperHz = lowestHz * exp((band + 1).toDouble() / count * logRange)
        val first = ceil(lowerHz / binHz).toInt().coerceIn(1, lastBin)
        val last = floor(upperHz / binHz).toInt().coerceAtMost(lastBin)
        if (last < first) {
            magnitudeAt(((lowerHz + upperHz) / 2 / binHz).roundToInt().coerceIn(1, lastBin))
        } else {
            var energy = 0.0
            for (bin in first..last) {
                val real = fft[bin * 2].toInt()
                val imaginary = fft[bin * 2 + 1].toInt()
                energy += (real * real + imaginary * imaginary).toDouble()
            }
            normalizedMagnitude(sqrt(energy / (last - first + 1)))
        }
    }
    val firstBassBin = ceil(40.0 / binHz).toInt().coerceAtLeast(1)
    val lastBassBin = floor(180.0 / binHz).toInt().coerceAtMost(lastBin)
    var bass = 0f
    for (bin in firstBassBin..lastBassBin) {
        bass = maxOf(bass, magnitudeAt(bin))
    }
    return AudioSpectrum(bands, bass)
}

internal fun smoothLevel(previous: Float, target: Float, elapsedSeconds: Float, attackSeconds: Float, releaseSeconds: Float): Float {
    val elapsed = elapsedSeconds.coerceIn(0f, 0.1f)
    val timeConstant = if (target > previous) attackSeconds else releaseSeconds
    return previous + (target - previous) * (1f - exp(-elapsed / timeConstant))
}

internal fun smoothSpectrum(
    previous: FloatArray,
    target: FloatArray,
    elapsedSeconds: Float,
    attackSeconds: Float = 0.014f,
    releaseSeconds: Float = 0.12f,
): FloatArray {
    return FloatArray(target.size) { index ->
        val old = previous.getOrElse(index) { 0f }
        smoothLevel(old, target[index], elapsedSeconds, attackSeconds, releaseSeconds)
    }
}

internal fun spectrumLevelAt(bands: FloatArray, position: Float): Float {
    if (bands.isEmpty()) return 0f
    val bandPosition = position.coerceIn(0f, 1f) * (bands.size - 1)
    val lower = bandPosition.toInt()
    val upper = (lower + 1).coerceAtMost(bands.lastIndex)
    val fraction = bandPosition - lower
    return bands[lower] + (bands[upper] - bands[lower]) * fraction
}

internal fun beatReactiveLevel(bandLevel: Float, bassLevel: Float): Float =
    bandLevel + (1f - bandLevel) * bassLevel * 0.5f

internal fun snareReactiveLevel(bandLevel: Float, bassLevel: Float, snareLevel: Float, position: Float): Float {
    val base = beatReactiveLevel(bandLevel, bassLevel)
    val weight = (1f - kotlin.math.abs(position.coerceIn(0f, 1f) - 0.68f) / 0.32f).coerceIn(0f, 1f)
    return base + (1f - base) * snareLevel.coerceIn(0f, 1f) * weight * 0.4f
}
