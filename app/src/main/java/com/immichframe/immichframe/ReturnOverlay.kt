package com.immichframe.immichframe

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Floating "back to ImmichFrame" button drawn on top of Android settings (or any
 * other app) while the frame's UI is in the background. Needs the "display over
 * other apps" permission.
 */
class ReturnOverlay(context: Context) {
    private val appContext = context.applicationContext
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null

    fun canShow(): Boolean = Settings.canDrawOverlays(appContext)

    fun show() {
        if (view != null || !canShow()) return
        val density = appContext.resources.displayMetrics.density

        val button = TextView(appContext).apply {
            text = appContext.getString(R.string.overlay_return_to_app)
            setTextColor(Color.WHITE)
            textSize = 14f
            val paddingH = (14 * density).toInt()
            val paddingV = (8 * density).toInt()
            setPadding(paddingH, paddingV, paddingH, paddingV)
            background = GradientDrawable().apply {
                cornerRadius = 24 * density
                setColor(Color.argb(204, 0x37, 0x00, 0xB3))
            }
            setOnClickListener {
                hide()
                val intent = Intent(appContext, SettingsActivity::class.java).apply {
                    // CLEAR_TOP drops the Android settings screens that were opened
                    // from our settings, so backing out of Settings lands on the frame
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
                appContext.startActivity(intent)
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = (24 * density).toInt()
            y = (24 * density).toInt()
        }

        try {
            windowManager.addView(button, params)
            view = button
        } catch (e: Exception) {
            Log.w("ReturnOverlay", "Unable to show overlay: ${e.message}")
        }
    }

    fun hide() {
        val current = view ?: return
        view = null
        try {
            windowManager.removeView(current)
        } catch (e: Exception) {
            Log.w("ReturnOverlay", "Unable to hide overlay: ${e.message}")
        }
    }
}
