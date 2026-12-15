package com.immichframe.immichframe

import android.content.Context
import androidx.preference.PreferenceManager
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerSettingsCacheTest {

    private val settings = Helpers.ServerSettings(
        margin = "0",
        interval = 30,
        transitionDuration = 1.5,
        downloadImages = false,
        renewImagesDuration = 30,
        showClock = true,
        clockFormat = "HH:mm",
        showPhotoDate = true,
        photoDateFormat = "dd.MM.yyyy",
        showImageDesc = false,
        showPeopleDesc = false,
        showImageLocation = true,
        imageLocationFormat = "City,State,Country",
        primaryColor = "#FFFFFF",
        secondaryColor = "#000000",
        style = "none",
        baseFontSize = "17px",
        showWeatherDescription = true,
        unattendedMode = true,
        imageZoom = false,
        imageFill = false,
        layout = "splitview",
        language = "en",
        playAudio = false,
        weatherIconUrl = "https://openweathermap.org/img/wn/{IconId}.png",
        imageOrder = "random"
    )

    private fun context(): Context = RuntimeEnvironment.getApplication()

    @Test
    fun serverSettings_roundTrip() {
        Helpers.saveServerSettings(context(), settings)
        assertEquals(settings, Helpers.loadServerSettings(context()))
    }

    @Test
    fun serverSettings_rejectsInvalidJson() {
        PreferenceManager.getDefaultSharedPreferences(context()).edit()
            .putString("cachedServerSettings", "{not json")
            .apply()
        assertNull(Helpers.loadServerSettings(context()))
    }

    @Test
    fun serverSettings_rejectsIncompatibleCache() {
        val zeroInterval = settings.copy(interval = 0)
        PreferenceManager.getDefaultSharedPreferences(context()).edit()
            .putString("cachedServerSettings", Gson().toJson(zeroInterval))
            .apply()
        assertNull(Helpers.loadServerSettings(context()))
    }

    @Test
    fun serverSettings_rejectsIncompleteCache() {
        PreferenceManager.getDefaultSharedPreferences(context()).edit()
            .putString("cachedServerSettings", """{"interval": 30}""")
            .apply()
        assertNull(Helpers.loadServerSettings(context()))
    }
}
