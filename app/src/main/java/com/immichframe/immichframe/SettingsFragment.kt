package com.immichframe.immichframe

import android.annotation.SuppressLint
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.text.InputType
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.DateFormatSymbols
import java.util.Locale

class SettingsFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_view, rootKey)
        val chkUseWebView = findPreference<SwitchPreferenceCompat>("useWebView")
        val chkBlurredBackground = findPreference<SwitchPreferenceCompat>("blurredBackground")
        val chkShowCurrentDate = findPreference<SwitchPreferenceCompat>("showCurrentDate")
        val chkActiveTimes = findPreference<SwitchPreferenceCompat>("activeTimes")
        val editActiveSchedule = findPreference<Preference>("active_schedule_edit")
        val adminActiveSchedule = findPreference<Preference>("active_schedule_admin")


        //obfuscate the authSecret
        val authPref = findPreference<EditTextPreference>("authSecret")
        authPref?.setOnBindEditTextListener { editText ->
            editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        // Update visibility based on switches
        val useWebView = chkUseWebView?.isChecked ?: false
        chkBlurredBackground?.isVisible = !useWebView
        chkShowCurrentDate?.isVisible = !useWebView
        val activeTimes = chkActiveTimes?.isChecked ?: false
        editActiveSchedule?.isVisible = activeTimes
        adminActiveSchedule?.isVisible = activeTimes
        updateAdminSummary(adminActiveSchedule)
        updateScheduleSummary(editActiveSchedule)

        // React to changes
        chkUseWebView?.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue as Boolean
            chkBlurredBackground?.isVisible = !value
            chkShowCurrentDate?.isVisible = !value
            //add android settings button
            true
        }
        chkActiveTimes?.setOnPreferenceChangeListener { _, newValue ->
            val value = newValue as Boolean
            editActiveSchedule?.isVisible = value
            adminActiveSchedule?.isVisible = value
            true
        }
        editActiveSchedule?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), ActiveScheduleActivity::class.java))
            true
        }
        adminActiveSchedule?.setOnPreferenceClickListener {
            val dpm = requireContext()
                .getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val component = FrameDeviceAdminReceiver.componentName(requireContext())
            if (dpm.isAdminActive(component)) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Screen-Off Permission")
                    .setMessage("ImmichFrame can already turn the screen off. Disable this permission?")
                    .setPositiveButton("Disable") { _, _ ->
                        dpm.removeActiveAdmin(component)
                        // removeActiveAdmin applies asynchronously; refresh once it takes effect.
                        Handler(Looper.getMainLooper()).postDelayed({
                            updateAdminSummary(adminActiveSchedule)
                        }, 500)
                    }
                    .setNegativeButton("Keep", null)
                    .show()
            } else {
                requestDeviceAdmin()
            }
            true
        }
        val chkSettingsLock = findPreference<SwitchPreferenceCompat>("settingsLock")
        chkSettingsLock?.setOnPreferenceChangeListener { _, newValue ->
            val enabling = newValue as Boolean
            if (enabling) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Confirm Action")
                    .setMessage(
                        "Swipe access to these settings will be disabled.\n" +
                                "To reopen them, long-press the frame screen for 2 seconds (a remote's ⬆️ key and the RPC command also work).\n" +
                                "Are you sure?"
                    )
                    .setPositiveButton("Yes", null) // Proceed
                    .setNegativeButton("No") { dialog, _ ->
                        chkSettingsLock.isChecked = false // revert
                        dialog.dismiss()
                    }
                    .show()
            }
            true
        }


        setupDeviceSettings()
        setupPowerOptions()

        val btnClose = findPreference<Preference>("closeSettings")
        btnClose?.setOnPreferenceClickListener {
            val url = PreferenceManager.getDefaultSharedPreferences(requireContext())
                .getString("webview_url", "")?.trim()
            val urlPattern = Regex("^https?://.+")
            return@setOnPreferenceClickListener if (url.isNullOrEmpty() || !url.matches(urlPattern)) {
                Toast.makeText(requireContext(), "Please enter a valid server URL.", Toast.LENGTH_LONG).show()
                false
            } else {
                activity?.setResult(Activity.RESULT_OK)
                activity?.finish()
                true
            }
        }

        val btnAndroidSettings = findPreference<Preference>("androidSettings")
        btnAndroidSettings?.setOnPreferenceClickListener {
            val context = requireContext()

            // Only show Toast + auto-return on Android 9 and below
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                Toast.makeText(context, "Returning to app in 2 minutes…", Toast.LENGTH_LONG).show()

                // Schedule return after 2 minutes
                Handler(Looper.getMainLooper()).postDelayed({
                    val returnIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                    returnIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    context.startActivity(returnIntent)
                }, 2 * 60 * 1000)
            }

            // Launch Android settings
            (activity as? SettingsActivity)?.showReturnOverlay()
            val intent = Intent(Settings.ACTION_SETTINGS)
            startActivity(intent)

            true
        }
    }

    override fun onResume() {
        super.onResume()
        updateAdminSummary(findPreference("active_schedule_admin"))
        updateScheduleSummary(findPreference("active_schedule_edit"))
    }

    private fun updateScheduleSummary(preference: Preference?) {
        val pref = preference ?: return
        val json = PreferenceManager.getDefaultSharedPreferences(requireContext())
            .getString("activeSchedule", null)
        pref.summary = summarizeSchedule(json)
    }

    private fun summarizeSchedule(json: String?): String {
        val schedule = Helpers.parseActiveSchedule(json)
        if (schedule.rules.isEmpty()) return getString(R.string.active_schedule_always)
        return schedule.rules.joinToString("\n") { rule ->
            val days = summarizeDays(rule.days)
            val times = rule.ranges.joinToString(", ") { "${it.start}–${it.end}" }
            if (days.isEmpty()) times else "$days: $times"
        }
    }

    // Collapse a set of Calendar weekday constants into a compact label, e.g. "Mon–Fri, Sun".
    private fun summarizeDays(days: Set<Int>): String {
        val order = intArrayOf(2, 3, 4, 5, 6, 7, 1) // Mon..Sun
        val indices = order.indices.filter { days.contains(order[it]) }
        if (indices.isEmpty()) return ""
        val names = DateFormatSymbols(Locale.getDefault()).shortWeekdays
        fun name(dayInt: Int) = names.getOrNull(dayInt)?.takeIf { it.isNotBlank() } ?: dayInt.toString()
        val parts = mutableListOf<String>()
        var start = 0
        while (start < indices.size) {
            var end = start
            while (end + 1 < indices.size && indices[end + 1] == indices[end] + 1) end++
            if (end - start >= 2) {
                parts.add("${name(order[indices[start]])}–${name(order[indices[end]])}")
            } else {
                for (k in start..end) parts.add(name(order[indices[k]]))
            }
            start = end + 1
        }
        return parts.joinToString(", ")
    }

    private fun updateAdminSummary(preference: Preference?) {
        val pref = preference ?: return
        val dpm = requireContext()
            .getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val enabled = dpm.isAdminActive(FrameDeviceAdminReceiver.componentName(requireContext()))
        pref.summary = if (enabled) {
            "Enabled — the frame can turn off the screen and sleep the device. Tap to disable."
        } else {
            "Allow the frame to turn off the screen and sleep the device during inactive hours"
        }
    }

    // --- Device settings ---------------------------------------------------

    private fun setupDeviceSettings() {
        val context = requireContext()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)

        findPreference<SeekBarPreference>("screenBrightness")?.apply {
            value = prefs.getInt("screenBrightness", 0)
            summary = brightnessSummary(value)
            setOnPreferenceChangeListener { pref, newValue ->
                pref.summary = brightnessSummary(newValue as Int)
                true
            }
        }

        // Light-sensor automatic brightness, only offered when the device has a sensor
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val autoBrightness = findPreference<SwitchPreferenceCompat>("autoBrightness")
        val brightnessPref = findPreference<SeekBarPreference>("screenBrightness")
        if (sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) == null) {
            autoBrightness?.isVisible = false
        }
        brightnessPref?.isEnabled = autoBrightness?.isChecked != true
        autoBrightness?.setOnPreferenceChangeListener { _, newValue ->
            brightnessPref?.isEnabled = !(newValue as Boolean)
            true
        }

        findPreference<ListPreference>("screenOrientation")?.apply {
            summary = entry ?: entries.firstOrNull()
        }

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        findPreference<SeekBarPreference>("mediaVolume")?.apply {
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxVolume > 0) {
                value = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxVolume
            }
            setOnPreferenceChangeListener { _, newValue ->
                val percent = newValue as Int
                runCatching {
                    audioManager.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        maxVolume * percent / 100,
                        0
                    )
                }
                true
            }
        }

        openSettingsPreference("openDisplaySettings", Settings.ACTION_DISPLAY_SETTINGS)
        openSettingsPreference("openSoundSettings", Settings.ACTION_SOUND_SETTINGS)
        openSettingsPreference("openDateTimeSettings", Settings.ACTION_DATE_SETTINGS)
        openSettingsPreference("openLanguageSettings", Settings.ACTION_LOCALE_SETTINGS)
        openSettingsPreference("openWifiSettings", Settings.ACTION_WIFI_SETTINGS)

        setupDeviceInfo()
    }

    private fun openSettingsPreference(key: String, action: String) {
        findPreference<Preference>(key)?.setOnPreferenceClickListener {
            (activity as? SettingsActivity)?.showReturnOverlay()
            try {
                startActivity(Intent(action))
            } catch (_: Exception) {
                Toast.makeText(requireContext(), "Not available on this device", Toast.LENGTH_SHORT)
                    .show()
            }
            true
        }
    }

    private fun brightnessSummary(value: Int): String =
        if (value == 0) "System default" else "$value%"

    private fun setupDeviceInfo() {
        val context = requireContext()
        val metrics = resources.displayMetrics
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()

        findPreference<Preference>("deviceModel")?.summary =
            "${Build.MANUFACTURER} ${Build.MODEL}"
        findPreference<Preference>("androidVersion")?.summary =
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        findPreference<Preference>("appVersion")?.summary = versionName
        findPreference<Preference>("screenResolution")?.summary =
            "${metrics.widthPixels} × ${metrics.heightPixels}"
        findPreference<Preference>("storageInfo")?.summary = storageSummary()
        findPreference<Preference>("ipAddress")?.summary = ipAddress()
    }

    private fun storageSummary(): String {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            "${formatBytes(stat.availableBytes)} free of ${formatBytes(stat.totalBytes)}"
        } catch (_: Exception) {
            "Unknown"
        }
    }

    private fun formatBytes(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
    }

    private fun ipAddress(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress ?: "Not connected"
        } catch (_: Exception) {
            "Unknown"
        }
    }

    // --- Power options -----------------------------------------------------

    private fun setupPowerOptions() {
        findPreference<Preference>("powerScreenOff")?.setOnPreferenceClickListener {
            val context = requireContext()
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val component = FrameDeviceAdminReceiver.componentName(context)
            if (dpm.isAdminActive(component)) {
                try {
                    dpm.lockNow()
                } catch (_: SecurityException) {
                    Toast.makeText(context, "Unable to turn the screen off", Toast.LENGTH_SHORT)
                        .show()
                }
            } else {
                Toast.makeText(
                    context,
                    "Enable the Screen-Off Permission first",
                    Toast.LENGTH_LONG
                ).show()
                requestDeviceAdmin()
            }
            true
        }

        findPreference<Preference>("powerRestartApp")?.setOnPreferenceClickListener {
            val context = requireContext()
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            context.startActivity(intent)
            true
        }

        findPreference<Preference>("powerReboot")?.setOnPreferenceClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Reboot device?")
                .setMessage("The frame will restart if this app has the required system permissions.")
                .setPositiveButton("Reboot") { _, _ -> rebootDevice() }
                .setNegativeButton("Cancel", null)
                .show()
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun rebootDevice() {
        val context = requireContext()
        try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val component = FrameDeviceAdminReceiver.componentName(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                dpm.isDeviceOwnerApp(context.packageName)
            ) {
                dpm.reboot(component)
            } else {
                (context.getSystemService(Context.POWER_SERVICE) as PowerManager).reboot(null)
            }
        } catch (_: SecurityException) {
            Toast.makeText(
                context,
                "Reboot needs system permissions on this device",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun requestDeviceAdmin() {
        val component = FrameDeviceAdminReceiver.componentName(requireContext())
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                getString(R.string.device_admin_description),
            )
        }
        startActivity(intent)
    }
}