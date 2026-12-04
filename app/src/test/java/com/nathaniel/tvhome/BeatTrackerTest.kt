package com.nathaniel.tvhome

import com.nathaniel.tvhome.media.BeatInfo
import com.nathaniel.tvhome.media.BeatTracker
import com.nathaniel.tvhome.media.SpectrumNormalizer
import com.nathaniel.tvhome.media.beatPulse
import com.nathaniel.tvhome.media.beatSyncedLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatTrackerTest {
    private val frameNanos = 50_000_000L // 20 Hz, a typical Visualizer capture rate

    /** Feeds a kick every [beatNanos] (bass and low bands spike for one capture) and returns the final state. */
    private fun feedKicks(tracker: BeatTracker, beatNanos: Long, seconds: Int): BeatInfo {
        var info = BeatInfo.None
        var t = 0L
        val quiet = FloatArray(36) { 0.15f }
        val kick = FloatArray(36) { if (it < 12) 0.9f else 0.2f }
        while (t < seconds * 1_000_000_000L) {
            val onBeat = t % beatNanos < frameNanos
            info = tracker.update(if (onBeat) kick else quiet, if (onBeat) 0.95f else 0.1f, t)
            t += frameNanos
        }
        return info
    }

    @Test fun locksOnToSteadyTempo() {
        val info = feedKicks(BeatTracker(), 500_000_000L, 10) // 120 BPM
        assertTrue("confidence ${info.confidence}", info.confidence >= 0.7f)
        assertEquals(500_000_000.0, info.intervalNanos.toDouble(), 60_000_000.0)
    }

    @Test fun foldsFastTempoIntoRange() {
        val (interval, confidence) = BeatTracker.estimateTempo(List(8) { 1_000_000_000L }) // 60 BPM → 120
        assertEquals(500_000_000L, interval)
        assertEquals(1f, confidence, 0f)
    }

    @Test fun steadyLoudBassIsNotABeat() {
        val tracker = BeatTracker()
        val bands = FloatArray(36) { 0.8f }
        var info = BeatInfo.None
        repeat(100) { info = tracker.update(bands, 0.9f, it * frameNanos) }
        assertEquals(0L, info.lastBeatNanos)
    }

    @Test fun pulseRepeatsOnPredictedGridWhenConfident() {
        val beat = BeatInfo(lastBeatNanos = 1_000_000_000L, intervalNanos = 500_000_000L, confidence = 0.9f)
        assertEquals(1f, beatPulse(1_000_000_000L, beat), 0.001f)
        assertEquals(1f, beatPulse(2_000_000_000L, beat), 0.001f) // two beats later, still on the grid
        assertTrue(beatPulse(1_250_000_000L, beat) < 0.15f) // off-beat is quiet
        val unsure = beat.copy(confidence = 0.2f)
        assertTrue(beatPulse(2_000_000_000L, unsure) < 0.01f) // without a tempo, no predicted beats
    }

    @Test fun partyPulseSwellsInAndLingersLonger() {
        val beat = BeatInfo(lastBeatNanos = 1_000_000_000L, intervalNanos = 500_000_000L, confidence = 0.9f)
        val at = { ms: Long -> 1_000_000_000L + ms * 1_000_000 }
        assertEquals(0.5f, beatPulse(at(20), beat, 0.22f, 0.04f), 0.01f) // halfway through the swell
        assertEquals(1f, beatPulse(at(40), beat, 0.22f, 0.04f), 0.01f) // peak
        assertTrue(beatPulse(at(150), beat, 0.22f, 0.04f) > beatPulse(at(150), beat)) // lingers longer than the snappy pulse
    }

    @Test fun kickIsStrongestInTheBass() {
        assertTrue(beatSyncedLevel(0.2f, 1f, 0f, 0f) > beatSyncedLevel(0.2f, 1f, 0f, 1f))
        assertEquals(0.2f, beatSyncedLevel(0.2f, 0f, 0f, 0f), 0.0001f)
        assertTrue(beatSyncedLevel(1f, 1f, 1f, 0.68f) <= 1f)
    }

    @Test fun normalizerStopsLoudSongsPinningEveryBar() {
        val normalizer = SpectrumNormalizer()
        val loud = FloatArray(36) { if (it % 2 == 0) 1f else 0.6f }
        var out = FloatArray(0)
        repeat(40) { out = normalizer.normalize(loud, 0.05f) }
        assertTrue(out.any { it < 0.9f }) // quieter bands are visibly lower
        assertTrue(out.all { it in 0f..1f })
    }
}
