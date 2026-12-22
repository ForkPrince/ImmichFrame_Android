package com.immichframe.immichframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.random.Random

/** One picture file inside the folder the user picked. */
data class LocalPicture(
    val name: String,
    val size: Long,
    val lastModified: Long,
    val mimeType: String?
)

/**
 * A folder of pictures, abstracted away from Android's Storage Access
 * Framework so the store can be tested with a plain directory.
 */
interface PictureFolder {
    val displayName: String
    fun list(): List<LocalPicture>
    fun read(name: String): InputStream?
    fun write(name: String, mimeType: String): OutputStream?
    fun delete(name: String): Boolean
}

/** [PictureFolder] backed by a folder the user picked with the system picker. */
class SafPictureFolder(
    private val context: Context,
    private val treeUri: Uri
) : PictureFolder {

    private val rootDocument: DocumentFile? by lazy {
        try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (e: Exception) {
            Log.w("SafPictureFolder", "Unable to open folder: ${e.message}")
            null
        }
    }

    private fun root(): DocumentFile? = rootDocument

    override val displayName: String
        get() = root()?.name?.takeIf { it.isNotBlank() }
            ?: treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
            ?: "Pictures folder"

    override fun list(): List<LocalPicture> = try {
        root()?.listFiles().orEmpty()
            .filter { it.isFile && it.name != null && isPicture(it.name!!, it.type) }
            .map { LocalPicture(it.name!!, it.length(), it.lastModified(), it.type) }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
    } catch (e: Exception) {
        Log.w("SafPictureFolder", "Unable to list folder: ${e.message}")
        emptyList()
    }

    override fun read(name: String): InputStream? = try {
        root()?.findFile(name)?.uri?.let { context.contentResolver.openInputStream(it) }
    } catch (e: Exception) {
        Log.w("SafPictureFolder", "Unable to read $name: ${e.message}")
        null
    }

    override fun write(name: String, mimeType: String): OutputStream? = try {
        val document = root()?.createFile(mimeType, name)
        document?.uri?.let { context.contentResolver.openOutputStream(it, "wt") }
    } catch (e: Exception) {
        Log.w("SafPictureFolder", "Unable to write $name: ${e.message}")
        null
    }

    override fun delete(name: String): Boolean = try {
        root()?.findFile(name)?.delete() ?: false
    } catch (e: Exception) {
        Log.w("SafPictureFolder", "Unable to delete $name: ${e.message}")
        false
    }

    companion object {
        private val PICTURE_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif"
        )

        fun isPicture(name: String, mimeType: String?): Boolean =
            mimeType?.startsWith("image/", ignoreCase = true) == true ||
                    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in PICTURE_EXTENSIONS

        fun mimeTypeFor(name: String): String =
            when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "bmp" -> "image/bmp"
                "heic", "heif" -> "image/heic"
                "avif" -> "image/avif"
                else -> "image/jpeg"
            }
    }
}

/**
 * [PictureFolder] backed by a plain directory. Used on frames without the
 * system folder picker, where the user browses the filesystem in-app.
 */
class FilePictureFolder(private val dir: File) : PictureFolder {

    override val displayName: String
        get() = dir.absolutePath

    override fun list(): List<LocalPicture> = try {
        dir.listFiles().orEmpty()
            .filter { it.isFile && SafPictureFolder.isPicture(it.name, null) }
            .map {
                LocalPicture(it.name, it.length(), it.lastModified(), SafPictureFolder.mimeTypeFor(it.name))
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
    } catch (e: Exception) {
        Log.w("FilePictureFolder", "Unable to list folder: ${e.message}")
        emptyList()
    }

    override fun read(name: String): InputStream? = try {
        File(dir, name).takeIf { it.isFile }?.inputStream()
    } catch (e: Exception) {
        Log.w("FilePictureFolder", "Unable to read $name: ${e.message}")
        null
    }

    override fun write(name: String, mimeType: String): OutputStream? = try {
        if (!dir.exists() && !dir.mkdirs()) {
            null
        } else {
            File(dir, name).outputStream()
        }
    } catch (e: Exception) {
        Log.w("FilePictureFolder", "Unable to write $name: ${e.message}")
        null
    }

    override fun delete(name: String): Boolean = try {
        File(dir, name).delete()
    } catch (e: Exception) {
        Log.w("FilePictureFolder", "Unable to delete $name: ${e.message}")
        false
    }
}

/** Resolves the folder saved in settings, whichever way it was picked. */
object PictureFolders {
    fun fromPreferences(context: Context): PictureFolder? {
        val value = PreferenceManager.getDefaultSharedPreferences(context)
            .getString(LocalImageSettings.KEY_FOLDER, null)
            ?.takeIf { it.isNotBlank() } ?: return null
        return if (value.startsWith("content://")) {
            val uri = try {
                Uri.parse(value)
            } catch (_: Exception) {
                return null
            }
            SafPictureFolder(context, uri)
        } else {
            FilePictureFolder(File(value))
        }
    }
}

/**
 * The pictures in the user's folder, decoded for the slideshow and the
 * management page. Missing folder or lost permission simply means "empty".
 */
class LocalImageStore(private val folderProvider: () -> PictureFolder?) {

    private val lock = Any()
    private var nextIndex = 0
    private var shuffledOrder: List<String> = emptyList()
    private var shuffleIndex = 0

    fun folder(): PictureFolder? = folderProvider()

    fun list(): List<LocalPicture> = folderProvider()?.list().orEmpty()

    fun hasPictures(): Boolean = list().isNotEmpty()

    data class Stats(val count: Int, val bytes: Long)

    fun stats(): Stats {
        val pictures = list()
        return Stats(pictures.size, pictures.sumOf { it.size })
    }

    fun delete(name: String): Boolean = folderProvider()?.delete(name) ?: false

    fun clear(): Int {
        val folder = folderProvider() ?: return 0
        var removed = 0
        folder.list().forEach { if (folder.delete(it.name)) removed++ }
        synchronized(lock) {
            nextIndex = 0
            shuffledOrder = emptyList()
            shuffleIndex = 0
        }
        return removed
    }

    /**
     * Writes an uploaded picture into the folder. Returns the stored name, or
     * null when there is no folder or it is not writable.
     */
    fun save(name: String, mimeType: String, input: InputStream): String? {
        val folder = folderProvider() ?: return null
        val safeName = sanitizeFileName(name, mimeType)
        return try {
            val out = folder.write(safeName, mimeType) ?: return null
            out.use { input.copyTo(it) }
            safeName
        } catch (e: Exception) {
            Log.w("LocalImageStore", "Failed to save $safeName: ${e.message}")
            folder.delete(safeName)
            null
        }
    }

    /** Original file stream for the web page's full-size view. */
    fun open(name: String): InputStream? = folderProvider()?.read(name)

    fun mimeTypeOf(name: String): String =
        list().firstOrNull { it.name == name }?.mimeType ?: "image/jpeg"

    /**
     * Returns the next local picture as a display-ready response, honoring the
     * server's image order. Null when the folder is empty or unreadable.
     */
    fun loadNext(maxSize: Int, order: String?, dateFormat: String?): Helpers.ImageResponse? =
        synchronized(lock) {
            val folder = folderProvider() ?: return null
            val pictures = folder.list()
            if (pictures.isEmpty()) return null
            val picture = when (order?.lowercase(Locale.ROOT)) {
                "random" -> pictures.random()
                "shuffle" -> nextShuffled(pictures) ?: return null
                else -> {
                    val picked = pictures[nextIndex % pictures.size]
                    nextIndex = (nextIndex + 1) % pictures.size
                    picked
                }
            }
            decode(folder, picture, maxSize, dateFormat)
        }

    private fun nextShuffled(pictures: List<LocalPicture>): LocalPicture? {
        val names = pictures.map { it.name }
        if (shuffleIndex >= shuffledOrder.size ||
            shuffledOrder.size != names.size ||
            shuffledOrder.toSet() != names.toSet()
        ) {
            shuffledOrder = names.shuffled()
            shuffleIndex = 0
        }
        val name = shuffledOrder[shuffleIndex]
        shuffleIndex++
        return pictures.firstOrNull { it.name == name }
    }

    private fun decode(
        folder: PictureFolder,
        picture: LocalPicture,
        maxSize: Int,
        dateFormat: String?
    ): Helpers.ImageResponse? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        folder.read(picture.name)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSize.coerceAtLeast(320))
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = folder.read(picture.name)
            ?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null

        val scaled = scaleDown(bitmap, maxSize.coerceAtLeast(320))
        val thumb = scaleDown(scaled, 64)
        try {
            val jpeg = compress(scaled, 85) ?: return null
            val thumbJpeg = compress(thumb, 60) ?: jpeg
            return Helpers.ImageResponse(
                randomImageBase64 = Base64.encodeToString(jpeg, Base64.NO_WRAP),
                thumbHashImageBase64 = Base64.encodeToString(thumbJpeg, Base64.NO_WRAP),
                photoDate = formatDate(picture.lastModified, dateFormat),
                imageLocation = "",
                local = true
            )
        } finally {
            if (thumb !== scaled) thumb.recycle()
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }

    /** Small JPEG for the web page's grid. */
    fun thumbnail(name: String, maxSize: Int = 480): ByteArray? {
        val folder = folderProvider() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        folder.read(name)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSize)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = folder.read(name)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val scaled = scaleDown(bitmap, maxSize)
        return try {
            compress(scaled, 75)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }

    companion object {
        private fun sampleSize(width: Int, height: Int, maxSize: Int): Int {
            var sample = 1
            while (max(width, height) / sample > maxSize) sample *= 2
            return sample
        }

        private fun scaleDown(bitmap: Bitmap, maxSize: Int): Bitmap {
            val largest = max(bitmap.width, bitmap.height)
            if (largest <= maxSize || largest == 0) return bitmap
            val factor = maxSize.toFloat() / largest
            val width = (bitmap.width * factor).toInt().coerceAtLeast(1)
            val height = (bitmap.height * factor).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, width, height, true)
        }

        private fun compress(bitmap: Bitmap, quality: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            return out.toByteArray()
        }

        private fun formatDate(timestamp: Long, pattern: String?): String {
            if (timestamp <= 0) return ""
            return try {
                SimpleDateFormat(
                    pattern?.takeIf { it.isNotBlank() } ?: "yyyy-MM-dd",
                    Locale.getDefault()
                ).format(Date(timestamp))
            } catch (_: Exception) {
                ""
            }
        }

        /** Keeps a file name safe for SAF providers and the web page. */
        fun sanitizeFileName(name: String, mimeType: String? = null): String {
            val base = name
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
                .replace(Regex("[<>:\"|?*]"), "_")
                .trim()
                .trimStart('.')
                .trimEnd('.', ' ')
                .take(120)
            if (base.isBlank()) {
                return "picture_${System.currentTimeMillis()}${extensionFor(mimeType)}"
            }
            val hasExtension = base.substringAfterLast('.', "").isNotEmpty()
            return if (hasExtension) base else base + extensionFor(mimeType)
        }

        private fun extensionFor(mimeType: String?): String = when (mimeType?.lowercase(Locale.ROOT)) {
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "image/bmp" -> ".bmp"
            "image/heic", "image/heif" -> ".heic"
            "image/avif" -> ".avif"
            else -> ".jpg"
        }
    }
}

/** Switches and values shared by the slideshow, settings and web page. */
object LocalImageSettings {
    const val KEY_FOLDER = "localPicturesFolder"
    const val KEY_ENABLED = "localPicturesEnabled"
    const val KEY_MIX = "localPicturesMix"
    const val DEFAULT_MIX = 50

    fun isEnabled(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_ENABLED, true)

    fun mix(context: Context): Int =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getInt(KEY_MIX, DEFAULT_MIX).coerceIn(0, 100)

    fun folder(context: Context): String? =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_FOLDER, null)?.takeIf { it.isNotBlank() }

    fun setFolder(context: Context, uri: String?) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().apply {
            if (uri == null) remove(KEY_FOLDER) else putString(KEY_FOLDER, uri)
        }.apply()
    }

    /**
     * Whether this slide should come from local storage. [randomValue] is in
     * [0, 1) and is injectable so the decision can be tested.
     */
    fun shouldUseLocal(enabled: Boolean, mixPercent: Int, randomValue: Float): Boolean {
        if (!enabled) return false
        val mix = mixPercent.coerceIn(0, 100)
        if (mix <= 0) return false
        if (mix >= 100) return true
        return randomValue.coerceIn(0f, 0.999999f) * 100f < mix
    }
}

/** Entry point used by the frame and the screensaver. */
class LocalPictureSource(private val context: Context) {
    val store = LocalImageStore { PictureFolders.fromPreferences(context) }

    fun shouldTryLocal(): Boolean = LocalImageSettings.shouldUseLocal(
        enabled = LocalImageSettings.isEnabled(context),
        mixPercent = LocalImageSettings.mix(context),
        randomValue = Random.nextFloat()
    ) && LocalImageSettings.folder(context) != null

    fun next(maxSize: Int, order: String?, dateFormat: String?): Helpers.ImageResponse? =
        store.loadNext(maxSize, order, dateFormat)
}
