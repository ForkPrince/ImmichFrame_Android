package com.immichframe.immichframe

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import com.google.android.material.appbar.MaterialToolbar

class SettingsActivity : AppCompatActivity(),
    PreferenceFragmentCompat.OnPreferenceStartScreenCallback {

    private lateinit var returnOverlay: ReturnOverlay
    private var overlayPermissionRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        returnOverlay = ReturnOverlay(this)

        val toolbar = findViewById<MaterialToolbar>(R.id.settingsToolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settingsContent, SettingsFragment())
                .commit()
        }
    }

    override fun onResume() {
        super.onResume()
        returnOverlay.hide()
    }

    override fun onDestroy() {
        super.onDestroy()
        returnOverlay.hide()
    }

    /**
     * Shows the floating "back to ImmichFrame" button before the app sends the
     * user to an Android settings screen. Asks for the overlay permission once
     * if it has not been granted yet.
     */
    fun showReturnOverlay() {
        if (returnOverlay.canShow()) {
            returnOverlay.show()
            return
        }
        if (overlayPermissionRequested) return
        overlayPermissionRequested = true
        Toast.makeText(
            this,
            "Allow 'display over other apps' to get the return button",
            Toast.LENGTH_LONG
        ).show()
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    "package:$packageName".toUri()
                )
            )
        } catch (_: Exception) {
        }
    }

    override fun onPreferenceStartScreen(
        caller: PreferenceFragmentCompat,
        pref: PreferenceScreen
    ): Boolean {
        val fragment = SettingsFragment().apply {
            arguments = Bundle().apply {
                putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, pref.key)
            }
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.settingsContent, fragment)
            .addToBackStack(pref.key)
            .commit()
        supportActionBar?.title = pref.title
        supportFragmentManager.addOnBackStackChangedListener {
            if (supportFragmentManager.backStackEntryCount == 0) {
                supportActionBar?.title = "Settings"
            }
        }
        return true
    }
}
