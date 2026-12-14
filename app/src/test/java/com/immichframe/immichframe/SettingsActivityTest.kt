package com.immichframe.immichframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsActivityTest {

    @Test
    fun settingsActivity_opensAndWiresDeviceSettings() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.supportFragmentManager.executePendingTransactions()

        val fragment = activity.supportFragmentManager.fragments
            .filterIsInstance<SettingsFragment>()
            .firstOrNull()
        assertNotNull(fragment)
        assertNotNull(fragment!!.findPreference<androidx.preference.Preference>("screenBrightness"))
        assertNotNull(fragment.findPreference<androidx.preference.Preference>("mediaVolume"))
        assertNotNull(fragment.findPreference<androidx.preference.Preference>("deviceModel"))

        controller.pause().stop().destroy()
    }

    @Test
    fun deviceSettings_tapOpensNestedScreen() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.supportFragmentManager.executePendingTransactions()

        val root = activity.supportFragmentManager.fragments
            .filterIsInstance<SettingsFragment>()
            .first()
        val deviceSettings = root.findPreference<androidx.preference.PreferenceScreen>("device_settings")
        assertNotNull(deviceSettings)

        activity.onPreferenceStartScreen(root, deviceSettings!!)
        activity.supportFragmentManager.executePendingTransactions()

        val subScreen = activity.supportFragmentManager
            .findFragmentById(android.R.id.content) as SettingsFragment
        assertEquals("device_settings", subScreen.preferenceScreen?.key)

        controller.pause().stop().destroy()
    }
}
