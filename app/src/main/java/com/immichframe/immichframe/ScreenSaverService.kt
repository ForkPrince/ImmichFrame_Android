package com.immichframe.immichframe

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.dreams.DreamService
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import retrofit2.Retrofit
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import androidx.core.graphics.toColorInt
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri

class ScreenSaverService : DreamService() {
    private var webViewRetryScope: CoroutineScope? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var webView: WebView
    private lateinit var imageView1: ImageView
    private lateinit var imageView2: ImageView
    private lateinit var txtPhotoInfo: TextView
    private lateinit var txtDateTime: TextView
    private lateinit var serverSettings: Helpers.ServerSettings
    private var retrofit: Retrofit? = null
    private lateinit var apiService: Helpers.ApiService
    private var isWeatherTimerRunning = false
    private var useWebView = true
    private var blurredBackground = true
    private var showCurrentDate = true
    private var currentWeather: Helpers.Weather? = null
    private var weatherIcon: Bitmap? = null
    private var weatherIconId: String? = null
    private var weatherIconScaled: Bitmap? = null
    private var weatherIconScaledSize = 0
    private var isImageTimerRunning = false
    private val handler = Handler(Looper.getMainLooper())
    private var previousImage: Helpers.ImageResponse? = null
    private var currentImage: Helpers.ImageResponse? = null
    private var portraitCache: Helpers.ImageResponse? = null
    private lateinit var imageCache: ImageCache
    private lateinit var localPictures: LocalPictureSource
    private val imageRunnable = object : Runnable {
        override fun run() {
            if (isImageTimerRunning) {
                handler.postDelayed(this, (serverSettings.interval * 1000).toLong())
                getNextImage()
            }
        }
    }
    private val weatherRunnable = object : Runnable {
        override fun run() {
            if (isWeatherTimerRunning) {
                handler.postDelayed(this, 600000)
                getWeather()
            }
        }
    }
    private var isShowingFirst = true
    private var zoomAnimator: ObjectAnimator? = null
    private var serverBaseUrl = ""
    // While the frame starts from the offline cache, poll for the server and
    // switch back to live content as soon as it answers.
    private var offlineMode = false
    private val serverCheckRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!offlineMode || useWebView) return
            CoroutineScope(Dispatchers.IO).launch {
                val reachable = Helpers.isServerReachable(serverBaseUrl)
                withContext(Dispatchers.Main) {
                    if (!offlineMode) return@withContext
                    if (reachable) {
                        refreshServerSettings()
                    } else {
                        handler.postDelayed(serverCheckRunnable, 15000)
                    }
                }
            }
        }
    }


    @SuppressLint("ClickableViewAccessibility")
    override fun onDreamingStarted() {
        super.onDreamingStarted()
        webViewRetryScope = CoroutineScope(Dispatchers.Main + Job())
        isFullscreen = true
        isInteractive = true
        setContentView(R.layout.screen_saver_view)
        webView = findViewById(R.id.webView)
        webView.setBackgroundColor(Color.BLACK)
        webView.loadUrl("about:blank")
        imageView1 = findViewById(R.id.imageView1)
        imageView2 = findViewById(R.id.imageView2)
        txtPhotoInfo = findViewById(R.id.txtPhotoInfo)
        txtDateTime = findViewById(R.id.txtDateTime)
        imageCache = ImageCache(applicationContext)
        localPictures = LocalPictureSource(applicationContext)

        webView.setOnTouchListener { _, _ ->
            finish()
            true
        }

        acquireWakeLock()
        loadSettings()
    }

    override fun onDreamingStopped() {
        super.onDreamingStopped()
        webViewRetryScope?.cancel()
        webViewRetryScope = null
        stopImageTimer()
        releaseWakeLock()
        handler.removeCallbacksAndMessages(null)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    previousAction()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    nextAction()
                    return true
                }
                else -> {
                    finish()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun previousAction() {
        if (useWebView) {
            // Simulate a key press
            webView.requestFocus()
            val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)
            webView.dispatchKeyEvent(event)
        } else {
            val safePreviousImage = previousImage
            if (safePreviousImage != null) {
                stopImageTimer()
                showImage(safePreviousImage)
                startImageTimer()
            }
        }
    }

    private fun nextAction() {
        if (useWebView) {
            // Simulate a key press
            webView.requestFocus()
            val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)
            webView.dispatchKeyEvent(event)
        } else {
            stopImageTimer()
            getNextImage()
            startImageTimer()
        }
    }

    private fun showImage(imageResponse: Helpers.ImageResponse) {
        CoroutineScope(Dispatchers.IO).launch {
            //get the window size
            val decorView = window.decorView
            val width = decorView.width
            val height = decorView.height
            val maxSize = maxOf(width, height)

            var randomBitmap = Helpers.decodeBitmapFromBytes(imageResponse.randomImageBase64)
            val thumbHashBitmap = Helpers.decodeBitmapFromBytes(imageResponse.thumbHashImageBase64)
            var isMerged = false

            val isPortrait = randomBitmap.height > randomBitmap.width
            if (!imageResponse.cached && !imageResponse.local && isPortrait && serverSettings.layout == "splitview") {
                if (portraitCache != null) {
                    var decodedPortraitImageBitmap =
                        Helpers.decodeBitmapFromBytes(portraitCache!!.randomImageBase64)
                    decodedPortraitImageBitmap =
                        Helpers.reduceBitmapQuality(decodedPortraitImageBitmap, maxSize)
                    randomBitmap = Helpers.reduceBitmapQuality(randomBitmap, maxSize)

                    val colorString =
                        serverSettings.primaryColor?.takeIf { it.isNotBlank() } ?: "#FFFFFF"
                    val parsedColor = colorString.toColorInt()

                    randomBitmap =
                        Helpers.mergeImages(decodedPortraitImageBitmap, randomBitmap, parsedColor)
                    isMerged = true

                    decodedPortraitImageBitmap.recycle()
                } else {
                    portraitCache = imageResponse
                    getNextImage()
                    return@launch
                }
            } else if (!imageResponse.cached && !imageResponse.local) {
                randomBitmap = Helpers.reduceBitmapQuality(randomBitmap, maxSize * 2)
            }

            withContext(Dispatchers.Main) {
                updateUI(randomBitmap, thumbHashBitmap, isMerged, imageResponse)
                // Keep the last pictures on disk so a dead server does not blank the frame
                if (!imageResponse.cached && !imageResponse.local) {
                    CoroutineScope(Dispatchers.IO).launch {
                        imageCache.save(
                            randomBitmap,
                            imageResponse.thumbHashImageBase64,
                            imageResponse.photoDate,
                            imageResponse.imageLocation
                        )
                    }
                }
            }
        }
    }

    private fun updateUI(
        finalImage: Bitmap,
        thumbHashBitmap: Bitmap,
        isMerged: Boolean,
        imageResponse: Helpers.ImageResponse
    ) {
        val imageViewOld = if (isShowingFirst) imageView1 else imageView2
        val imageViewNew = if (isShowingFirst) imageView2 else imageView1

        zoomAnimator?.cancel()
        imageViewNew.alpha = 0f
        imageViewNew.scaleX = 1f
        imageViewNew.scaleY = 1f
        imageViewNew.setImageBitmap(finalImage)
        imageViewNew.visibility = View.VISIBLE

        if (blurredBackground) {
            imageViewNew.background = thumbHashBitmap.toDrawable(resources)
        } else {
            imageViewNew.background = null
        }

        imageViewNew.animate()
            .alpha(1f)
            .setDuration((serverSettings.transitionDuration * 1000).toLong())
            .withEndAction {
                if (serverSettings.imageZoom) {
                    startZoomAnimation(imageViewNew)
                }
            }
            .start()

        imageViewOld.animate()
            .alpha(0f)
            .setDuration((serverSettings.transitionDuration * 1000).toLong())
            .withEndAction {
                imageViewOld.visibility = View.GONE
            }
            .start()

        // Toggle active ImageView
        isShowingFirst = !isShowingFirst

        if (isMerged) {
            val mergedPhotoDate =
                if (portraitCache!!.photoDate.isNotEmpty() || imageResponse.photoDate.isNotEmpty()) {
                    "${portraitCache!!.photoDate} | ${imageResponse.photoDate}"
                } else {
                    ""
                }

            val mergedImageLocation =
                if (portraitCache!!.imageLocation.isNotEmpty() || imageResponse.imageLocation.isNotEmpty()) {
                    "${portraitCache!!.imageLocation} | ${imageResponse.imageLocation}"
                } else {
                    ""
                }

            updatePhotoInfo(mergedPhotoDate, mergedImageLocation)
            portraitCache = null
        } else {
            updatePhotoInfo(imageResponse.photoDate, imageResponse.imageLocation)
        }

        updateDateTimeWeather()
    }

    private fun updatePhotoInfo(photoDate: String, photoLocation: String) {
        if (!serverSettings.showPhotoDate && !serverSettings.showImageLocation) return
        val text = SpannableStringBuilder()
        val color = txtPhotoInfo.currentTextColor
        val iconSize = (txtPhotoInfo.textSize * 1.15f).toInt().coerceAtLeast(1)
        if (serverSettings.showPhotoDate && photoDate.isNotEmpty()) {
            appendIcon(text, R.drawable.ic_calendar, iconSize, color)
            text.append(' ').append(photoDate)
        }
        if (serverSettings.showImageLocation && photoLocation.isNotEmpty()) {
            if (text.isNotEmpty()) text.append('\n')
            appendIcon(text, R.drawable.ic_map_marker, iconSize, color)
            text.append(' ').append(Helpers.formatLocation(photoLocation))
        }
        txtPhotoInfo.text = text
    }

    private fun appendIcon(
        text: SpannableStringBuilder,
        @DrawableRes drawableRes: Int,
        sizePx: Int,
        color: Int
    ) {
        val bitmap = Helpers.drawableToBitmap(this, drawableRes, sizePx, color) ?: return
        val start = text.length
        text.append('\uFFFC')
        text.setSpan(
            Helpers.CenteredImageSpan(this, bitmap),
            start,
            start + 1,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }

    private fun updateDateTimeWeather() {
        val text = SpannableStringBuilder()
        if (serverSettings.showClock) {
            val currentDateTime = Calendar.getInstance().time

            val formattedDate = try {
                SimpleDateFormat(serverSettings.photoDateFormat, Locale.getDefault()).format(
                    currentDateTime
                )
            } catch (_: Exception) {
                ""
            }

            val formattedTime = try {
                SimpleDateFormat(serverSettings.clockFormat, Locale.getDefault()).format(
                    currentDateTime
                )
            } catch (_: Exception) {
                ""
            }

            if (showCurrentDate && formattedDate.isNotEmpty()) {
                text.append(formattedDate).append('\n')
            }
            val timeStart = text.length
            text.append(formattedTime)
            text.setSpan(
                RelativeSizeSpan(2f),
                timeStart,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

        val weather = currentWeather
        if (weather != null) {
            text.append('\n')
            appendWeatherIcon(text)
            text.append("${weather.location}, ${"%.1f".format(weather.temperature)}${weather.unit}")
            if (serverSettings.showWeatherDescription) {
                text.append("\n ${weather.description}")
            }
        }

        txtDateTime.text = text
    }

    private fun appendWeatherIcon(text: SpannableStringBuilder) {
        val size = (txtDateTime.textSize * 1.2f).toInt().coerceAtLeast(1)
        val bitmap = weatherIcon?.let { icon ->
            if (weatherIconScaled == null || weatherIconScaledSize != size) {
                weatherIconScaled = Bitmap.createScaledBitmap(icon, size, size, true)
                weatherIconScaledSize = size
            }
            weatherIconScaled
        } ?: Helpers.weatherIconFor(currentWeather?.iconId)?.let { iconRes ->
            Helpers.drawableToBitmap(this, iconRes, size, txtDateTime.currentTextColor)
        }
        if (bitmap != null) {
            val start = text.length
            text.append('\uFFFC')
            text.setSpan(
                Helpers.CenteredImageSpan(this, bitmap),
                start,
                start + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        text.append(' ')
    }

    private fun getNextImage() {
        if (localPictures.shouldTryLocal()) {
            val order = if (::serverSettings.isInitialized) serverSettings.imageOrder else null
            val dateFormat = if (::serverSettings.isInitialized) serverSettings.photoDateFormat else null
            val maxSize = localPictureMaxSize()
            CoroutineScope(Dispatchers.IO).launch {
                val local = localPictures.next(maxSize, order, dateFormat)
                withContext(Dispatchers.Main) {
                    if (local != null) {
                        previousImage = currentImage
                        currentImage = local
                        showImage(local)
                    } else {
                        getNextRemoteImage()
                    }
                }
            }
        } else {
            getNextRemoteImage()
        }
    }

    private fun localPictureMaxSize(): Int {
        val decorView = window.decorView
        return maxOf(decorView.width, decorView.height, 1280)
    }

    private fun getNextRemoteImage() {
        if (offlineMode) {
            // Server not reached yet: keep rotating the cached pictures while
            // serverCheckRunnable looks for the connection in the background
            showCachedImage()
            return
        }
        apiService.getImageData().enqueue(object : Callback<Helpers.ImageResponse> {
            override fun onResponse(
                call: Call<Helpers.ImageResponse>,
                response: Response<Helpers.ImageResponse>
            ) {
                if (response.isSuccessful) {
                    val imageResponse = response.body()
                    if (imageResponse != null) {
                        previousImage = currentImage
                        currentImage = imageResponse
                        showImage(imageResponse)
                    }
                } else {
                    Log.w("ScreenSaverService", "Failed to load image (HTTP ${response.code()})")
                    showCachedImage()
                }
            }

            override fun onFailure(call: Call<Helpers.ImageResponse>, t: Throwable) {
                Log.w("ScreenSaverService", "Failed to load image: ${t.localizedMessage}")
                showCachedImage()
            }
        })
    }

    /**
     * Server unreachable: fall back to one of the last pictures shown, so the frame
     * keeps displaying something until the server comes back.
     */
    private fun showCachedImage() {
        CoroutineScope(Dispatchers.IO).launch {
            // Mirror the server's image order for the cached slideshow
            val cached = when (serverSettings.imageOrder?.lowercase()) {
                "random" -> imageCache.loadRandom()
                "shuffle" -> imageCache.loadShuffled()
                else -> imageCache.loadNext()
            }
            withContext(Dispatchers.Main) {
                if (cached == null) {
                    Toast.makeText(
                        this@ScreenSaverService,
                        "Failed to load image and no cached pictures are available",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@withContext
                }
                previousImage = currentImage
                currentImage = cached.response
                showImage(cached.response)
            }
        }
    }

    private fun startImageTimer() {
        if (!isImageTimerRunning) {
            isImageTimerRunning = true
            handler.postDelayed(imageRunnable, (serverSettings.interval * 1000).toLong())
        }
    }

    private fun stopImageTimer() {
        isImageTimerRunning = false
        handler.removeCallbacks(imageRunnable)
    }

    private fun startZoomAnimation(imageView: ImageView) {
        zoomAnimator?.cancel()
        zoomAnimator = ObjectAnimator.ofPropertyValuesHolder(
            imageView,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.2f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.2f)
        )
        zoomAnimator?.duration = (serverSettings.interval * 1000).toLong()
        zoomAnimator?.start()
    }

    private fun getWeather() {
        apiService.getWeather().enqueue(object : Callback<Helpers.Weather> {
            override fun onResponse(
                call: Call<Helpers.Weather>,
                response: Response<Helpers.Weather>
            ) {
                if (response.isSuccessful) {
                    val weatherResponse = response.body()
                    if (weatherResponse != null) {
                        currentWeather = weatherResponse
                        loadWeatherIcon(weatherResponse.iconId)
                        updateDateTimeWeather()
                    }
                }
            }

            override fun onFailure(call: Call<Helpers.Weather>, t: Throwable) {
                Log.e("Weather", "Failed to fetch weather: ${t.message}")
            }
        })
    }

    /**
     * Fetches the weather icon from the URL template the server config points at
     * (the same one the web UI uses, with {IconId} replaced).
     */
    private fun loadWeatherIcon(iconId: String?) {
        val primaryIconId = iconId?.split(',')?.firstOrNull()?.trim().orEmpty()
        if (primaryIconId.isEmpty()) return
        if (primaryIconId == weatherIconId && weatherIcon != null) return
        // New icon (or a retry): drop the old bitmap so the local fallback shows
        // until - and unless - the remote icon finishes loading.
        weatherIconId = primaryIconId
        weatherIcon = null
        weatherIconScaled = null

        val template = serverSettings.weatherIconUrl
        if (template.isNullOrBlank()) return
        val iconUrl = template.replace("{IconId}", Uri.encode(primaryIconId))
        CoroutineScope(Dispatchers.IO).launch {
            val bitmap = try {
                val connection = URL(iconUrl).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 5000
                    connection.readTimeout = 5000
                    connection.inputStream.use { BitmapFactory.decodeStream(it) }
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                Log.w("Weather", "Failed to load weather icon: ${e.message}")
                null
            }
            if (bitmap != null) {
                withContext(Dispatchers.Main) {
                    if (weatherIconId != primaryIconId) return@withContext
                    weatherIcon = bitmap
                    weatherIconScaled = null
                    updateDateTimeWeather()
                }
            }
        }
    }

    private fun getServerSettings(
        onSuccess: (Helpers.ServerSettings) -> Unit,
        onFailure: (Throwable) -> Unit,
        maxRetries: Int = 18,
        retryDelayMillis: Long = 5000
    ) {
        var retryCount = 0

        fun attemptFetch() {
            apiService.getServerSettings().enqueue(object : Callback<Helpers.ServerSettings> {
                override fun onResponse(
                    call: Call<Helpers.ServerSettings>,
                    response: Response<Helpers.ServerSettings>
                ) {
                    if (response.isSuccessful) {
                        val serverSettingsResponse = response.body()
                        if (serverSettingsResponse != null) {
                            onSuccess(serverSettingsResponse)
                        } else {
                            handleFailure(Exception("Empty response body"))
                        }
                    } else {
                        handleFailure(Exception("HTTP ${response.code()}: ${response.message()}"))
                    }
                }

                override fun onFailure(call: Call<Helpers.ServerSettings>, t: Throwable) {
                    handleFailure(t)
                }

                private fun handleFailure(t: Throwable) {
                    if (retryCount < maxRetries) {
                        retryCount++
                        Toast.makeText(
                            this@ScreenSaverService,
                            "Retrying to fetch server settings... Attempt $retryCount of $maxRetries",
                            Toast.LENGTH_SHORT
                        ).show()
                        Handler(Looper.getMainLooper()).postDelayed({
                            attemptFetch()
                        }, retryDelayMillis)
                    } else {
                        onFailure(t)
                    }
                }
            })
        }

        attemptFetch()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun loadSettings() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        blurredBackground = prefs.getBoolean("blurredBackground", true)
        showCurrentDate = prefs.getBoolean("showCurrentDate", true)
        var savedUrl = prefs.getString("webview_url", "") ?: ""
        useWebView = prefs.getBoolean("useWebView", false)
        val authSecret = prefs.getString("authSecret", "") ?: ""

        webView.visibility = if (useWebView) View.VISIBLE else View.GONE
        imageView1.visibility = if (useWebView) View.GONE else View.VISIBLE
        imageView2.visibility = if (useWebView) View.GONE else View.VISIBLE
        txtPhotoInfo.visibility = View.GONE //enabled in onSettingsLoaded based on server settings
        txtDateTime.visibility = View.GONE //enabled in onSettingsLoaded based on server settings

        if (useWebView) {
            offlineMode = false
            handler.removeCallbacks(serverCheckRunnable)
            savedUrl = if (authSecret.isNotEmpty()) {
                savedUrl.toUri()
                    .buildUpon()
                    .appendQueryParameter("authsecret", authSecret)
                    .build()
                    .toString()
            } else {
                savedUrl
            }
            handler.removeCallbacks(imageRunnable)
            handler.removeCallbacks(weatherRunnable)
            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url
                    if (url != null) {
                        // Open the URL in the default browser
                        val intent = Intent(Intent.ACTION_VIEW, url)
                        startActivity(intent)
                        return true
                    }
                    return false
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)

                    // Subresource errors (XHR, images, event streams) are the page's own
                    // business. Reloading on them also loops: a reload cancels any request
                    // still in flight, and that cancellation is reported here as an error.
                    if (request?.isForMainFrame != true) {
                        return
                    }

                    if (error != null) {
                        view?.loadUrl("file:///android_asset/error_page.html")

                        Handler(Looper.getMainLooper()).postDelayed({
                            val errorCode = error.errorCode
                            val errorDescription = error.description.toString().replace("'", "\\'")
                            view?.evaluateJavascript("showError('$errorCode', '$errorDescription')", null)
                        }, 500)
                    }
                    Handler(Looper.getMainLooper()).postDelayed({
                        webView.loadUrl(savedUrl)
                    }, 5000)
                }
            }
            webView.settings.javaScriptEnabled = true
            webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webView.settings.domStorageEnabled = true
            loadWebViewWithRetry(savedUrl)
        } else {
            serverBaseUrl = if (savedUrl.endsWith("/")) savedUrl else "$savedUrl/"
            retrofit = Helpers.createRetrofit(savedUrl, authSecret)
            apiService = retrofit!!.create(Helpers.ApiService::class.java)
            val cachedSettings = Helpers.loadServerSettings(applicationContext)
            if (cachedSettings != null && imageCache.hasEntries()) {
                // Start from the cache immediately, then look for the server in the background
                serverSettings = cachedSettings
                offlineMode = true
                onSettingsLoaded()
                handler.removeCallbacks(serverCheckRunnable)
                handler.post(serverCheckRunnable)
            } else {
                offlineMode = false
                handler.removeCallbacks(serverCheckRunnable)
                getServerSettings(
                    onSuccess = { settings ->
                        serverSettings = settings
                        Helpers.saveServerSettings(applicationContext, settings)
                        onSettingsLoaded()
                    },
                    onFailure = { error ->
                        Toast.makeText(
                            this,
                            "Failed to load server settings: ${error.localizedMessage}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
        }
    }

    private fun refreshServerSettings() {
        getServerSettings(
            onSuccess = { settings ->
                offlineMode = false
                handler.removeCallbacks(serverCheckRunnable)
                serverSettings = settings
                Helpers.saveServerSettings(applicationContext, settings)
                onSettingsLoaded()
            },
            onFailure = {
                if (offlineMode) handler.postDelayed(serverCheckRunnable, 15000)
            },
            maxRetries = 0
        )
    }

    private fun onSettingsLoaded() {
        val textSizePercent = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            .getInt("textSizePercent", 100)
        if (serverSettings.imageFill){
            imageView1.scaleType = ImageView.ScaleType.CENTER_CROP
            imageView2.scaleType = ImageView.ScaleType.CENTER_CROP
        }
        else{
            imageView1.scaleType = ImageView.ScaleType.FIT_CENTER
            imageView2.scaleType = ImageView.ScaleType.FIT_CENTER
        }
        if (serverSettings.showPhotoDate || serverSettings.showImageLocation) {
            txtPhotoInfo.visibility = View.VISIBLE
            txtPhotoInfo.textSize =
                Helpers.scaledFontSizeSp(serverSettings.baseFontSize, this, textSizePercent)
            if (serverSettings.primaryColor != null) {
                txtPhotoInfo.setTextColor(
                    runCatching { serverSettings.primaryColor!!.toColorInt() }
                        .getOrDefault(Color.WHITE)
                )
            } else {
                txtPhotoInfo.setTextColor(Color.WHITE)
            }
        } else {
            txtPhotoInfo.visibility = View.GONE
        }
        if (serverSettings.showClock) {
            txtDateTime.visibility = View.VISIBLE
            txtDateTime.textSize =
                Helpers.scaledFontSizeSp(serverSettings.baseFontSize, this, textSizePercent)
            if (serverSettings.primaryColor != null) {
                txtDateTime.setTextColor(
                    runCatching { serverSettings.primaryColor!!.toColorInt() }
                        .getOrDefault(Color.WHITE)
                )
            } else {
                txtDateTime.setTextColor(Color.WHITE)
            }
        } else {
            txtDateTime.visibility = View.GONE
        }

        getNextImage()
        startImageTimer()

        if (serverSettings.showClock) {
            getWeather()
            if (!isWeatherTimerRunning) {
                isWeatherTimerRunning = true
                handler.postDelayed(object : Runnable {
                    override fun run() {
                        getWeather()
                        handler.postDelayed(this, 600000)
                    }
                }, (300000))
            }

        }
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "ImmichFrame::ScreenSaverWakeLock"
            )
            wakeLock?.acquire(120 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
        wakeLock = null
    }

    private fun loadWebViewWithRetry(
        url: String,
        attempt: Int = 1,
        maxAttempts: Int = 36
    ) {
        webViewRetryScope?.launch {
            val reachable = withContext(Dispatchers.IO) {
                Helpers.isServerReachable(url)
            }

            if (reachable) {
                webView.loadUrl(url)
            } else if (attempt <= maxAttempts) {
                Toast.makeText(
                    this@ScreenSaverService,
                    "Connecting to server... Attempt $attempt of $maxAttempts",
                    Toast.LENGTH_SHORT
                ).show()

                delay(5_000)
                loadWebViewWithRetry(url, attempt + 1, maxAttempts)
            } else {
                Toast.makeText(
                    this@ScreenSaverService,
                    "Could not connect to server after $maxAttempts attempts",
                    Toast.LENGTH_LONG
                ).show()

                webView.loadUrl(url)
            }
        }
    }
}