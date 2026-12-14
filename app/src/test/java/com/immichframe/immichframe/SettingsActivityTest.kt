package com.immichframe.immichframe

import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsActivityTest {

    @After
    fun tearDown() {
        ShadowSettings.setCanDrawOverlays(false)
    }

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
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        assertEquals("device_settings", subScreen.preferenceScreen?.key)

        controller.pause().stop().destroy()
    }

    @Test
    fun deviceSettings_backReturnsToRoot() {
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
        activity.onBackPressedDispatcher.onBackPressed()
        activity.supportFragmentManager.executePendingTransactions()

        val backAtRoot = activity.supportFragmentManager
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        assertNull(backAtRoot.preferenceScreen?.key)

        controller.pause().stop().destroy()
    }

    @Test
    fun showReturnOverlay_withoutPermission_doesNotLeaveTheApp() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()

        activity.showReturnOverlay()

        assertNull(Shadows.shadowOf(activity).nextStartedActivity)

        controller.pause().stop().destroy()
    }

    @Test
    fun showReturnOverlay_withPermission_doesNotLeaveTheApp() {
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()

        activity.showReturnOverlay()

        assertNull(Shadows.shadowOf(activity).nextStartedActivity)

        controller.pause().stop().destroy()
    }

    @Test
    fun overlayPermissionPreference_requestsPermissionWhenMissing() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.supportFragmentManager.executePendingTransactions()

        val fragment = activity.supportFragmentManager.fragments
            .filterIsInstance<SettingsFragment>()
            .first()
        val overlayPreference =
            fragment.findPreference<androidx.preference.Preference>("overlayPermission")
        assertNotNull(overlayPreference)

        overlayPreference!!.performClick()

        val started = Shadows.shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, started.action)

        controller.pause().stop().destroy()
    }

    @Test
    fun wifiScreen_opensWithoutCrashing() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.supportFragmentManager.executePendingTransactions()

        val root = activity.supportFragmentManager.fragments
            .filterIsInstance<SettingsFragment>()
            .first()
        val deviceSettings =
            root.findPreference<androidx.preference.PreferenceScreen>("device_settings")!!
        activity.onPreferenceStartScreen(root, deviceSettings)
        activity.supportFragmentManager.executePendingTransactions()

        val deviceFragment = activity.supportFragmentManager
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        val wifiScreen =
            deviceFragment.findPreference<androidx.preference.PreferenceScreen>("wifi_settings")!!
        activity.onPreferenceStartScreen(deviceFragment, wifiScreen)
        activity.supportFragmentManager.executePendingTransactions()

        val wifiFragment = activity.supportFragmentManager
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        assertEquals("wifi_settings", wifiFragment.preferenceScreen?.key)
        assertNotNull(wifiFragment.findPreference<androidx.preference.Preference>("wifiEnabled"))
        assertNotNull(wifiFragment.findPreference<androidx.preference.Preference>("wifiNetworks"))

        controller.pause().stop().destroy()
    }

    @Test
    fun toolbarBack_alwaysReturnsToMainMenu() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.supportFragmentManager.executePendingTransactions()

        var current = activity.supportFragmentManager
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        activity.onPreferenceStartScreen(
            current,
            current.findPreference<androidx.preference.PreferenceScreen>("device_settings")!!
        )
        activity.supportFragmentManager.executePendingTransactions()

        current = activity.supportFragmentManager
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        activity.onPreferenceStartScreen(
            current,
            current.findPreference<androidx.preference.PreferenceScreen>("wifi_settings")!!
        )
        activity.supportFragmentManager.executePendingTransactions()
        assertEquals(2, activity.supportFragmentManager.backStackEntryCount)

        activity.returnToMainMenu()
        activity.supportFragmentManager.executePendingTransactions()

        val root = activity.supportFragmentManager
            .findFragmentById(R.id.settingsContent) as SettingsFragment
        assertNull(root.preferenceScreen?.key)
        assertEquals(0, activity.supportFragmentManager.backStackEntryCount)

        activity.returnToMainMenu()
        assertTrue(activity.isFinishing)

        controller.pause().stop().destroy()
    }
}
