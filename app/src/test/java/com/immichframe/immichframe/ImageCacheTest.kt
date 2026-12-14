package com.immichframe.immichframe

import android.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newDir(): File = tempFolder.newFolder()

    @Test
    fun saveJpeg_roundTripsMetadata() {
        val dir = newDir()
        val cache = ImageCache(dir)
        assertFalse(cache.hasEntries())

        cache.saveJpeg(byteArrayOf(1, 2, 3), "thumb", "01.01.2020", "Berlin, Germany")

        assertTrue(cache.hasEntries())
        val cached = cache.loadRandom()
        assertNotNull(cached)
        assertEquals("thumb", cached!!.response.thumbHashImageBase64)
        assertEquals("01.01.2020", cached.response.photoDate)
        assertEquals("Berlin, Germany", cached.response.imageLocation)
        assertTrue(cached.response.cached)
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            Base64.decode(cached.response.randomImageBase64, Base64.NO_WRAP)
        )
    }

    @Test
    fun saveJpeg_trimsToMaxEntries() {
        val dir = newDir()
        val cache = ImageCache(dir, maxEntries = 3)
        repeat(5) { i ->
            cache.saveJpeg(byteArrayOf(i.toByte()), "thumb$i", "date$i", "loc$i")
        }
        assertEquals(3, dir.listFiles()!!.size)
    }

    @Test
    fun saveJpeg_deduplicatesSamePicture() {
        val dir = newDir()
        val cache = ImageCache(dir)
        cache.saveJpeg(byteArrayOf(9, 9, 9), "thumb", "date", "loc")
        cache.saveJpeg(byteArrayOf(9, 9, 9), "thumb", "date", "loc")
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun loadRandom_excludesGivenFile() {
        val dir = newDir()
        val cache = ImageCache(dir)
        cache.saveJpeg(byteArrayOf(1), "a", "", "")
        cache.saveJpeg(byteArrayOf(2), "b", "", "")

        val first = cache.loadRandom()!!
        val second = cache.loadRandom(listOf(first.fileName))!!
        assertNotEquals(first.fileName, second.fileName)
    }

    @Test
    fun loadRandom_dropsCorruptEntry() {
        val dir = newDir()
        val corrupt = File(dir, "1_corrupt.json").apply { writeText("not json") }
        assertNull(ImageCache(dir).loadRandom())
        assertFalse(corrupt.exists())
    }

    @Test
    fun loadRandom_dropsEntryWithMissingFields() {
        val dir = newDir()
        val incomplete = File(dir, "2_incomplete.json").apply { writeText("""{"photoDate":"x"}""") }
        assertNull(ImageCache(dir).loadRandom())
        assertFalse(incomplete.exists())
    }

    @Test
    fun saveJpeg_createsMissingDirectory() {
        val dir = File(tempFolder.root, "nested/cache")
        ImageCache(dir).saveJpeg(byteArrayOf(1), "", "", "")
        assertTrue(dir.listFiles()!!.isNotEmpty())
    }
}
