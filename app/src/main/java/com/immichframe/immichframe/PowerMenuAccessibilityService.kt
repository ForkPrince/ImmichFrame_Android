package com.immichframe.immichframe

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Minimal accessibility service whose only purpose is opening the system power
 * menu - Android has no public API for it. It does not read screen content or
 * accessibility events.
 */
class PowerMenuAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: PowerMenuAccessibilityService? = null
            private set
    }
}
