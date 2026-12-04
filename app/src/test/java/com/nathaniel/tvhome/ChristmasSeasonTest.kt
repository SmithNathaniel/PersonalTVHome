package com.nathaniel.tvhome

import com.nathaniel.tvhome.ui.home.christmasCountdown
import com.nathaniel.tvhome.ui.home.festiveGreeting
import com.nathaniel.tvhome.wallpaper.WallpaperCatalog
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChristmasSeasonTest {
    @Test
    fun christmasThemeRunsFromDecemberFirstThroughDecemberTwentyFifth() {
        assertFalse(WallpaperCatalog.isChristmasSeason(LocalDate.of(2026, 11, 30)))
        assertTrue(WallpaperCatalog.isChristmasSeason(LocalDate.of(2026, 12, 1)))
        assertTrue(WallpaperCatalog.isChristmasSeason(LocalDate.of(2026, 12, 25)))
        assertFalse(WallpaperCatalog.isChristmasSeason(LocalDate.of(2026, 12, 26)))
    }

    @Test
    fun headerWordingFollowsTheDaysToChristmas() {
        fun d(day: Int) = LocalDate.of(2026, 12, day)
        assertEquals("Season's greetings", festiveGreeting(d(3)))
        assertEquals("Merry Christmas", festiveGreeting(d(24)))
        assertEquals("Merry Christmas", festiveGreeting(d(25)))
        assertEquals("24 days to Christmas", christmasCountdown(d(1)))
        assertEquals("22 days to Christmas", christmasCountdown(d(3)))
        assertEquals("3 days to Christmas", christmasCountdown(d(22)))
        assertEquals("Tomorrow's Christmas Eve", christmasCountdown(d(23)))
        assertEquals("Christmas Eve", christmasCountdown(d(24)))
        assertEquals("Christmas Day", christmasCountdown(d(25)))
        assertNull(christmasCountdown(d(26)))
        assertNull(christmasCountdown(LocalDate.of(2026, 11, 30)))
        assertTrue((1..25).mapNotNull { christmasCountdown(d(it)) }.none { it.startsWith("1 days") })
    }

    @Test
    fun chosenChristmasPhotoIsKeptDuringTheSeason() {
        val tree = WallpaperCatalog.christmasWallpapers[1].id
        assertEquals(tree, WallpaperCatalog.seasonalWallpaperId(tree, christmasSeason = true))
        assertEquals(WallpaperCatalog.christmas.id, WallpaperCatalog.seasonalWallpaperId("unsplash-1562181839-802c025c3738", christmasSeason = true))
        assertEquals("unsplash-1562181839-802c025c3738", WallpaperCatalog.seasonalWallpaperId("unsplash-1562181839-802c025c3738", christmasSeason = false))
        assertTrue(WallpaperCatalog.christmasWallpapers.all { it in WallpaperCatalog.all })
    }

    @Test
    fun christmasPhotosTakeTurnsEveryTwentyMinutes() {
        val photos = WallpaperCatalog.christmasWallpapers
        val first = photos[0].id
        val slotLength = WallpaperCatalog.CHRISTMAS_ROTATION_MS
        assertEquals(WallpaperCatalog.christmasSlot(0L), WallpaperCatalog.christmasSlot(slotLength - 1))
        assertEquals(1L, WallpaperCatalog.christmasSlot(slotLength))
        assertEquals(photos[1].id, WallpaperCatalog.seasonalWallpaperId(first, true, slot = 1))
        assertEquals(first, WallpaperCatalog.seasonalWallpaperId(first, true, slot = photos.size.toLong()))
        assertEquals(7, photos.size)
    }
}