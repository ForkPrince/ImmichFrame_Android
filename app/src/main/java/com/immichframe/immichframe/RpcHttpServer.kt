package com.immichframe.immichframe

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.preference.PreferenceManager
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale

/**
 * Tiny HTTP control server for the frame (port 53287). It answers the
 * remote-control commands used by Home Assistant and serves the local
 * pictures management page at "/".
 */
class RpcHttpServer(
    private val context: Context,
    private val localPictures: LocalPictureSource,
    private val onFrameActiveCommand: (Boolean) -> Unit,
    private val onNextCommand: () -> Unit,
    private val onPreviousCommand: () -> Unit,
    private val onPauseCommand: () -> Unit,
    private val onSettingsCommand: () -> Unit,
    private val onBrightnessCommand: (Float) -> Unit,
) : NanoHTTPD(53287) {

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/" -> if (session.method == Method.GET) {
                localPage(session)
            } else {
                methodNotAllowed()
            }
            "/local/thumb" -> localThumbnail(session)
            "/local/full" -> localFull(session)
            "/local/upload" -> localUpload(session)
            "/local/delete" -> localDelete(session)
            "/local/clear" -> localClear(session)
            "/local/settings" -> localSettings(session)

            // "/dim" and "/undim" are kept as aliases for backwards compatibility
            "/off", "/dim" -> {
                onFrameActiveCommand(false)
                newFixedLengthResponse("Frame off")
            }
            "/on", "/undim" -> {
                onFrameActiveCommand(true)
                newFixedLengthResponse("Frame on")
            }
            "/next" -> {
                onNextCommand()
                newFixedLengthResponse("Next")
            }
            "/previous" -> {
                onPreviousCommand()
                newFixedLengthResponse("Previous")
            }
            "/pause" -> {
                onPauseCommand()
                newFixedLengthResponse("Pause")
            }
            "/settings" -> {
                onSettingsCommand()
                newFixedLengthResponse("Settings")
            }
            "/brightness" -> {
                val brightness = session.parameters["value"]?.firstOrNull()?.toFloatOrNull()
                if (brightness != null && brightness >= -1 && brightness <= 1) {
                    onBrightnessCommand(brightness)
                    newFixedLengthResponse("Brightness set to $brightness")
                } else {
                    newFixedLengthResponse("Brightness parameter missing or invalid (should be a value between 0.00 and 1.00, or -1.00 for system default)")
                }
            }
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Unknown command")
        }
    }

    // --- Local pictures page ----------------------------------------------

    private fun localPage(session: IHTTPSession): Response {
        val notice = session.parameters["notice"]?.firstOrNull()
        val html = LocalPicturesWebUi.render(context, localPictures.store, notice)
        return newFixedLengthResponse(Response.Status.OK, "text/html", html)
    }

    private fun localThumbnail(session: IHTTPSession): Response {
        if (session.method != Method.GET) return methodNotAllowed()
        val name = session.parameters["name"]?.firstOrNull()
            ?: return badRequest("Missing picture name")
        val bytes = localPictures.store.thumbnail(name)
            ?: return notFound("Picture not found")
        return newFixedLengthResponse(
            Response.Status.OK,
            "image/jpeg",
            ByteArrayInputStream(bytes),
            bytes.size.toLong()
        )
    }

    private fun localFull(session: IHTTPSession): Response {
        if (session.method != Method.GET) return methodNotAllowed()
        val name = session.parameters["name"]?.firstOrNull()
            ?: return badRequest("Missing picture name")
        val stream = localPictures.store.open(name)
            ?: return notFound("Picture not found")
        return newChunkedResponse(
            Response.Status.OK,
            localPictures.store.mimeTypeOf(name),
            stream
        )
    }

    private fun localUpload(session: IHTTPSession): Response {
        if (session.method != Method.POST) return methodNotAllowed()
        val files = HashMap<String, String>()
        parseBody(session, files)?.let { return it }

        val uploads = files.entries
            .filter { it.key == "file" || it.key.matches(Regex("file\\d+")) }
            .sortedBy { entry ->
                if (entry.key == "file") 1 else entry.key.removePrefix("file").toIntOrNull() ?: Int.MAX_VALUE
            }
        if (uploads.isEmpty()) return badRequest("No file received")

        val originalNames = session.parameters["file"].orEmpty()
        var savedAny = false
        uploads.forEachIndexed { index, entry ->
            val temp = File(entry.value)
            try {
                val originalName = originalNames.getOrNull(index) ?: temp.name
                if (!isImageFile(temp)) return@forEachIndexed
                temp.inputStream().use { input ->
                    if (localPictures.store.save(originalName, mimeTypeFor(originalName), input) != null) {
                        savedAny = true
                    }
                }
            } finally {
                temp.delete()
            }
        }
        return if (savedAny) {
            redirect("/")
        } else {
            badRequest("Only image files can be uploaded, and the folder must be writable")
        }
    }

    private fun localDelete(session: IHTTPSession): Response {
        if (session.method != Method.POST) return methodNotAllowed()
        val files = HashMap<String, String>()
        parseBody(session, files)?.let { return it }
        val name = session.parameters["name"]?.firstOrNull()
            ?: return badRequest("Missing picture name")
        return if (localPictures.store.delete(name)) {
            redirect("/")
        } else {
            redirect("/?notice=Could+not+delete+the+picture")
        }
    }

    private fun localClear(session: IHTTPSession): Response {
        if (session.method != Method.POST) return methodNotAllowed()
        val files = HashMap<String, String>()
        parseBody(session, files)?.let { return it }
        localPictures.store.clear()
        return redirect("/")
    }

    private fun localSettings(session: IHTTPSession): Response {
        if (session.method != Method.POST) return methodNotAllowed()
        val files = HashMap<String, String>()
        parseBody(session, files)?.let { return it }

        val mix = session.parameters["mix"]?.firstOrNull()?.toIntOrNull()?.coerceIn(0, 100)
        val enabled = session.parameters["enabled"]?.contains("1") == true
        PreferenceManager.getDefaultSharedPreferences(context).edit().apply {
            if (mix != null) putInt(LocalImageSettings.KEY_MIX, mix)
            putBoolean(LocalImageSettings.KEY_ENABLED, enabled)
        }.apply()
        return redirect("/")
    }

    private fun parseBody(session: IHTTPSession, files: MutableMap<String, String>): Response? =
        try {
            session.parseBody(files)
            null
        } catch (e: Exception) {
            Log.w("RpcHttpServer", "Failed to read request: ${e.message}")
            badRequest("Could not read the request")
        }

    private fun isImageFile(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private fun mimeTypeFor(name: String): String =
        when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heic"
            "avif" -> "image/avif"
            else -> "image/jpeg"
        }

    private fun redirect(location: String): Response =
        newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, MIME_PLAINTEXT, "").apply {
            addHeader("Location", location)
        }

    private fun badRequest(message: String): Response =
        newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, message)

    private fun notFound(message: String): Response =
        newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, message)

    private fun methodNotAllowed(): Response =
        newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed")
}
