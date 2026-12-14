package com.immichframe.immichframe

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
}
