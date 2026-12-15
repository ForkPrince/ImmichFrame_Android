package com.immichframe.immichframe

import android.content.Context
import androidx.preference.PreferenceManager
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsPreferencesTest {

    @Test
    fun settingsXml_inflatesWithExpectedKeys() {
        val context: Context = RuntimeEnvironment.getApplication()
        val screen = PreferenceManager(context)
            .inflateFromResource(context, R.xml.settings_view, null)

        val expectedKeys = listOf(
            "webview_url", "authSecret", "useWebView", "blurredBackground", "showCurrentDate",
            "settingsLock", "screenBrightness", "autoBrightness", "keepScreenOn",
            "textSizePercent", "screenOrientation", "openDisplaySettings", "mediaVolume",
            "openSoundSettings", "openDateTimeSettings", "openLanguageSettings",
            "wifi_settings", "wifiEnabled", "wifiStatus", "wifiScan", "wifiNetworks",
            "openWifiSystemSettings", "androidSettings", "overlayPermission", "clearImageCache",
            "deviceModel", "androidVersion", "appVersion", "screenResolution", "storageInfo",
            "ipAddress", "activeTimes", "active_schedule_edit", "active_schedule_admin",
            "powerScreenOff", "powerRestartApp", "powerReboot", "powerOffDevice", "closeSettings"
        )
        for (key in expectedKeys) {
            assertNotNull("Missing preference: $key", screen.findPreference(key))
        }
    }

    @Test
    fun settingsXml_deviceSettingsIsNestedScreen() {
        val context: Context = RuntimeEnvironment.getApplication()
        val screen = PreferenceManager(context)
            .inflateFromResource(context, R.xml.settings_view, null)

        val deviceSettings = screen.findPreference<androidx.preference.Preference>("device_settings")
        assertNotNull(deviceSettings)
        org.junit.Assert.assertTrue(deviceSettings is androidx.preference.PreferenceScreen)
        val deviceScreen = deviceSettings as androidx.preference.PreferenceScreen
        assertNotNull(deviceScreen.findPreference<androidx.preference.Preference>("screenBrightness"))
        assertNotNull(deviceScreen.findPreference<androidx.preference.Preference>("deviceModel"))
    }
}
