package com.nathaniel.tvhome

import com.nathaniel.tvhome.lyrics.LyricLine
import com.nathaniel.tvhome.media.ArtworkFetcher
import com.nathaniel.tvhome.media.NowPlaying
import com.nathaniel.tvhome.ui.home.AUDIO_LATENCY_MS
import com.nathaniel.tvhome.ui.home.indexAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArtworkAndLyricSyncTest {

    private fun np(isPlaying: Boolean, advancing: Boolean) = NowPlaying(
        packageName = "p", platform = "P", title = "t", artist = "a", album = null, artwork = null,
        durationMs = 200_000, positionMs = 10_000, positionUpdatedAt = 1_000, speed = 1f,
        isPlaying = isPlaying, canPlayPause = true, canSkipNext = true, canSkipPrevious = true,
        isAdvancing = advancing,
    )

    @Test fun bufferingDoesNotAdvancePosition() {
        assertEquals(10_000, np(isPlaying = true, advancing = false).positionAt(6_000))
        assertEquals(15_000, np(isPlaying = true, advancing = true).positionAt(6_000))
    }

    @Test fun lyricLineIsNotShownBeforeItIsHeard() {
        val lines = listOf(LyricLine(0, "a"), LyricLine(10_000, "b"))
        assertEquals(0, indexAt(lines, 9_900))
        assertEquals(0, indexAt(lines, 10_000))
        assertEquals(1, indexAt(lines, 10_000 + AUDIO_LATENCY_MS))
    }

    @Test fun catalogueMatchRequiresTitleAndArtist() {
        assertTrue(ArtworkFetcher.matches("Izono (feat. X)", "Kelvin Momo, Babalwa M", "Izono", "Kelvin Momo"))
        assertTrue(ArtworkFetcher.matches("Beyoncé Song", "Beyoncé", "Beyonce Song", "Beyonce"))
        assertFalse(ArtworkFetcher.matches("Izono", "Kelvin Momo", "Izono", "Someone Else"))
        assertFalse(ArtworkFetcher.matches("Izono", "Kelvin Momo", "Different", "Kelvin Momo"))
    }

    @Test fun artworkUrlsAreUpgraded() {
        assertEquals(listOf("https://i.scdn.co/image/ab67616d0000b273abcdef1234567890"), ArtworkFetcher.candidatesFor("spotify:image:ab67616d0000b273abcdef1234567890"))
        assertEquals("https://example.com/a.jpg", ArtworkFetcher.candidatesFor("http://example.com/a.jpg").first())
        assertEquals("https://lh3.googleusercontent.com/abc=w640-h640-l90-rj", ArtworkFetcher.candidatesFor("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj").first())
    }
}
