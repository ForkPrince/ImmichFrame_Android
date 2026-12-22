package com.immichframe.immichframe

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.media.MediaPlayer
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import androidx.preference.PreferenceManager
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import retrofit2.Retrofit
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.*
import androidx.lifecycle.lifecycleScope
import androidx.core.graphics.toColorInt
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.core.view.isVisible

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var imageView1: ImageView
    private lateinit var imageView2: ImageView
    private lateinit var videoView: VideoView
    private lateinit var txtPhotoInfo: TextView
    private lateinit var txtDateTime: TextView
    private lateinit var btnPrevious: Button
    private lateinit var btnPause: Button
    private lateinit var btnNext: Button
    private lateinit var dimOverlay: View
    private lateinit var swipeRefreshLayout: View
    private lateinit var serverSettings: Helpers.ServerSettings
    private var retrofit: Retrofit? = null
    private lateinit var apiService: Helpers.ApiService
    private lateinit var rcpServer: RpcHttpServer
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
    private var lightSensorRegistered = false
    private val lightSensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_LIGHT) return
            applyLightSensorBrightness(event.values.firstOrNull() ?: return)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    // Long-press on the frame reopens settings while the settings lock is on,
    // for touch devices without a remote
    private var settingsLockActive = false
    private var lockTouchStartX = 0f
    private var lockTouchStartY = 0f
    private val lockUnlockRunnable = Runnable { settingsAction() }
    // Native video: upcoming assets from api/Asset decide when a video slot comes up
    private val assetQueue = ArrayDeque<Helpers.AssetSummary>()
    private var serverBaseUrl = ""
    private var serverAuthSecret = ""
    private var isPlayingVideo = false
    // Bumped on every settings load so api/Asset responses from an earlier session are dropped
    private var assetQueueGeneration = 0
    // Bumped when a video starts so image decodes still running in showImage() are dropped
    private var imageRenderGeneration = 0
    private var imageVisibilityBeforeVideo = Pair(View.GONE, View.GONE)
    // Cleared once the first video frame renders; fires if playback never gets that far
    private val videoStallRunnable = Runnable {
        if (isPlayingVideo) {
            Log.w("MainActivity", "Video did not start in time, skipping")
            onVideoFinished()
        }
    }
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
    private val activeCheckRunnable = object : Runnable {
        override fun run() {
            checkActiveTime()
            handler.postDelayed(this, 30000)
        }
    }
    // While the frame starts from the offline cache, poll for the server and
    // switch back to live content as soon as it answers.
    private var offlineMode = false
    private var networkCallbackRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // Wi-Fi just came up: check the server right away instead of waiting
            if (offlineMode) handler.post(serverCheckRunnable)
        }
    }
    private val serverCheckRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!offlineMode || useWebView || isFrameInactive == true) return
            CoroutineScope(Dispatchers.IO).launch {
                val reachable = Helpers.isServerReachable(serverBaseUrl)
                withContext(Dispatchers.Main) {
                    if (!offlineMode) return@withContext
                    Log.d("MainActivity", "Server reachable: $reachable")
                    if (reachable) {
                        refreshServerSettings()
                    } else {
                        handler.postDelayed(serverCheckRunnable, 15000)
                    }
                }
            }
        }
    }
    private var isFrameInactive: Boolean? = null
    private var isManualOverride = false
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> onScreenTurnedOn()
                Intent.ACTION_SCREEN_OFF -> onScreenTurnedOff()
            }
        }
    }
    private var isShowingFirst = true
    private var zoomAnimator: ObjectAnimator? = null

    private val settingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                loadSettings()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        //force dark mode
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        super.onCreate(savedInstanceState)

        if (PreferenceManager.getDefaultSharedPreferences(applicationContext)
                .getBoolean("keepScreenOn", true)
        ) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        setContentView(R.layout.main_view)
        hideSystemUI()

        // Clean up settings of the removed Screen Dimming feature (replaced by Active Times)
        PreferenceManager.getDefaultSharedPreferences(applicationContext).edit()
            .remove("screenDim")
            .remove("dim_time_range")
            .remove("dimStartHour")
            .remove("dimStartMinute")
            .remove("dimEndHour")
            .remove("dimEndMinute")
            .apply()

        webView = findViewById(R.id.webView)
        webView.setBackgroundColor(Color.BLACK)
        webView.loadUrl("about:blank")
        imageView1 = findViewById(R.id.imageView1)
        imageView2 = findViewById(R.id.imageView2)
        videoView = findViewById(R.id.videoView)
        txtPhotoInfo = findViewById(R.id.txtPhotoInfo)
        txtDateTime = findViewById(R.id.txtDateTime)
        btnPrevious = findViewById(R.id.btnPrevious)
        btnPause = findViewById(R.id.btnPause)
        btnNext = findViewById(R.id.btnNext)
        dimOverlay = findViewById(R.id.dimOverlay)
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout)
        imageCache = ImageCache(applicationContext)
        localPictures = LocalPictureSource(applicationContext)

        val swipeRefreshLayout = findViewById<SwipeRefreshLayout>(R.id.swipeRefreshLayout)
        swipeRefreshLayout.setOnRefreshListener {
            swipeRefreshLayout.isRefreshing = false
            settingsAction()
        }

        btnPrevious.setOnClickListener {
            val toast = Toast.makeText(this, "Previous", Toast.LENGTH_SHORT)
            toast.setGravity(Gravity.CENTER_VERTICAL or Gravity.START, 0, 0)
            toast.show()
            previousAction()
        }

        btnPause.setOnClickListener {
            val toast = Toast.makeText(this, "Pause", Toast.LENGTH_SHORT)
            toast.setGravity(Gravity.CENTER, 0, 0)
            toast.show()
            pauseAction()
        }

        btnNext.setOnClickListener {
            val toast = Toast.makeText(this, "Next", Toast.LENGTH_SHORT)
            toast.setGravity(Gravity.CENTER_VERTICAL or Gravity.END, 0, 0)
            toast.show()
            nextAction()
        }

        rcpServer = RpcHttpServer(
            context = applicationContext,
            localPictures = localPictures,
            onFrameActiveCommand = { active -> runOnUiThread { setFrameActive(active) } },
            onNextCommand = { runOnUiThread { nextAction() } },
            onPreviousCommand = { runOnUiThread { previousAction() } },
            onPauseCommand = { runOnUiThread { pauseAction() } },
            onSettingsCommand = { runOnUiThread { settingsAction() } },
            onBrightnessCommand = { brightness -> runOnUiThread { screenBrightnessAction(brightness) } },
        )
        rcpServer.start()

        registerReceiver(
            screenStateReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
        )

        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        val savedUrl = prefs.getString("webview_url", "") ?: ""

        if (savedUrl.isBlank()) {
            val intent = Intent(this@MainActivity, SettingsActivity::class.java)
            settingsLauncher.launch(intent)
        } else {
            loadSettings()
        }
    }

    private fun showImage(imageResponse: Helpers.ImageResponse) {
        val renderGeneration = imageRenderGeneration
        // Snapshot on the main thread: playVideo() may clear portraitCache while decoding
        val cachedPortrait = portraitCache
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
                if (cachedPortrait != null) {
                    var decodedPortraitImageBitmap =
                        Helpers.decodeBitmapFromBytes(cachedPortrait.randomImageBase64)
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
                    // On the main thread, like playVideo(), so a video can't start in between
                    withContext(Dispatchers.Main) {
                        if (renderGeneration == imageRenderGeneration) {
                            portraitCache = imageResponse
                            getNextRandomImage()
                        }
                    }
                    return@launch
                }
            } else if (!imageResponse.cached && !imageResponse.local) {
                randomBitmap = Helpers.reduceBitmapQuality(randomBitmap, maxSize * 2)
            }

            withContext(Dispatchers.Main) {
                if (renderGeneration != imageRenderGeneration) {
                    // Never attached to a view, so safe to free right away
                    randomBitmap.recycle()
                    thumbHashBitmap.recycle()
                    return@withContext
                }
                updateUI(randomBitmap, thumbHashBitmap, isMerged, imageResponse, cachedPortrait)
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
        imageResponse: Helpers.ImageResponse,
        mergedPortrait: Helpers.ImageResponse?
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

        if (isMerged && mergedPortrait != null) {
            val mergedPhotoDate =
                if (mergedPortrait.photoDate.isNotEmpty() || imageResponse.photoDate.isNotEmpty()) {
                    "${mergedPortrait.photoDate} | ${imageResponse.photoDate}"
                } else {
                    ""
                }

            val mergedImageLocation =
                if (mergedPortrait.imageLocation.isNotEmpty() || imageResponse.imageLocation.isNotEmpty()) {
                    "${mergedPortrait.imageLocation} | ${imageResponse.imageLocation}"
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
        stopVideo()
        if (localPictures.shouldTryLocal()) {
            val order = if (::serverSettings.isInitialized) serverSettings.imageOrder else null
            val dateFormat = if (::serverSettings.isInitialized) serverSettings.photoDateFormat else null
            val maxSize = localPictureMaxSize()
            lifecycleScope.launch {
                val local = withContext(Dispatchers.IO) {
                    localPictures.next(maxSize, order, dateFormat)
                }
                // A video may have started while the picture was being decoded
                if (isPlayingVideo) return@launch
                if (local != null) {
                    previousImage = currentImage
                    currentImage = local
                    showImage(local)
                } else {
                    getNextRemoteImage()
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
        val next = assetQueue.removeFirstOrNull()
        when {
            next == null -> refillAssetQueue()
            next.type.equals("video", ignoreCase = true) -> playVideo(next.id)
            // Images keep the RandomImageAndInfo path (date, location, thumbhash, splitview);
            // the queue only decides when a video slot comes up.
            else -> getNextRandomImage()
        }
    }

    private fun refillAssetQueue() {
        val generation = assetQueueGeneration
        apiService.getAssets().enqueue(object : Callback<List<Helpers.AssetSummary>> {
            override fun onResponse(
                call: Call<List<Helpers.AssetSummary>>,
                response: Response<List<Helpers.AssetSummary>>
            ) {
                if (generation != assetQueueGeneration || useWebView) return
                val assets = response.body().orEmpty()
                if (response.isSuccessful && assets.isNotEmpty()) {
                    assetQueue.addAll(assets)
                    getNextImage()
                } else {
                    getNextRandomImage()
                }
            }

            override fun onFailure(call: Call<List<Helpers.AssetSummary>>, t: Throwable) {
                if (generation != assetQueueGeneration || useWebView) return
                Log.w("MainActivity", "Failed to load asset list: ${t.localizedMessage}")
                getNextRandomImage()
            }
        })
    }

    private fun playVideo(assetId: String) {
        stopImageTimer()
        zoomAnimator?.cancel()
        isPlayingVideo = true
        imageRenderGeneration++
        // Don't pair a pre-video portrait with whatever comes after the video
        portraitCache = null

        // The SurfaceView clears only the video's own rect, so hide the images around it
        imageVisibilityBeforeVideo = Pair(imageView1.visibility, imageView2.visibility)
        imageView1.visibility = View.INVISIBLE
        imageView2.visibility = View.INVISIBLE
        txtPhotoInfo.text = ""

        val uri = "${serverBaseUrl}api/Asset/$assetId/Asset".toUri()
            .buildUpon()
            .appendQueryParameter("assetType", "Video")
            .build()
        val headers = if (serverAuthSecret.isNotEmpty()) {
            mapOf("Authorization" to "Bearer $serverAuthSecret")
        } else {
            emptyMap()
        }

        videoView.setOnPreparedListener { player ->
            if (serverSettings.playAudio) {
                player.setVolume(1f, 1f)
            } else {
                player.setVolume(0f, 0f)
            }
            videoView.start()
        }
        videoView.setOnInfoListener { _, what, _ ->
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                handler.removeCallbacks(videoStallRunnable)
            }
            false
        }
        videoView.setOnCompletionListener { onVideoFinished() }
        videoView.setOnErrorListener { _, what, extra ->
            Log.w("MainActivity", "Video $assetId failed (what=$what, extra=$extra)")
            onVideoFinished()
            true
        }
        videoView.visibility = View.VISIBLE
        videoView.setVideoURI(uri, headers)
        handler.postDelayed(videoStallRunnable, 20_000)
    }

    private fun onVideoFinished() {
        if (!isPlayingVideo) return
        getNextImage()
        startImageTimer()
    }

    private fun stopVideo() {
        if (!isPlayingVideo) return
        isPlayingVideo = false
        handler.removeCallbacks(videoStallRunnable)
        videoView.stopPlayback()
        videoView.visibility = View.GONE
        imageView1.visibility = imageVisibilityBeforeVideo.first
        imageView2.visibility = imageVisibilityBeforeVideo.second
    }

    private fun getNextRandomImage() {
        apiService.getImageData().enqueue(object : Callback<Helpers.ImageResponse> {
            override fun onResponse(
                call: Call<Helpers.ImageResponse>,
                response: Response<Helpers.ImageResponse>
            ) {
                if (response.isSuccessful) {
                    val imageResponse = response.body()
                    if (imageResponse != null) {
                        // A video started while this request was in flight; it was never shown
                        if (isPlayingVideo) return
                        previousImage = currentImage
                        currentImage = imageResponse
                        showImage(imageResponse)
                    }
                } else {
                    Log.w("MainActivity", "Failed to load image (HTTP ${response.code()})")
                    showCachedImage()
                }
            }

            override fun onFailure(call: Call<Helpers.ImageResponse>, t: Throwable) {
                Log.w("MainActivity", "Failed to load image: ${t.localizedMessage}")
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
                if (isPlayingVideo) return@withContext
                if (cached == null) {
                    Toast.makeText(
                        this@MainActivity,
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
        // A playing video advances the slideshow itself when it ends
        if (!isImageTimerRunning && !isPlayingVideo) {
            isImageTimerRunning = true
            handler.postDelayed(imageRunnable, (serverSettings.interval * 1000).toLong())
        }
    }

    private fun stopImageTimer() {
        isImageTimerRunning = false
        handler.removeCallbacks(imageRunnable)
    }

    private fun startWeatherTimer() {
        // Restart the cycle so a fresh fetch happens right away (e.g. after the
        // server reconnects) instead of waiting for the next 10 minute tick.
        handler.removeCallbacks(weatherRunnable)
        isWeatherTimerRunning = true
        handler.post(weatherRunnable)
    }

    private fun stopWeatherTimer() {
        isWeatherTimerRunning = false
        handler.removeCallbacks(weatherRunnable)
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
        maxRetries: Int = 36,
        retryDelayMillis: Long = 5000
    ) {
        var retryCount = 0

        fun attemptFetch() {
            if (useWebView) {
                return
            }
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
                    if (useWebView) {
                        return
                    }
                    if (retryCount < maxRetries) {
                        retryCount++
                        Toast.makeText(
                            this@MainActivity,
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
        val settingsLock = prefs.getBoolean("settingsLock", false)
        val activeTimes = prefs.getBoolean("activeTimes", false)
        settingsLockActive = settingsLock

        // Guard: Exit immediately if the URL hasn't been set yet
        if (savedUrl.isBlank()) {
            return
        }

        applyDeviceDisplaySettings(prefs)

        webView.visibility = if (useWebView) View.VISIBLE else View.GONE
        imageView1.visibility = if (useWebView) View.GONE else View.VISIBLE
        imageView2.visibility = if (useWebView) View.GONE else View.VISIBLE
        btnPrevious.visibility = if (useWebView) View.GONE else View.VISIBLE
        btnPause.visibility = if (useWebView) View.GONE else View.VISIBLE
        btnNext.visibility = if (useWebView) View.GONE else View.VISIBLE
        swipeRefreshLayout.isEnabled = !settingsLock
        txtPhotoInfo.visibility = View.GONE //enabled in onSettingsLoaded based on server settings
        txtDateTime.visibility = View.GONE //enabled in onSettingsLoaded based on server settings
        stopVideo()
        assetQueue.clear()
        assetQueueGeneration++

        if (activeTimes) {
            handler.removeCallbacks(activeCheckRunnable)
            handler.post(activeCheckRunnable)
        } else {
            handler.removeCallbacks(activeCheckRunnable)
            if (isFrameInactive != false) {
                setFrameActive(true)
            }
        }
        if (useWebView) {
            stopOfflineMode()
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
                        //check url again in case the user has changed it
                        var currentUrl = prefs.getString("webview_url", "")?.trim() ?: ""
                        currentUrl = if (authSecret.isNotEmpty()) {
                            savedUrl.toUri()
                                .buildUpon()
                                .appendQueryParameter("authsecret", authSecret)
                                .build()
                                .toString()
                        } else {
                            currentUrl
                        }
                        if (currentUrl.isNotEmpty()) {
                            webView.loadUrl(currentUrl)
                        }
                    }, 5000)
                }
            }
            webView.settings.javaScriptEnabled = true
            webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webView.settings.domStorageEnabled = true
            loadWebViewWithRetry(savedUrl)
        } else {
            serverBaseUrl = if (savedUrl.endsWith("/")) savedUrl else "$savedUrl/"
            serverAuthSecret = authSecret
            retrofit = Helpers.createRetrofit(savedUrl, authSecret)
            apiService = retrofit!!.create(Helpers.ApiService::class.java)
            val cachedSettings = Helpers.loadServerSettings(applicationContext)
            if (cachedSettings != null && imageCache.hasEntries()) {
                // Start from the cache immediately, then look for the server in the background
                serverSettings = cachedSettings
                startOfflineMode()
                onSettingsLoaded()
            } else {
                stopOfflineMode()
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
                        // Keep looking for the server in the background instead of giving up
                        startOfflineMode()
                    }
                )
            }
        }
    }

    private fun refreshServerSettings() {
        getServerSettings(
            onSuccess = { settings ->
                stopOfflineMode()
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

    private fun startOfflineMode() {
        offlineMode = true
        registerNetworkCallback()
        handler.removeCallbacks(serverCheckRunnable)
        handler.post(serverCheckRunnable)
    }

    private fun stopOfflineMode() {
        offlineMode = false
        handler.removeCallbacks(serverCheckRunnable)
        unregisterNetworkCallback()
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
                .registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (e: Exception) {
            Log.w("MainActivity", "Unable to watch network state: ${e.message}")
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        networkCallbackRegistered = false
        try {
            (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
                .unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            Log.w("MainActivity", "Unable to stop watching network state: ${e.message}")
        }
    }

    private fun onSettingsLoaded() {
        val textSizePercent = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            .getInt("textSizePercent", 100)
        if (serverSettings.imageFill) {
            imageView1.scaleType = ImageView.ScaleType.CENTER_CROP
            imageView2.scaleType = ImageView.ScaleType.CENTER_CROP
        } else {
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
            startWeatherTimer()
        }
    }

    private fun previousAction() {
        if (!useWebView && !::serverSettings.isInitialized) {
            return
        }
        if (useWebView) {
            // Simulate a key press
            webView.requestFocus()
            val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)
            dispatchKeyEvent(event)
        } else {
            // During a video, the last image shown is currentImage, not previousImage
            val safePreviousImage = if (isPlayingVideo) currentImage else previousImage
            if (safePreviousImage != null) {
                stopVideo()
                stopImageTimer()
                showImage(safePreviousImage)
                startImageTimer()
            }
        }
    }

    private fun nextAction() {
        if (!useWebView && !::serverSettings.isInitialized) {
            return
        }
        if (useWebView) {
            // Simulate a key press
            webView.requestFocus()
            val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)
            dispatchKeyEvent(event)
        } else {
            stopImageTimer()
            getNextImage()
            startImageTimer()
        }
    }

    private fun pauseAction() {
        if (!useWebView && !::serverSettings.isInitialized) {
            return
        }
        if (useWebView) {
            // Simulate a key press
            webView.requestFocus()
            val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)
            dispatchKeyEvent(event)
        } else if (isPlayingVideo) {
            if (videoView.isPlaying) videoView.pause() else videoView.start()
        } else {
            zoomAnimator?.cancel()
            if (isImageTimerRunning) {
                stopImageTimer()
            } else {
                getNextImage()
                startImageTimer()
            }
        }
    }

    private fun settingsAction() {
        val intent = Intent(this, SettingsActivity::class.java)
        stopVideo()
        stopImageTimer()
        settingsLauncher.launch(intent)
    }

    private fun screenBrightnessAction(brightness: Float) {
        val lp = window.attributes
        if (brightness < 0) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            lp.screenBrightness = brightness
        }
        window.attributes = lp
    }

    /**
     * Applies the display preferences from the Device Settings screen: brightness
     * (manual, light-sensor automatic, or system), keep-screen-on and orientation.
     */
    private fun applyDeviceDisplaySettings(prefs: SharedPreferences) {
        if (prefs.getBoolean("keepScreenOn", true)) {
            if (isFrameInactive != true) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        if (prefs.getBoolean("autoBrightness", false) && hasLightSensor()) {
            startLightSensor()
        } else {
            stopLightSensor()
            val brightness = prefs.getInt("screenBrightness", 0)
            val lp = window.attributes
            lp.screenBrightness = if (brightness > 0) {
                brightness / 100f
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = lp
        }

        requestedOrientation = when (prefs.getString("screenOrientation", "auto")) {
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "reverseLandscape" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            "reversePortrait" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            "sensorLandscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "fullSensor" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun hasLightSensor(): Boolean =
        (getSystemService(SENSOR_SERVICE) as SensorManager)
            .getDefaultSensor(Sensor.TYPE_LIGHT) != null

    private fun startLightSensor() {
        if (lightSensorRegistered) return
        val sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return
        sensorManager.registerListener(
            lightSensorListener,
            lightSensor,
            SensorManager.SENSOR_DELAY_NORMAL
        )
        lightSensorRegistered = true
    }

    private fun stopLightSensor() {
        if (!lightSensorRegistered) return
        (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(lightSensorListener)
        lightSensorRegistered = false
    }

    private fun applyLightSensorBrightness(lux: Float) {
        if (isFrameInactive == true) return
        // Perceptual curve: dim in dark rooms, full brightness in daylight
        val fraction = 0.12f + 0.88f * sqrt(lux.coerceIn(0f, 1500f) / 1500f)
        val lp = window.attributes
        lp.screenBrightness = fraction.coerceIn(0.05f, 1f)
        window.attributes = lp
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (settingsLockActive) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lockTouchStartX = ev.x
                    lockTouchStartY = ev.y
                    handler.removeCallbacks(lockUnlockRunnable)
                    handler.postDelayed(lockUnlockRunnable, 2000L)
                }

                MotionEvent.ACTION_MOVE -> {
                    val slop = ViewConfiguration.get(this).scaledTouchSlop * 2
                    if (abs(ev.x - lockTouchStartX) > slop || abs(ev.y - lockTouchStartY) > slop) {
                        handler.removeCallbacks(lockUnlockRunnable)
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    handler.removeCallbacks(lockUnlockRunnable)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    settingsAction()
                    return true
                }

                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    pauseAction()
                    return true
                }
            }
            if (!useWebView) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        previousAction()
                        return true
                    }

                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        nextAction()
                        return true
                    }

                    KeyEvent.KEYCODE_SPACE -> {
                        pauseAction()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @SuppressLint("NewApi")
    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // For API 30 and above
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            // For API 21 to 29
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
        }
    }

    private fun checkActiveTime() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        val schedule = Helpers.parseActiveSchedule(prefs.getString("activeSchedule", null))
        val shouldBeActive = Helpers.isActiveNow(schedule, Calendar.getInstance())

        if (shouldBeActive && isFrameInactive != false) {
            setFrameActive(true)
        } else if (!shouldBeActive) {
            if (isFrameInactive != true) {
                setFrameActive(false)
            } else {
                // Already inactive: re-arm in case the schedule changed and the
                // existing wake alarm now points at a stale time.
                scheduleWakeAlarm()
            }
        }
    }

    private fun setFrameActive(active: Boolean) {
        if (active) {
            isFrameInactive = false
            cancelWakeAlarm()
            // Power the screen back on and show over the keyguard
            wakeScreen()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
                val keyguardManager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
                keyguardManager.requestDismissKeyguard(this, null)
            }
            var flags = WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            if (PreferenceManager.getDefaultSharedPreferences(applicationContext)
                    .getBoolean("keepScreenOn", true)
            ) {
                flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            }
            window.addFlags(flags)
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
            if (dimOverlay.isVisible) {
                dimOverlay.animate()
                    .alpha(0f)
                    .setDuration(500L)
                    .withEndAction {
                        dimOverlay.visibility = View.GONE
                        loadSettings()
                    }
                    .start()
            } else {
                loadSettings()
            }
        } else {
            isFrameInactive = true
            // Stop refreshing content while inactive
            stopVideo()
            stopImageTimer()
            stopWeatherTimer()
            stopLightSensor()
            handler.removeCallbacks(serverCheckRunnable)
            if (useWebView) {
                webView.loadUrl("about:blank")
            }
            dimOverlay.apply {
                visibility = View.VISIBLE
                alpha = 0.99f
            }
            val lp = window.attributes
            lp.screenBrightness = 0f
            window.attributes = lp
            // Stop forcing the screen to stay on and allow it to power off
            window.clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(false)
                setTurnScreenOn(false)
            }
            // Wake the device back up at the next scheduled active time
            scheduleWakeAlarm()
            // Actively turn the screen off and sleep the device (requires device admin)
            lockDeviceIfPossible()
        }
    }

    private fun onScreenTurnedOn() {
        // Manual power-button override: when the schedule has put the frame to sleep and the
        // user turns the screen on, temporarily show the frame without forcing it to stay on.
        if (isFrameInactive == true && !isManualOverride) {
            isManualOverride = true
            showFrameTemporarily()
        }
    }

    private fun onScreenTurnedOff() {
        // The manual override ended (screen timed out or was turned off); re-evaluate the
        // current schedule before deciding whether to sleep again. The user may have disabled
        // Active Times or a new active period may have started while they were viewing.
        if (isManualOverride) {
            isManualOverride = false
            val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            val activeTimes = prefs.getBoolean("activeTimes", false)
            val schedule = Helpers.parseActiveSchedule(prefs.getString("activeSchedule", null))
            val shouldBeActive =
                !activeTimes || Helpers.isActiveNow(schedule, Calendar.getInstance())
            setFrameActive(shouldBeActive)
        }
    }

    private fun showFrameTemporarily() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val keyguardManager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
            keyguardManager.requestDismissKeyguard(this, null)
        }
        // Show over the keyguard but do NOT add FLAG_KEEP_SCREEN_ON, so the device's normal
        // screen timeout still applies and the schedule resumes once the screen turns off.
        window.addFlags(
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        if (dimOverlay.isVisible) {
            dimOverlay.animate()
                .alpha(0f)
                .setDuration(500L)
                .withEndAction {
                    dimOverlay.visibility = View.GONE
                    loadSettings()
                }
                .start()
        } else {
            loadSettings()
        }
    }

    private fun wakeScreen() {
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager

        @Suppress("DEPRECATION")
        val wakeLock = powerManager.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    or PowerManager.ACQUIRE_CAUSES_WAKEUP
                    or PowerManager.ON_AFTER_RELEASE,
            "immichframe:activeWake",
        )
        // Briefly wake the screen, then auto-release; FLAG_KEEP_SCREEN_ON keeps it on after
        wakeLock.acquire(3000L)
    }

    private fun lockDeviceIfPossible() {
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isAdminActive(FrameDeviceAdminReceiver.componentName(this))) {
            try {
                dpm.lockNow()
            } catch (e: SecurityException) {
                Log.w("MainActivity", "Unable to lock device: ${e.message}")
            }
        } else {
            Log.i(
                "MainActivity",
                "Device admin not enabled; screen will only dim. Enable it in Settings to fully sleep.",
            )
        }
    }

    private fun wakeAlarmPendingIntent(): PendingIntent {
        val intent = Intent(this, ScheduleWakeReceiver::class.java).apply {
            action = ScheduleWakeReceiver.ACTION_WAKE
        }
        return PendingIntent.getBroadcast(
            this,
            ScheduleWakeReceiver.REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun scheduleWakeAlarm() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        val schedule = Helpers.parseActiveSchedule(prefs.getString("activeSchedule", null))
        val alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager
        val pendingIntent = wakeAlarmPendingIntent()
        // Always clear any previous alarm first so a stale wake time is dropped even when the
        // schedule no longer has an upcoming active start.
        alarmManager.cancel(pendingIntent)
        val next = Helpers.nextActiveStart(schedule, Calendar.getInstance()) ?: return
        try {
            // setExactAndAllowWhileIdle is available since API 23 (minSdk) and wakes from Doze
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                next.timeInMillis,
                pendingIntent,
            )
        } catch (e: SecurityException) {
            // Exact alarms not permitted (API 31+); fall back to an inexact wake (may fire a bit late)
            alarmManager.set(AlarmManager.RTC_WAKEUP, next.timeInMillis, pendingIntent)
            Log.w("MainActivity", "Exact alarm denied, using inexact wake: ${e.message}")
        }
    }

    private fun cancelWakeAlarm() {
        val alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(wakeAlarmPendingIntent())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemUI()
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        // Re-evaluate the schedule whenever the activity returns to the foreground. This is
        // essential when the wake alarm brings an already-running instance forward (which does
        // not re-run onCreate), so the screen powers on immediately instead of waiting for the
        // next periodic check.
        if (isManualOverride) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        settingsLockActive = prefs.getBoolean("settingsLock", false)
        swipeRefreshLayout.isEnabled = !settingsLockActive
        if (::serverSettings.isInitialized && serverSettings.showClock && isFrameInactive != true) {
            // Coming back (e.g. from Android settings): fetch weather again
            startWeatherTimer()
        }
        if (isFrameInactive != true) {
            // Pick up display changes made while the settings screen was open
            applyDeviceDisplaySettings(prefs)
        }
        if (prefs.getBoolean("activeTimes", false)) {
            checkActiveTime()
        } else if (isFrameInactive != false) {
            // Active Times was turned off while the frame was asleep: restore it and drop any
            // pending wake alarm so disabling the feature fully clears its side effects.
            cancelWakeAlarm()
            setFrameActive(true)
        }
    }

    override fun onPause() {
        super.onPause()
        // No need to keep reading the light sensor while the frame is not visible
        stopLightSensor()
    }

    override fun onDestroy() {
        super.onDestroy()
        rcpServer.stop()
        stopVideo()
        stopLightSensor()
        unregisterNetworkCallback()
        unregisterReceiver(screenStateReceiver)
        handler.removeCallbacksAndMessages(null)
    }

    private fun loadWebViewWithRetry(
        url: String,
        attempt: Int = 1,
        maxAttempts: Int = 36
    ) {
        lifecycleScope.launch {
            val reachable = withContext(Dispatchers.IO) {
                Helpers.isServerReachable(url)
            }

            if (reachable) {
                webView.loadUrl(url)
            } else if (attempt <= maxAttempts) {
                Toast.makeText(
                    this@MainActivity,
                    "Connecting to server... Attempt $attempt of $maxAttempts",
                    Toast.LENGTH_SHORT
                ).show()

                delay(5_000)
                loadWebViewWithRetry(url, attempt + 1, maxAttempts)
            } else {
                Toast.makeText(
                    this@MainActivity,
                    "Could not connect to server after $maxAttempts attempts",
                    Toast.LENGTH_LONG
                ).show()

                webView.loadUrl(url)
            }
        }
    }
}
