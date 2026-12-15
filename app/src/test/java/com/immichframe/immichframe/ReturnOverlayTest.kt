package com.immichframe.immichframe

import android.content.Context
import android.content.Intent
import android.view.WindowManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReturnOverlayTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun windowManager(): WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun windowShadow(): ShadowWindowManagerImpl =
        Shadow.extract(windowManager())

    @After
    fun tearDown() {
        ShadowSettings.setCanDrawOverlays(false)
        ShadowWindowManagerImpl.reset()
    }

    @Test
    fun show_doesNothingWithoutPermission() {
        ShadowSettings.setCanDrawOverlays(false)
        val overlay = ReturnOverlay(context)

        assertFalse(overlay.canShow())
        overlay.show()
        assertTrue(windowShadow().views.isEmpty())
        overlay.hide()
    }

    @Test
    fun show_addsViewAndClickReturnsToApp() {
        ShadowSettings.setCanDrawOverlays(true)
        val overlay = ReturnOverlay(context)
        assertTrue(overlay.canShow())

        overlay.show()
        assertEquals(1, windowShadow().views.size)
        // Showing twice must not stack two buttons
        overlay.show()
        assertEquals(1, windowShadow().views.size)

        windowShadow().views.first().performClick()

        val started = Shadows.shadowOf(context).nextStartedActivity
        assertNotNull(started)
        assertEquals(SettingsActivity::class.java.name, started.component?.className)
        assertTrue("must clear Android settings above us", started.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue("must reuse the existing settings activity", started.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(windowShadow().views.isEmpty())
    }
}
