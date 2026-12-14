package com.immichframe.immichframe

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import com.google.android.material.appbar.MaterialToolbar

class SettingsActivity : AppCompatActivity(),
    PreferenceFragmentCompat.OnPreferenceStartScreenCallback {

    private lateinit var returnOverlay: ReturnOverlay
    private var overlayHintShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        returnOverlay = ReturnOverlay(this)

        val toolbar = findViewById<MaterialToolbar>(R.id.settingsToolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { returnToMainMenu() }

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
     * user to an Android settings screen. If the overlay permission has not been
     * granted yet, hints where to grant it (see the Floating Return Button
     * preference) instead of hijacking the requested settings screen.
     */
    fun showReturnOverlay() {
        if (returnOverlay.canShow()) {
            returnOverlay.show()
            return
        }
        if (overlayHintShown) return
        overlayHintShown = true
        Toast.makeText(
            this,
            "Allow 'display over other apps' in Device Settings to get the return button",
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * Toolbar back button: always jump to the main settings menu, no matter how
     * deep the current screen is. From the main menu it closes Settings.
     */
    internal fun returnToMainMenu() {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack(
                null,
                androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        } else {
            finish()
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
            val fragment = supportFragmentManager.findFragmentById(R.id.settingsContent)
            val title = (fragment as? SettingsFragment)?.preferenceScreen?.title
            supportActionBar?.title = title?.takeIf { it.isNotBlank() } ?: "Settings"
        }
        return true
    }
}
