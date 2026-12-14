package com.immichframe.immichframe

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TextScaleTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun scalesProportionally() {
        val base = Helpers.cssFontSizeToSp("17px", context)
        assertEquals(base * 1.5f, Helpers.scaledFontSizeSp("17px", context, 150), 0.001f)
        assertEquals(base, Helpers.scaledFontSizeSp("17px", context, 100), 0.001f)
    }

    @Test
    fun clampsOutOfRange() {
        val base = Helpers.cssFontSizeToSp("17px", context)
        assertEquals(base * 0.5f, Helpers.scaledFontSizeSp("17px", context, 1), 0.001f)
        assertEquals(base * 2f, Helpers.scaledFontSizeSp("17px", context, 1000), 0.001f)
    }
}
