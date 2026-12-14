package com.immichframe.immichframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HelpersTest {

    @Test
    fun formatLocation_addsSpaceAfterCommas() {
        assertEquals(
            "Berlin, Berlin, Germany",
            Helpers.formatLocation("Berlin,Berlin,Germany")
        )
    }

    @Test
    fun formatLocation_trimsAndDropsEmptyParts() {
        assertEquals("Berlin, Germany", Helpers.formatLocation(" Berlin, , Germany ,"))
    }

    @Test
    fun formatLocation_keepsSinglePart() {
        assertEquals("Berlin", Helpers.formatLocation("Berlin"))
    }

    @Test
    fun formatLocation_handlesEmpty() {
        assertEquals("", Helpers.formatLocation(""))
        assertEquals("", Helpers.formatLocation(" , , "))
    }

    @Test
    fun weatherIconFor_mapsOpenWeatherMapIds() {
        assertEquals(R.drawable.ic_weather_sunny, Helpers.weatherIconFor("01d"))
        assertEquals(R.drawable.ic_weather_night, Helpers.weatherIconFor("01n"))
        assertEquals(R.drawable.ic_weather_partly_cloudy, Helpers.weatherIconFor("02d"))
        assertEquals(R.drawable.ic_weather_night_partly_cloudy, Helpers.weatherIconFor("02n"))
        assertEquals(R.drawable.ic_weather_cloudy, Helpers.weatherIconFor("03d"))
        assertEquals(R.drawable.ic_weather_cloudy, Helpers.weatherIconFor("04n"))
        assertEquals(R.drawable.ic_weather_rainy, Helpers.weatherIconFor("09d"))
        assertEquals(R.drawable.ic_weather_pouring, Helpers.weatherIconFor("10n"))
        assertEquals(R.drawable.ic_weather_lightning, Helpers.weatherIconFor("11d"))
        assertEquals(R.drawable.ic_weather_snowy, Helpers.weatherIconFor("13n"))
        assertEquals(R.drawable.ic_weather_fog, Helpers.weatherIconFor("50d"))
    }

    @Test
    fun weatherIconFor_usesFirstIdAndHandlesUnknown() {
        assertEquals(R.drawable.ic_weather_pouring, Helpers.weatherIconFor("10d,01d"))
        assertNull(Helpers.weatherIconFor("99d"))
        assertNull(Helpers.weatherIconFor(""))
        assertNull(Helpers.weatherIconFor(null))
    }
}
