package com.immichframe.immichframe

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class LocalPicturesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class TempPictureFolder(val dir: File) : PictureFolder {
        override val displayName = "Test folder"

        override fun list(): List<LocalPicture> = dir.listFiles().orEmpty()
            .filter { it.isFile }
            .map { LocalPicture(it.name, it.length(), it.lastModified(), null) }
            .sortedBy { it.name }

        override fun read(name: String): InputStream? =
            File(dir, name).takeIf { it.isFile }?.inputStream()

        override fun write(name: String, mimeType: String): OutputStream? =
            File(dir, name).outputStream()

        override fun delete(name: String): Boolean = File(dir, name).delete()
    }

    private fun newFolder(): TempPictureFolder = TempPictureFolder(tempFolder.newFolder())

    // --- Mixing ------------------------------------------------------------

    @Test
    fun shouldUseLocal_respectsEnabledAndShare() {
        assertFalse(LocalImageSettings.shouldUseLocal(false, 100, 0f))
        assertFalse(LocalImageSettings.shouldUseLocal(true, 0, 0f))
        assertTrue(LocalImageSettings.shouldUseLocal(true, 100, 0.999f))
    }

    @Test
    fun shouldUseLocal_usesPercentageForMiddleValues() {
        assertTrue(LocalImageSettings.shouldUseLocal(true, 50, 0.49f))
        assertFalse(LocalImageSettings.shouldUseLocal(true, 50, 0.5f))
        assertFalse(LocalImageSettings.shouldUseLocal(true, 25, 0.25f))
        assertTrue(LocalImageSettings.shouldUseLocal(true, 25, 0.24f))
    }

    @Test
    fun shouldUseLocal_clampsOutOfRangeValues() {
        assertFalse(LocalImageSettings.shouldUseLocal(true, -10, 0f))
        assertTrue(LocalImageSettings.shouldUseLocal(true, 150, 0.99f))
        assertTrue(LocalImageSettings.shouldUseLocal(true, 50, -1f)) // clamped to 0
        assertFalse(LocalImageSettings.shouldUseLocal(true, 50, 1.5f)) // clamped below 100%
    }

    // --- Uploaded names ----------------------------------------------------

    @Test
    fun sanitizeFileName_stripsPathsAndBadCharacters() {
        assertEquals("photo.jpg", LocalImageStore.sanitizeFileName("/sdcard/DCIM/photo.jpg"))
        assertEquals("a_b_c_.png", LocalImageStore.sanitizeFileName("a:b|c?.png"))
        assertEquals("win.jpg", LocalImageStore.sanitizeFileName("C:\\pictures\\win.jpg"))
    }

    @Test
    fun sanitizeFileName_addsExtensionFromMimeType() {
        assertEquals("holiday.png", LocalImageStore.sanitizeFileName("holiday", "image/png"))
        assertEquals("shot.webp", LocalImageStore.sanitizeFileName("shot", "image/webp"))
        assertEquals("plain.jpg", LocalImageStore.sanitizeFileName("plain", null))
    }

    @Test
    fun sanitizeFileName_neverReturnsHiddenOrBlankNames() {
        val dot = LocalImageStore.sanitizeFileName(".")
        assertTrue(dot.startsWith("picture_"))
        assertTrue(dot.endsWith(".jpg"))

        val fallback = LocalImageStore.sanitizeFileName("...", "image/png")
        assertTrue(fallback.startsWith("picture_"))
        assertTrue(fallback.endsWith(".png"))
        assertFalse(fallback.startsWith("."))
    }

    @Test
    fun sanitizeFileName_truncatesLongNames() {
        val name = "a".repeat(400) + ".jpg"
        assertTrue(LocalImageStore.sanitizeFileName(name).length <= 125)
    }

    // --- Store over a plain folder ----------------------------------------

    @Test
    fun listAndStats_readTheFolder() {
        val folder = newFolder()
        File(folder.dir, "a.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(folder.dir, "b.png").writeBytes(byteArrayOf(4, 5))
        val store = LocalImageStore { folder }

        assertEquals(listOf("a.jpg", "b.png"), store.list().map { it.name })
        val stats = store.stats()
        assertEquals(2, stats.count)
        assertEquals(5, stats.bytes)
        assertTrue(store.hasPictures())
    }

    @Test
    fun save_writesThroughTheFolder() {
        val folder = newFolder()
        val store = LocalImageStore { folder }

        val saved = store.save("my holiday.png", "image/png", byteArrayOf(1, 2, 3).inputStream())

        assertEquals("my holiday.png", saved)
        assertTrue(File(folder.dir, "my holiday.png").exists())
    }

    @Test
    fun save_returnsNullWithoutFolder() {
        assertNull(LocalImageStore { null }.save("a.jpg", "image/jpeg", byteArrayOf(1).inputStream()))
    }

    @Test
    fun deleteAndClear_emptyTheFolder() {
        val folder = newFolder()
        File(folder.dir, "a.jpg").writeBytes(byteArrayOf(1))
        File(folder.dir, "b.jpg").writeBytes(byteArrayOf(2))
        val store = LocalImageStore { folder }

        assertTrue(store.delete("a.jpg"))
        assertFalse(File(folder.dir, "a.jpg").exists())
        assertEquals(1, store.clear())
        assertEquals(0, store.stats().count)
        assertFalse(store.hasPictures())
    }

    @Test
    fun emptyAndMissingFoldersAreHarmless() {
        val store = LocalImageStore { null }
        assertTrue(store.list().isEmpty())
        assertEquals(0, store.stats().count)
        assertFalse(store.hasPictures())
        assertEquals(0, store.clear())
        assertNull(store.loadNext(1000, null, null))
        assertNull(store.thumbnail("a.jpg"))
    }

    // --- Plain filesystem folder (no system file picker) -------------------

    @Test
    fun fileFolder_listsReadsWritesAndDeletes() {
        val dir = tempFolder.newFolder()
        File(dir, "a.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "notes.txt").writeText("not a picture")
        val folder = FilePictureFolder(dir)

        assertEquals(listOf("a.jpg"), folder.list().map { it.name })
        assertEquals("image/jpeg", folder.list().first().mimeType)
        folder.read("a.jpg")!!.use {
            assertArrayEquals(byteArrayOf(1, 2, 3), it.readBytes())
        }

        folder.write("b.png", "image/png")!!.use { it.write(byteArrayOf(9)) }
        assertTrue(File(dir, "b.png").exists())
        assertTrue(folder.delete("b.png"))
        assertFalse(File(dir, "b.png").exists())
    }

    @Test
    fun fileFolder_storeDecodesThePickedDirectory() {
        val dir = tempFolder.newFolder()
        val store = LocalImageStore { FilePictureFolder(dir) }

        store.save("holiday.png", "image/png", byteArrayOf(1, 2).inputStream())

        assertEquals(listOf("holiday.png"), store.list().map { it.name })
        assertEquals(2, store.stats().bytes)
    }
}
