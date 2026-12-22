package com.immichframe.immichframe

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.DateFormatSymbols
import java.util.Locale
import java.io.File

class SettingsFragment : PreferenceFragmentCompat() {
    private var wifiManager: WifiManager? = null
    private var wifiReceiverRegistered = false
    private var locationPermissionAsked = false

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> updateWifiNetworks()
                WifiManager.WIFI_STATE_CHANGED_ACTION,
                WifiManager.NETWORK_STATE_CHANGED_ACTION -> updateWifiState()
            }
        }
    }

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) scanWifiNetworks()
        }

    private val folderPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            val resolver = requireContext().contentResolver
            try {
                resolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                try {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: SecurityException) {
                    Toast.makeText(
                        requireContext(),
                        "The folder could not be kept after a restart",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            LocalImageSettings.setFolder(requireContext(), uri.toString())
            updateLocalPicturesSummary()
        }

    // Frames without the system folder picker browse the filesystem in-app
    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            showFolderBrowser(initialBrowseDirectory())
        }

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
        setupLocalPictures()
        if (preferenceScreen?.key == "wifi_settings") {
            setupWifiSettings()
        }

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
        findPreference<Preference>("overlayPermission")?.summary = overlayPermissionSummary()
        findPreference<Preference>("clearImageCache")?.summary = imageCacheSummary()
        updateLocalPicturesSummary()
    }

    override fun onStart() {
        super.onStart()
        if (preferenceScreen?.key != "wifi_settings") return
        val filter = IntentFilter().apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(
            requireContext(),
            wifiReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        wifiReceiverRegistered = true
        updateWifiState()
        if (hasLocationPermission()) {
            scanWifiNetworks()
        } else if (!locationPermissionAsked) {
            locationPermissionAsked = true
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    override fun onStop() {
        super.onStop()
        if (wifiReceiverRegistered) {
            requireContext().unregisterReceiver(wifiReceiver)
            wifiReceiverRegistered = false
        }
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
        openSettingsPreference("openWifiSystemSettings", Settings.ACTION_WIFI_SETTINGS)

        findPreference<Preference>("overlayPermission")?.apply {
            summary = overlayPermissionSummary()
            setOnPreferenceClickListener {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            "package:${requireContext().packageName}".toUri()
                        )
                    )
                } catch (_: Exception) {
                    Toast.makeText(
                        requireContext(),
                        "Not available on this device",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                true
            }
        }

        findPreference<Preference>("clearImageCache")?.apply {
            summary = imageCacheSummary()
            setOnPreferenceClickListener {
                val context = requireContext()
                MaterialAlertDialogBuilder(context)
                    .setTitle("Clear image cache?")
                    .setMessage(
                        "This removes the cached pictures shown while the server is offline."
                    )
                    .setPositiveButton("Clear") { _, _ ->
                        val preference = this
                        CoroutineScope(Dispatchers.IO).launch {
                            ImageCache(context).clear()
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    context,
                                    "Image cache cleared",
                                    Toast.LENGTH_SHORT
                                ).show()
                                preference.summary = imageCacheSummary(context)
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                true
            }
        }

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

    private fun overlayPermissionSummary(): String =
        if (Settings.canDrawOverlays(requireContext())) {
            "Allowed - a return button is shown over Android settings"
        } else {
            "Tap to allow 'display over other apps' (needed for the return button)"
        }

    private fun imageCacheSummary(context: Context = requireContext()): String {
        val stats = ImageCache(context).stats()
        return if (stats.count == 0) {
            "No cached pictures"
        } else {
            "${stats.count} pictures (${formatBytes(stats.bytes)}) - tap to clear"
        }
    }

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

        findPreference<Preference>("powerOffDevice")?.setOnPreferenceClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Turn off device?")
                .setMessage("The frame will shut down if this app has the required system permissions.")
                .setPositiveButton("Turn Off") { _, _ -> powerOffDevice() }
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
            showAndroidPowerMenu()
        }
    }

    private fun powerOffDevice() {
        val context = requireContext()
        try {
            // Hidden system action; requires the signature-level SHUTDOWN permission
            val intent = Intent("android.intent.action.ACTION_REQUEST_SHUTDOWN").apply {
                putExtra("android.intent.extra.KEY_CONFIRM", false)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                "Power off needs system permissions on this device",
                Toast.LENGTH_LONG
            ).show()
            showAndroidPowerMenu()
        }
    }

    /**
     * Opens the Android power menu through our accessibility service. Without
     * the service enabled there is no public API for the power menu, so we send
     * the user to the accessibility settings to enable it.
     */
    private fun showAndroidPowerMenu() {
        val service = PowerMenuAccessibilityService.instance
        if (service != null) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            return
        }
        Toast.makeText(
            requireContext(),
            "Enable the ImmichFrame power menu service to open the power menu",
            Toast.LENGTH_LONG
        ).show()
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(requireContext(), "Not available on this device", Toast.LENGTH_SHORT)
                .show()
        }
    }

    private fun requestDeviceAdmin() {        val component = FrameDeviceAdminReceiver.componentName(requireContext())
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                getString(R.string.device_admin_description),
            )
        }
        startActivity(intent)
    }

    // --- Local pictures ----------------------------------------------------

    private fun setupLocalPictures() {
        findPreference<Preference>("localPicturesFolder")?.setOnPreferenceClickListener {
            try {
                folderPickerLauncher.launch(null)
            } catch (_: Exception) {
                // No DocumentsUI on this device
                requestStoragePermissionAndBrowse()
            }
            true
        }
        findPreference<Preference>("localPicturesBrowse")?.setOnPreferenceClickListener {
            requestStoragePermissionAndBrowse()
            true
        }
        findPreference<Preference>("localPicturesWebUi")?.setOnPreferenceClickListener {
            val url = "http://127.0.0.1:53287/"
            try {
                startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            } catch (_: Exception) {
                Toast.makeText(requireContext(), url, Toast.LENGTH_LONG).show()
            }
            true
        }
        findPreference<SeekBarPreference>("localPicturesMix")?.setOnPreferenceChangeListener { preference, newValue ->
            (preference as SeekBarPreference).summary = "$newValue% of slides"
            true
        }
        updateLocalPicturesSummary()
    }

    private fun storagePermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= 33 -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
        Build.VERSION.SDK_INT >= 30 -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else -> listOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
    }

    private fun requestStoragePermissionAndBrowse() {
        val missing = storagePermissions().filter {
            ContextCompat.checkSelfPermission(requireContext(), it) !=
                    PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            storagePermissionLauncher.launch(missing.toTypedArray())
        } else {
            showFolderBrowser(initialBrowseDirectory())
        }
    }

    private fun initialBrowseDirectory(): File {
        val saved = LocalImageSettings.folder(requireContext())
        if (saved != null && !saved.startsWith("content://")) {
            val dir = File(saved)
            if (dir.isDirectory) return dir
        }
        @Suppress("DEPRECATION")
        val external = Environment.getExternalStorageDirectory()
        return if (external != null && external.exists()) external else File("/")
    }

    private fun showFolderBrowser(current: File) {
        val directories = try {
            current.listFiles().orEmpty()
                .filter { it.isDirectory && it.canRead() }
                .sortedBy { it.name.lowercase(Locale.getDefault()) }
        } catch (_: Exception) {
            emptyList()
        }
        val parent = current.parentFile
        val labels = mutableListOf<String>()
        if (parent != null) labels.add("..  ${parent.absolutePath}")
        directories.forEach { labels.add("${it.name}/") }
        if (labels.isEmpty()) labels.add("(no folders here)")

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(current.absolutePath)
            .setItems(labels.toTypedArray()) { _, which ->
                if (parent != null && which == 0) {
                    showFolderBrowser(parent)
                } else {
                    val index = which - (if (parent != null) 1 else 0)
                    directories.getOrNull(index)?.let { showFolderBrowser(it) }
                }
            }
            .setPositiveButton("Use this folder") { _, _ ->
                LocalImageSettings.setFolder(requireContext(), current.absolutePath)
                updateLocalPicturesSummary()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateLocalPicturesSummary() {
        val context = context ?: return
        val folderPreference = findPreference<Preference>("localPicturesFolder") ?: return

        findPreference<SwitchPreferenceCompat>("localPicturesEnabled")?.isChecked =
            LocalImageSettings.isEnabled(context)
        findPreference<SeekBarPreference>("localPicturesMix")?.apply {
            val mix = LocalImageSettings.mix(context)
            value = mix
            summary = "$mix% of slides"
        }
        val host = ipAddress().let {
            if (it == "Not connected" || it == "Unknown") "127.0.0.1" else it
        }
        findPreference<Preference>("localPicturesWebUi")?.summary =
            "Open http://$host:53287/ in a browser to upload or delete pictures"

        if (LocalImageSettings.folder(context) == null) {
            folderPreference.summary = "No folder selected - tap to choose a pictures folder"
            return
        }
        folderPreference.summary = "Checking folder…"
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val source = LocalPictureSource(appContext)
            val name = source.store.folder()?.displayName ?: "Selected folder"
            val stats = source.store.stats()
            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                folderPreference.summary = if (stats.count == 0) {
                    "$name - no pictures found (tap to change)"
                } else {
                    "$name - ${stats.count} pictures (${formatBytes(stats.bytes)})"
                }
            }
        }
    }

    // --- Wi-Fi -------------------------------------------------------------

    private fun setupWifiSettings() {
        val context = requireContext()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiManager = wifi

        findPreference<SwitchPreferenceCompat>("wifiEnabled")?.apply {
            isChecked = wifi.isWifiEnabled
            setOnPreferenceChangeListener { _, newValue ->
                val enabled = newValue as Boolean
                @Suppress("DEPRECATION")
                if (!wifi.setWifiEnabled(enabled)) {
                    Toast.makeText(
                        context,
                        "Wi-Fi can only be changed from Android settings",
                        Toast.LENGTH_LONG
                    ).show()
                    openSystemWifiSettings()
                    false
                } else {
                    true
                }
            }
        }

        findPreference<Preference>("wifiScan")?.setOnPreferenceClickListener {
            if (hasLocationPermission()) {
                scanWifiNetworks()
            } else {
                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            true
        }

        updateWifiState()
    }

    private fun openSystemWifiSettings() {
        (activity as? SettingsActivity)?.showReturnOverlay()
        try {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(requireContext(), "Not available on this device", Toast.LENGTH_SHORT)
                .show()
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun scanWifiNetworks() {
        val wifi = wifiManager ?: return
        if (!wifi.isWifiEnabled) {
            Toast.makeText(requireContext(), "Turn Wi-Fi on first", Toast.LENGTH_SHORT).show()
            return
        }
        if (!wifi.startScan()) {
            Toast.makeText(
                requireContext(),
                "Could not start a scan, try again in a moment",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun updateWifiState() {
        val wifi = wifiManager ?: return
        findPreference<SwitchPreferenceCompat>("wifiEnabled")?.isChecked = wifi.isWifiEnabled

        val ssid = currentWifiSsid()
        findPreference<Preference>("wifiStatus")?.summary = when {
            !wifi.isWifiEnabled -> "Wi-Fi is off"
            ssid != null -> "Connected to $ssid"
            else -> "Not connected"
        }

        if (wifi.isWifiEnabled) {
            updateWifiNetworks()
        } else {
            findPreference<PreferenceCategory>("wifiNetworks")?.removeAll()
        }
    }

    @Suppress("DEPRECATION")
    private fun currentWifiSsid(): String? {
        if (!hasLocationPermission()) return null
        val ssid = wifiManager?.connectionInfo?.ssid ?: return null
        if (ssid.isEmpty() || ssid == "<unknown ssid>") return null
        return ssid.trim('"')
    }

    @Suppress("DEPRECATION")
    private fun updateWifiNetworks() {
        val context = context ?: return
        val wifi = wifiManager ?: return
        val category = findPreference<PreferenceCategory>("wifiNetworks") ?: return
        if (!wifi.isWifiEnabled) {
            category.removeAll()
            return
        }

        val results: List<ScanResult> = if (hasLocationPermission()) {
            try {
                wifi.scanResults
            } catch (_: SecurityException) {
                emptyList()
            }
        } else {
            emptyList()
        }

        // Several access points can share an SSID; keep the strongest one
        val best = LinkedHashMap<String, ScanResult>()
        for (result in results) {
            val ssid = result.SSID ?: continue
            if (ssid.isEmpty()) continue
            val existing = best[ssid]
            if (existing == null || result.level > existing.level) best[ssid] = result
        }

        val connectedSsid = currentWifiSsid()
        category.removeAll()
        for ((ssid, result) in best.entries.sortedByDescending { it.value.level }) {
            category.addPreference(Preference(context).apply {
                title = ssid
                summary = when {
                    ssid == connectedSsid -> "Connected"
                    isSecured(result) -> "Secured"
                    else -> "Open"
                }
                setOnPreferenceClickListener {
                    if (isSecured(result)) {
                        showWifiPasswordDialog(ssid)
                    } else {
                        connectToWifi(ssid, "")
                    }
                    true
                }
            })
        }

        if (best.isEmpty()) {
            category.addPreference(Preference(context).apply {
                title = "No networks found"
                summary = if (!hasLocationPermission()) {
                    "Location permission is needed to list Wi-Fi networks"
                } else {
                    "Tap 'Scan for Networks' to try again"
                }
                isSelectable = false
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun isSecured(result: ScanResult): Boolean {
        val capabilities = result.capabilities ?: return false
        return capabilities.contains("WPA") || capabilities.contains("WEP") ||
            capabilities.contains("SAE")
    }

    private fun showWifiPasswordDialog(ssid: String) {
        val context = requireContext()
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Password"
        }
        val container = FrameLayout(context).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(ssid)
            .setView(container)
            .setPositiveButton("Connect") { _, _ -> connectToWifi(ssid, input.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun connectToWifi(ssid: String, password: String) {
        // Only reachable from scan results, which already require the location permission
        val wifi = wifiManager ?: return
        val config = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            if (password.isNotEmpty()) {
                preSharedKey = "\"$password\""
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            } else {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            }
        }
        val existing = wifi.configuredNetworks?.firstOrNull { it.SSID == config.SSID }
        val netId = if (existing != null) {
            existing.preSharedKey = config.preSharedKey
            existing.allowedKeyManagement = config.allowedKeyManagement
            wifi.updateNetwork(existing)
        } else {
            wifi.addNetwork(config)
        }
        if (netId == -1) {
            Toast.makeText(requireContext(), "Could not save the network", Toast.LENGTH_SHORT)
                .show()
            return
        }
        wifi.saveConfiguration()
        wifi.disconnect()
        wifi.enableNetwork(netId, true)
        wifi.reconnect()
        Toast.makeText(requireContext(), "Connecting to $ssid…", Toast.LENGTH_SHORT).show()
    }
}