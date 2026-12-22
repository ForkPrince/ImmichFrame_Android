package com.immichframe.immichframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Base64
import android.text.style.ImageSpan
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.preference.PreferenceManager
import com.google.gson.Gson
import retrofit2.Call
import retrofit2.http.GET
import androidx.core.graphics.scale
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Calendar

object Helpers {
    fun cssFontSizeToSp(cssSize: String?, context: Context, baseFontSizePx: Float = 16f): Float {
        val resources = context.resources
        val displayMetrics = resources.displayMetrics
        val fontScale = resources.configuration.fontScale
        val density = displayMetrics.density

        // Handle null cssSize
        val effectiveCssSize = cssSize ?: "medium"

        return when {
            effectiveCssSize.equals("xx-small", ignoreCase = true) -> 8f * fontScale
            effectiveCssSize.equals("x-small", ignoreCase = true) -> 10f * fontScale
            effectiveCssSize.equals("small", ignoreCase = true) -> 12f * fontScale
            effectiveCssSize.equals("medium", ignoreCase = true) -> 16f * fontScale
            effectiveCssSize.equals("large", ignoreCase = true) -> 20f * fontScale
            effectiveCssSize.equals("x-large", ignoreCase = true) -> 24f * fontScale
            effectiveCssSize.equals("xx-large", ignoreCase = true) -> 32f * fontScale

            effectiveCssSize.endsWith("px", ignoreCase = true) -> {
                val px = effectiveCssSize.removeSuffix("px").toFloatOrNull() ?: baseFontSizePx
                px / (density * fontScale)
            }

            effectiveCssSize.endsWith("pt", ignoreCase = true) -> {
                val pt = effectiveCssSize.removeSuffix("pt").toFloatOrNull() ?: baseFontSizePx
                val px = pt * (density * 160f / 72f)
                px / (density * fontScale)
            }

            effectiveCssSize.endsWith("em", ignoreCase = true) -> {
                val em = effectiveCssSize.removeSuffix("em").toFloatOrNull() ?: 1f
                val px = em * baseFontSizePx
                px / (density * fontScale)
            }

            else -> 16f * fontScale
        }
    }

    /**
     * Converts the server's CSS font size and applies the user's text-size
     * percentage from Device Settings (50-200, 100 = unchanged).
     */
    fun scaledFontSizeSp(cssSize: String?, context: Context, scalePercent: Int): Float =
        cssFontSizeToSp(cssSize, context) * (scalePercent.coerceIn(50, 200) / 100f)

    fun mergeImages(leftImage: Bitmap, rightImage: Bitmap, lineColor: Int): Bitmap {
        val lineWidth = 10
        val targetHeight = maxOf(leftImage.height, rightImage.height) // Use max height

        val totalWidth = leftImage.width + rightImage.width + lineWidth

        val result = Bitmap.createBitmap(totalWidth, targetHeight, Bitmap.Config.RGB_565)
        val canvas = Canvas(result)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        canvas.drawBitmap(leftImage, 0f, 0f, paint)

        // Draw dividing line
        paint.color = lineColor
        canvas.drawRect(
            leftImage.width.toFloat(), // Line starts after left image
            0f, (leftImage.width + lineWidth).toFloat(), targetHeight.toFloat(), paint
        )

        canvas.drawBitmap(rightImage, (leftImage.width + lineWidth).toFloat(), 0f, paint)

        return result
    }

    fun decodeBitmapFromBytes(data: String): Bitmap {
        val decodedImage = Base64.decode(data, Base64.DEFAULT)

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }

        return BitmapFactory.decodeByteArray(decodedImage, 0, decodedImage.size, options)
    }

    fun reduceBitmapQuality(bitmap: Bitmap, maxSize: Int = 1000): Bitmap {
        val width = bitmap.width
        val height = bitmap.height

        // Calculate new dimensions while maintaining aspect ratio
        val scaleFactor = maxSize.toFloat() / width.coerceAtLeast(height)
        val newWidth = (width * scaleFactor).toInt()
        val newHeight = (height * scaleFactor).toInt()

        val resizedBitmap = bitmap.scale(newWidth, newHeight)

        return resizedBitmap
    }

    /**
     * Renders a vector drawable into a bitmap, tinted and sized to match the text it
     * is placed next to. Used for the inline icons in the clock/photo info overlays.
     */
    fun drawableToBitmap(
        context: Context,
        @DrawableRes drawableRes: Int,
        sizePx: Int,
        tintColor: Int
    ): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, drawableRes)?.mutate() ?: return null
        DrawableCompat.setTint(drawable, tintColor)
        drawable.setBounds(0, 0, sizePx, sizePx)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    /**
     * The server joins location parts with bare commas ("City,State,Country");
     * add a space after each comma for display, like the web UI does.
     */
    fun formatLocation(location: String): String =
        location.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

    /**
     * Local fallback icon for OpenWeatherMap icon ids ("01d", "10n", ...), used
     * when the server's weather icon URL is not configured or cannot be loaded.
     */
    @DrawableRes
    fun weatherIconFor(iconId: String?): Int? {
        val id = iconId?.split(',')?.firstOrNull()?.trim().orEmpty()
        if (id.length < 2) return null
        val night = id.endsWith("n", ignoreCase = true)
        return when (id.take(2)) {
            "01" -> if (night) R.drawable.ic_weather_night else R.drawable.ic_weather_sunny
            "02" -> if (night) {
                R.drawable.ic_weather_night_partly_cloudy
            } else {
                R.drawable.ic_weather_partly_cloudy
            }
            "03", "04" -> R.drawable.ic_weather_cloudy
            "09" -> R.drawable.ic_weather_rainy
            "10" -> R.drawable.ic_weather_pouring
            "11" -> R.drawable.ic_weather_lightning
            "13" -> R.drawable.ic_weather_snowy
            "50" -> R.drawable.ic_weather_fog
            else -> null
        }
    }

    /**
     * ImageSpan that centers the drawable on the text's visual middle instead of
     * putting it on the baseline, so inline icons line up with the text.
     */
    class CenteredImageSpan(context: Context, bitmap: Bitmap) :
        ImageSpan(context, bitmap, ImageSpan.ALIGN_BASELINE) {
        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            val drawable = drawable
            val metrics = paint.fontMetricsInt
            val centerY = y + (metrics.ascent + metrics.descent) / 2f
            canvas.save()
            canvas.translate(x, centerY - drawable.bounds.height() / 2f)
            drawable.draw(canvas)
            canvas.restore()
        }
    }

    data class ImageResponse(
        val randomImageBase64: String,
        val thumbHashImageBase64: String,
        val photoDate: String,
        val imageLocation: String,
        // Set on entries served from the offline cache so they are not cached again
        val cached: Boolean = false,
        // Set on pictures read from the user's local folder
        val local: Boolean = false
    )

    // Minimal view of the server's AssetResponseDto; type is "image" or "video"
    data class AssetSummary(
        val id: String,
        val type: String
    )

    data class ServerSettings(
        val margin: String,
        val interval: Int,
        val transitionDuration: Double,
        val downloadImages: Boolean,
        val renewImagesDuration: Int,
        val showClock: Boolean,
        val clockFormat: String,
        val showPhotoDate: Boolean,
        val photoDateFormat: String,
        val showImageDesc: Boolean,
        val showPeopleDesc: Boolean,
        val showImageLocation: Boolean,
        val imageLocationFormat: String,
        val primaryColor: String?,
        val secondaryColor: String,
        val style: String,
        val baseFontSize: String?,
        val showWeatherDescription: Boolean,
        val unattendedMode: Boolean,
        val imageZoom: Boolean,
        val imageFill: Boolean,
        val layout: String,
        val language: String,
        val playAudio: Boolean,
        val weatherIconUrl: String?,
        val imageOrder: String?
    )

    data class Weather(
        val location: String,
        val temperature: Double,
        val unit: String,
        val temperatureUnit: String,
        val description: String,
        val iconId: String
    )

    interface ApiService {
        @GET("api/Asset/RandomImageAndInfo")
        fun getImageData(): Call<ImageResponse>

        @GET("api/Asset")
        fun getAssets(): Call<List<AssetSummary>>

        @GET("api/Config")
        fun getServerSettings(): Call<ServerSettings>

        @GET("api/Weather")
        fun getWeather(): Call<Weather>
    }

    fun createRetrofit(baseUrl: String, authSecret: String): Retrofit {
        val normalizedBaseUrl = if (!baseUrl.endsWith("/")) "$baseUrl/" else baseUrl

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val originalRequest = chain.request()

            val request = if (authSecret.isNotEmpty()) {
                originalRequest.newBuilder().addHeader("Authorization", "Bearer $authSecret")
                    .build()
            } else {
                originalRequest
            }

            chain.proceed(request)
        }.build()

        return Retrofit.Builder().baseUrl(normalizedBaseUrl).client(client)
            .addConverterFactory(GsonConverterFactory.create()).build()
    }

    /**
     * True when the server's host and port accept a TCP connection. That is all
     * we need before retrying API calls, and it avoids HTTP/TLS errors while the
     * network is still settling after a Wi-Fi reconnect.
     */
    fun isServerReachable(url: String): Boolean {
        return try {
            val uri = URI(url)
            val host = uri.host ?: return false
            val port = when {
                uri.port != -1 -> uri.port
                uri.scheme.equals("https", ignoreCase = true) -> 443
                else -> 80
            }
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 5000)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    // --- Offline fallbacks -------------------------------------------------

    private const val CACHED_SETTINGS_KEY = "cachedServerSettings"

    fun saveServerSettings(context: Context, settings: ServerSettings) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(CACHED_SETTINGS_KEY, Gson().toJson(settings))
            .apply()
    }

    fun loadServerSettings(context: Context): ServerSettings? {
        val json = PreferenceManager.getDefaultSharedPreferences(context)
            .getString(CACHED_SETTINGS_KEY, null) ?: return null
        return try {
            val settings = Gson().fromJson(json, ServerSettings::class.java)
            // interval is required and positive, and the clock formats are passed
            // straight to SimpleDateFormat; reject settings cached by an
            // incompatible older version of the app
            if (settings == null ||
                settings.interval <= 0 ||
                settings.clockFormat.isNullOrBlank() ||
                settings.photoDateFormat.isNullOrBlank()
            ) {
                null
            } else {
                settings
            }
        } catch (_: Exception) {
            null
        }
    }

    // --- Active schedule ---------------------------------------------------
    // Days use java.util.Calendar constants: SUNDAY=1 .. SATURDAY=7.

    data class ActiveRange(val start: String, val end: String) // "HH:mm"
    data class ActiveRule(val days: Set<Int>, val ranges: List<ActiveRange>)
    data class ActiveSchedule(val rules: List<ActiveRule>)

    private fun timeToMinutes(time: String): Int? {
        val parts = time.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    fun parseActiveSchedule(json: String?): ActiveSchedule {
        if (json.isNullOrBlank()) return ActiveSchedule(emptyList())
        return try {
            val rulesArr = JSONObject(json).optJSONArray("rules") ?: JSONArray()
            val rules = mutableListOf<ActiveRule>()
            for (i in 0 until rulesArr.length()) {
                val ruleObj = rulesArr.getJSONObject(i)
                val daysArr = ruleObj.optJSONArray("days") ?: JSONArray()
                val days = mutableSetOf<Int>()
                for (j in 0 until daysArr.length()) days.add(daysArr.getInt(j))
                val rangesArr = ruleObj.optJSONArray("ranges") ?: JSONArray()
                val ranges = mutableListOf<ActiveRange>()
                for (j in 0 until rangesArr.length()) {
                    val rangeObj = rangesArr.getJSONObject(j)
                    ranges.add(ActiveRange(rangeObj.getString("start"), rangeObj.getString("end")))
                }
                rules.add(ActiveRule(days, ranges))
            }
            ActiveSchedule(rules)
        } catch (_: Exception) {
            ActiveSchedule(emptyList())
        }
    }

    fun serializeActiveSchedule(schedule: ActiveSchedule): String {
        val rulesArr = JSONArray()
        for (rule in schedule.rules) {
            val daysArr = JSONArray()
            rule.days.sorted().forEach { daysArr.put(it) }
            val rangesArr = JSONArray()
            for (range in rule.ranges) {
                rangesArr.put(JSONObject().put("start", range.start).put("end", range.end))
            }
            rulesArr.put(JSONObject().put("days", daysArr).put("ranges", rangesArr))
        }
        return JSONObject().put("rules", rulesArr).toString()
    }

    /**
     * Returns whether the frame should be active right now.
     * An empty schedule means "always active" so enabling the feature without
     * configuring it never blacks out the screen.
     * Overnight ranges (start >= end) are anchored to the day they start on.
     */
    fun isActiveNow(schedule: ActiveSchedule, now: Calendar): Boolean {
        if (schedule.rules.isEmpty()) return true
        val today = now.get(Calendar.DAY_OF_WEEK)
        val yesterday = if (today == Calendar.SUNDAY) Calendar.SATURDAY else today - 1
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)

        for (rule in schedule.rules) {
            for (range in rule.ranges) {
                val start = timeToMinutes(range.start) ?: continue
                val end = timeToMinutes(range.end) ?: continue
                when {
                    start < end -> {
                        // Same-day range
                        if (rule.days.contains(today) && nowMinutes in start until end) return true
                    }

                    start > end -> {
                        // Overnight range: part before midnight belongs to today's rule,
                        // part after midnight belongs to yesterday's rule.
                        if (rule.days.contains(today) && nowMinutes >= start) return true
                        if (rule.days.contains(yesterday) && nowMinutes < end) return true
                    }

                    else -> {
                        // start == end -> treat as active all day
                        if (rule.days.contains(today)) return true
                    }
                }
            }
        }
        return false
    }

    /**
     * Returns the next time (after [now]) at which the schedule becomes active, or null if the
     * schedule has no rules (always active) or no active period is found within the next week.
     * Scans minute-by-minute up to 8 days ahead.
     */
    fun nextActiveStart(schedule: ActiveSchedule, now: Calendar): Calendar? {
        if (schedule.rules.isEmpty()) return null
        val cursor = now.clone() as Calendar
        cursor.set(Calendar.SECOND, 0)
        cursor.set(Calendar.MILLISECOND, 0)
        cursor.add(Calendar.MINUTE, 1)
        val maxSteps = 8 * 24 * 60
        repeat(maxSteps) {
            if (isActiveNow(schedule, cursor)) return cursor
            cursor.add(Calendar.MINUTE, 1)
        }
        return null
    }

}