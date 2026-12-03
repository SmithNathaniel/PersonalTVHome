package com.nathaniel.tvhome

import com.nathaniel.tvhome.media.PartyAudioVisualizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class PartyAudioVisualizerFailureTest {
    @Test
    fun initializationFailureKeepsFallbackAvailableAndCanRetry() {
        var attempts = 0
        var failures = 0
        val visualizer = PartyAudioVisualizer(
            createVisualizer = {
                attempts++
                throw RuntimeException("Cannot initialize Visualizer engine, error: -3")
            },
            reportInitializationFailure = { failures++ },
        )

        assertFalse(visualizer.start())
        assertNull(visualizer.bands.value)
        visualizer.stop()
        assertFalse(visualizer.start())
        assertEquals(2, attempts)
        assertEquals(2, failures)
    }
}
