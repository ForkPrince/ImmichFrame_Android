package com.immichframe.immichframe

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Disk cache of the most recently displayed images so the frame keeps showing
 * something while the server is unreachable.
 *
 * Entries are the display-ready bitmap re-encoded as JPEG (not the original
 * download), which keeps 100 pictures to a few tens of megabytes. The newest
 * [maxEntries] entries are kept; showing a cached picture never writes it back.
 */
class ImageCache(
    private val dir: File,
    private val maxEntries: Int = 100
) {
    constructor(context: Context, maxEntries: Int = 100) : this(
        File(context.cacheDir, "image_history"),
        maxEntries
    )

    private val gson = Gson()
    private val lock = Any()

    data class CachedImage(val response: Helpers.ImageResponse, val fileName: String)

    fun save(
        bitmap: Bitmap,
        thumbHashBase64: String,
        photoDate: String,
        imageLocation: String
    ) {
        val bytes = ByteArrayOutputStream().use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) return
            out.toByteArray()
        }
        saveJpeg(bytes, thumbHashBase64, photoDate, imageLocation)
    }

    internal fun saveJpeg(
        jpeg: ByteArray,
        thumbHashBase64: String,
        photoDate: String,
        imageLocation: String
    ) {
        val hash = MessageDigest.getInstance("MD5").digest(jpeg)
            .joinToString("") { "%02x".format(it) }

        synchronized(lock) {
            if (!dir.exists() && !dir.mkdirs()) return
            // Showing an old picture again moves it to the front instead of duplicating it
            dir.listFiles { file -> file.name.endsWith("_$hash.json") }?.forEach { it.delete() }
            val response = Helpers.ImageResponse(
                randomImageBase64 = Base64.encodeToString(jpeg, Base64.NO_WRAP),
                thumbHashImageBase64 = thumbHashBase64,
                photoDate = photoDate,
                imageLocation = imageLocation,
                cached = true
            )
            try {
                File(dir, "${System.currentTimeMillis()}_$hash.json")
                    .writeText(gson.toJson(response))
            } catch (e: Exception) {
                Log.w("ImageCache", "Failed to cache image: ${e.message}")
                return
            }
            trim()
        }
    }

    fun hasEntries(): Boolean = synchronized(lock) {
        dir.listFiles { file -> file.extension == "json" }?.isNotEmpty() == true
    }

    fun loadRandom(exclude: Collection<String> = emptyList()): CachedImage? = synchronized(lock) {
        val files = dir.listFiles { file -> file.extension == "json" }?.toList() ?: return null
        if (files.isEmpty()) return null
        // Avoid showing the same cached picture twice in a row
        val candidates = files.filter { it.name !in exclude }.ifEmpty { files }
        val file = candidates.random()
        try {
            val response = gson.fromJson(file.readText(), Helpers.ImageResponse::class.java)
            if (response == null ||
                response.randomImageBase64.isNullOrEmpty() ||
                response.thumbHashImageBase64.isNullOrEmpty()
            ) {
                file.delete()
                null
            } else {
                CachedImage(response, file.name)
            }
        } catch (e: Exception) {
            Log.w("ImageCache", "Failed to read cached image: ${e.message}")
            file.delete()
            null
        }
    }

    private fun trim() {
        val files = dir.listFiles { file -> file.extension == "json" }?.sortedBy { it.name }
            ?: return
        files.dropLast(maxEntries).forEach { it.delete() }
    }
}
