package com.nathaniel.tvhome

import com.nathaniel.tvhome.media.analyzeSpectrum
import com.nathaniel.tvhome.media.beatReactiveLevel
import com.nathaniel.tvhome.media.spectrumLevelAt
import com.nathaniel.tvhome.media.smoothLevel
import com.nathaniel.tvhome.media.smoothSpectrum
import com.nathaniel.tvhome.media.SnareTransientTracker
import com.nathaniel.tvhome.media.snareReactiveLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyAudioVisualizerTest {
    private val sampleRate = 48_000_000

    @Test
    fun silenceProducesEmptySpectrum() {
        val result = analyzeSpectrum(ByteArray(1024), sampleRate, 36)
        assertTrue(result.bands.all { it == 0f })
        assertEquals(0f, result.bass, 0f)
    }

    @Test
    fun fftProducesOneBoundedValuePerBand() {
        val fft = ByteArray(1024) { 64 }

        val bands = analyzeSpectrum(fft, sampleRate, 36).bands

        assertEquals(36, bands.size)
        assertTrue(bands.all { it in 0f..1f })
        assertTrue(bands.any { it > 0f })
    }

    @Test
    fun quietAudioIsVisibleButNoiseIsSuppressed() {
        val quiet = ByteArray(1024)
        quiet[2] = 8
        val noise = ByteArray(1024)
        noise[2] = 1

        assertTrue(analyzeSpectrum(quiet, sampleRate, 36).bands[0] > 0.15f)
        assertEquals(0f, analyzeSpectrum(noise, sampleRate, 36).bands[0], 0f)
    }

    @Test
    fun spectrumRisesQuicklyAndFallsSmoothly() {
        val rising = smoothSpectrum(floatArrayOf(0f), floatArrayOf(1f), 0.05f)[0]
        val falling = smoothSpectrum(floatArrayOf(1f), floatArrayOf(0f), 0.05f)[0]

        assertTrue(rising > 0.9f)
        assertTrue(falling > 0.65f && falling < 0.67f)
    }

    @Test
    fun allFrequencyBandsRespondWithinOneFrame() {
        val levels = smoothSpectrum(floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 0.5f, 0.25f), 1f / 60f)

        assertTrue(levels[0] > 0.69f)
        assertTrue(levels[1] > 0.34f)
        assertTrue(levels[2] > 0.17f)
    }

    @Test
    fun smoothingIsIndependentOfFrameRate() {
        val target = floatArrayOf(1f)
        val oneFrame = smoothSpectrum(floatArrayOf(0f), target, 0.05f)[0]
        var multipleFrames = floatArrayOf(0f)
        repeat(5) { multipleFrames = smoothSpectrum(multipleFrames, target, 0.01f) }

        assertEquals(oneFrame, multipleFrames[0], 0.0001f)
    }

    @Test
    fun interpolatesBetweenFrequencyBands() {
        val bands = floatArrayOf(0f, 1f)
        assertEquals(0f, spectrumLevelAt(bands, 0f), 0.0001f)
        assertEquals(0.5f, spectrumLevelAt(bands, 0.5f), 0.0001f)
        assertEquals(1f, spectrumLevelAt(bands, 1f), 0.0001f)
    }

    @Test
    fun bassDetectionUsesSampleRateAndIgnoresHigherFrequencies() {
        for (rate in listOf(44_100_000, 48_000_000)) {
            val bassFft = ByteArray(1024)
            val highFft = ByteArray(1024)
            val bassBin = (100.0 * bassFft.size * 1000 / rate).toInt()
            val highBin = (1000.0 * highFft.size * 1000 / rate).toInt()
            bassFft[bassBin * 2] = 100
            highFft[highBin * 2] = 100

            val bass = analyzeSpectrum(bassFft, rate, 36)
            val high = analyzeSpectrum(highFft, rate, 36)
            assertTrue(bass.bass > 0.7f)
            assertEquals(0f, high.bass, 0f)
            assertTrue(bass.bands.take(10).any { it > 0.7f })
            assertTrue(high.bands.drop(10).any { it > 0.1f })
        }
    }

    @Test
    fun bassPulseIsFastAndPreservesIndividualBandMovement() {
        assertTrue(smoothLevel(0f, 1f, 0.05f, 0.02f, 0.12f) > 0.9f)
        assertEquals(0f, beatReactiveLevel(0f, 0f), 0f)
        assertEquals(0.5f, beatReactiveLevel(0f, 1f), 0.0001f)
        assertEquals(0.4f, beatReactiveLevel(0.4f, 0f), 0.0001f)
        assertEquals(0.55f, beatReactiveLevel(0.4f, 0.5f), 0.0001f)
        assertEquals(1f, beatReactiveLevel(1f, 1f), 0f)
        assertTrue(beatReactiveLevel(0.7f, 0.5f) > beatReactiveLevel(0.2f, 0.5f))
    }

    @Test
    fun bassBoostFollowsAudioWithoutForcingAFullLengthPulse() {
        val fft = ByteArray(1024)
        fft[2 * 2] = 100
        val bass = analyzeSpectrum(fft, sampleRate, 36).bass
        val bassDrivenLevel = beatReactiveLevel(0f, bass)

        assertTrue(bassDrivenLevel > 0.35f)
        assertTrue(bassDrivenLevel < 0.5f)
        assertEquals(0f, beatReactiveLevel(0f, analyzeSpectrum(ByteArray(1024), sampleRate, 36).bass), 0f)
    }

    @Test
    fun narrowHighFrequencyToneRemainsVisibleAcrossWideBands() {
        val fft = ByteArray(1024)
        fft[160 * 2] = 100
        val bands = analyzeSpectrum(fft, sampleRate, 36).bands

        assertTrue(bands.drop(20).maxOrNull()!! > 0.25f)
        assertEquals(0f, analyzeSpectrum(fft, sampleRate, 36).bass, 0f)
    }

    @Test
    fun snareLikeBroadbandHitProducesBriefTransientAtCommonSampleRates() {
        for (rate in listOf(44_100_000, 48_000_000)) {
            val fft = ByteArray(1024)
            for (bin in 1 until fft.size / 2) {
                val hz = bin * rate / 1000.0 / fft.size
                if (hz in 300.0..8000.0) fft[bin * 2] = 100
            }
            val bands = analyzeSpectrum(fft, rate, 36).bands
            val tracker = SnareTransientTracker()
            val hit = tracker.update(bands, fft.size, rate, 0.05f)
            val sustained = tracker.update(bands, fft.size, rate, 0.09f)
            val decayed = tracker.update(bands, fft.size, rate, 0.18f)

            assertTrue(hit > 0.5f)
            assertTrue(sustained < hit * 0.38f)
            assertTrue(decayed < 0.06f)
            tracker.reset()
            assertTrue(tracker.update(bands, fft.size, rate, 0.05f) > 0.5f)
        }
    }

    @Test
    fun bassOrHighFrequencyAloneDoesNotTriggerSnareAccent() {
        for (range in listOf(40.0..180.0, 3000.0..8000.0)) {
            val fft = ByteArray(1024)
            for (bin in 1 until fft.size / 2) {
                val hz = bin * sampleRate / 1000.0 / fft.size
                if (hz in range) fft[bin * 2] = 100
            }
            val bands = analyzeSpectrum(fft, sampleRate, 36).bands
            assertEquals(0f, SnareTransientTracker().update(bands, fft.size, sampleRate, 0.05f), 0f)
        }
    }

    @Test
    fun snareAccentPreservesBassResponseAndIndividualBandMovement() {
        assertEquals(beatReactiveLevel(0.2f, 0.5f), snareReactiveLevel(0.2f, 0.5f, 1f, 0f), 0f)
        assertEquals(beatReactiveLevel(0.2f, 0.5f), snareReactiveLevel(0.2f, 0.5f, 0f, 0.68f), 0f)
        val quiet = snareReactiveLevel(0.2f, 0f, 1f, 0.68f)
        val loud = snareReactiveLevel(0.7f, 0f, 1f, 0.68f)
        assertTrue(quiet > 0.2f && quiet < 1f)
        assertTrue(loud > quiet && loud < 1f)
    }
}
