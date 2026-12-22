package com.immichframe.immichframe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalPicturesWebUiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeFolder(private val pictures: List<LocalPicture>) : PictureFolder {
        override val displayName = "Camera"

        override fun list(): List<LocalPicture> = pictures

        override fun read(name: String): InputStream? = null

        override fun write(name: String, mimeType: String): OutputStream? = null

        override fun delete(name: String): Boolean = false
    }

    @Test
    fun render_listsPicturesAndEscapesNames() {
        val store = LocalImageStore {
            FakeFolder(listOf(LocalPicture("<script>.jpg", 2048, 0, "image/jpeg")))
        }
        val html = LocalPicturesWebUi.render(RuntimeEnvironment.getApplication(), store, null)

        assertTrue(html.contains("&lt;script&gt;.jpg"))
        assertFalse(html.contains("<script>.jpg"))
        assertTrue(html.contains("/local/thumb?name=%3Cscript%3E.jpg"))
        assertTrue(html.contains("Camera"))
        assertTrue(html.contains("1 pictures"))
        assertTrue(html.contains("Upload"))
    }

    @Test
    fun render_withoutFolder_showsInstructions() {
        val html = LocalPicturesWebUi.render(
            RuntimeEnvironment.getApplication(),
            LocalImageStore { null },
            null
        )

        assertTrue(html.contains("NO FOLDER SELECTED"))
        assertTrue(html.contains("Browse Device Folders"))
        assertFalse(html.contains("Delete all"))
    }

    @Test
    fun render_showsNotice() {
        val html = LocalPicturesWebUi.render(
            RuntimeEnvironment.getApplication(),
            LocalImageStore { null },
            "Could not delete <the> picture"
        )

        assertTrue(html.contains("Could not delete &lt;the&gt; picture"))
    }
}
