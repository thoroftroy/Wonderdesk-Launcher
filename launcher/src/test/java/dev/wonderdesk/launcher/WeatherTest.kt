package dev.wonderdesk.launcher

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WeatherTest {
    @Test fun seasons_follow_the_hemisphere() {
        val jan = LocalDate.of(2026, 1, 15); val jul = LocalDate.of(2026, 7, 15); val oct = LocalDate.of(2026, 10, 1); val apr = LocalDate.of(2026, 4, 1)
        assertEquals(Weather.Season.WINTER, Weather.seasonFor(jan, 45.0))
        assertEquals(Weather.Season.SUMMER, Weather.seasonFor(jan, -34.0))
        assertEquals(Weather.Season.SUMMER, Weather.seasonFor(jul, 45.0))
        assertEquals(Weather.Season.WINTER, Weather.seasonFor(jul, -34.0))
        assertEquals(Weather.Season.AUTUMN, Weather.seasonFor(oct, 51.0))
        assertEquals(Weather.Season.SPRING, Weather.seasonFor(oct, -37.0))
        assertEquals(Weather.Season.SPRING, Weather.seasonFor(apr, 40.0))
        assertEquals(Weather.Season.WINTER, Weather.seasonFor(LocalDate.of(2026, 12, 1), 40.0))
        assertNull(Weather.seasonFor(jan, 5.0))          // no real seasons near the equator
        assertEquals(Weather.Season.WINTER, Weather.seasonFor(jan, null)) // unknown position: northern guess
    }

    @Test fun weather_codes_map_to_what_is_drawn() {
        val clear = Weather.fromCode(0, .05f, 1f, 20f)
        assertEquals(0f, clear.rain, 0f); assertEquals(0f, clear.snow, 0f); assertFalse(clear.storm)
        val rain = Weather.fromCode(63, .9f, 5f, 8f)
        assertTrue(rain.rain > .5f); assertEquals(0f, rain.snow, 0f)
        val snow = Weather.fromCode(75, 1f, 3f, -4f)
        assertEquals(1f, snow.snow, 0f); assertEquals(0f, snow.rain, 0f)
        val storm = Weather.fromCode(95, 1f, 20f, 18f)
        assertTrue(storm.storm); assertEquals(1f, storm.wind, 0f)
        assertEquals(1f, Weather.fromCode(45, .7f, 0f, 5f).fog, 0f)
        // Unknown codes still use the reported cloud cover and nothing falls.
        val odd = Weather.fromCode(42, .6f, 0f, 5f)
        assertEquals(.6f, odd.cloud, 1e-6f); assertEquals(0f, odd.rain, 0f)
    }
}
