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
                                    val elapsed = if (lastCaptureNanos == 0L) 0f else (now - lastCaptureNanos) / 1_000_000_000f
                                    lastCaptureNanos = now
                                    _bands.value = spectrum.copy(
                                        snare = snareTracker.update(spectrum.bands, fft.size, samplingRate, elapsed),
                                    )
                                } else {
                                    Log.w(TAG, "Audio visualization returned an invalid sample rate: $samplingRate")
                                    snareTracker.reset()
                                    lastCaptureNanos = 0L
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
        snareTracker.reset()
        lastCaptureNanos = 0L
        try {
            current.setEnabled(false)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not disable Party Mode audio visualization cleanly", e)
        } finally {
            current.release()
        }
    }
}

internal data class AudioSpectrum(val bands: FloatArray, val bass: Float, val snare: Float = 0f)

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

internal fun smoothSpectrum(previous: FloatArray, target: FloatArray, elapsedSeconds: Float): FloatArray {
    return FloatArray(target.size) { index ->
        val old = previous.getOrElse(index) { 0f }
        smoothLevel(old, target[index], elapsedSeconds, 0.014f, 0.12f)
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
