package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ForensicSpatialEngineTest {
    @Test
    fun embedsAndExtractsRecipientIdFromFlattenedImage() {
        val source = texturedBitmap(256, 256)
        val marked = ForensicSpatialEngine.embed(source, "K7M4P9X2")
        try {
            val result = ForensicSpatialEngine.extract(marked)
            assertNotNull(result)
            assertEquals("K7M4P9X2", result!!.recipientId)
        } finally {
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun extractionProgressIsMonotonicAndCompletes() {
        val source = texturedBitmap(256, 256)
        val marked = ForensicSpatialEngine.embed(source, "P4Q5R6S7")
        val progress = mutableListOf<Int>()
        try {
            val result = ForensicSpatialEngine.extract(marked) { progress.add(it) }
            assertNotNull(result)
            assertEquals("P4Q5R6S7", result!!.recipientId)
            assertTrue(progress.isNotEmpty())
            assertEquals(100, progress.last())
            assertTrue(progress.zipWithNext().all { (before, after) -> before <= after })
        } finally {
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun alignedExtractionReadsFreshlyEmbeddedImage() {
        val source = texturedBitmap(512, 512)
        val marked = ForensicSpatialEngine.embed(source, "R4S5T6U7")
        try {
            val result = ForensicSpatialEngine.extractAligned(marked)
            assertNotNull(result)
            assertEquals("R4S5T6U7", result!!.recipientId)
        } finally {
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun scaledGridAlignedTileIsCheckedBeforeArbitraryOffsetFallback() {
        val source = texturedBitmap(256, 256)
        val marked = ForensicSpatialEngine.embed(source, "H7J8K9L2")
        val resized = Bitmap.createScaledBitmap(marked, 307, 307, true)
        try {
            val result = ForensicSpatialEngine.extract(resized)
            assertNotNull(result)
            assertEquals("H7J8K9L2", result!!.recipientId)
        } finally {
            resized.recycle()
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun anIntactCroppedSpatialCellRemainsReadable() {
        val source = texturedBitmap(512, 512)
        val marked = ForensicSpatialEngine.embed(source, "A1B2C3D4")
        val crop = Bitmap.createBitmap(marked, 256, 256, 256, 256)
        try {
            val result = ForensicSpatialEngine.extract(crop)
            assertNotNull(result)
            assertEquals("A1B2C3D4", result!!.recipientId)
        } finally {
            crop.recycle()
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun findsTileWhenScreenshotCropHasAnUnalignedOffset() {
        val source = texturedBitmap(512, 512)
        val marked = ForensicSpatialEngine.embed(source, "C3D4E5F6")
        // The lower-right tile begins at (256,256); this crop places it at (62,62),
        // deliberately off the old 16px scan grid while retaining the full tile.
        val crop = Bitmap.createBitmap(marked, 194, 194, 318, 318)
        try {
            val result = ForensicSpatialEngine.extract(crop)
            assertNotNull(result)
            assertEquals("C3D4E5F6", result!!.recipientId)
        } finally {
            crop.recycle()
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun resizedSpatialCellAtOnePointTwoScaleIsReadable() {
        val source = texturedBitmap(256, 256)
        val marked = ForensicSpatialEngine.embed(source, "ZZZZZZZZ")
        val resized = Bitmap.createScaledBitmap(marked, 307, 307, true)
        try {
            val result = ForensicSpatialEngine.extract(resized)
            assertNotNull(result)
            assertEquals("ZZZZZZZZ", result!!.recipientId)
        } finally {
            resized.recycle()
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun jpegReencodingAtHighQualityRetainsRecipientId() {
        val source = texturedBitmap(256, 256)
        val marked = ForensicSpatialEngine.embed(source, "M4N5P6Q7")
        val bytes = ByteArrayOutputStream()
        marked.compress(Bitmap.CompressFormat.JPEG, 98, bytes)
        val decoded = BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size())
        try {
            val result = ForensicSpatialEngine.extract(decoded)
            assertNotNull(result)
            assertEquals("M4N5P6Q7", result!!.recipientId)
        } finally {
            decoded.recycle()
            marked.recycle()
            source.recycle()
        }
    }

    @Test
    fun contentSelectionLeavesFlatTilesUnmodified() {
        val source = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888)
        source.eraseColor(android.graphics.Color.WHITE)
        val textured = texturedBitmap(256, 256)
        Canvas(source).drawBitmap(textured, 256f, 0f, null)
        val marked = ForensicSpatialEngine.embed(source, "B2C3D4E5")
        try {
            assertEquals(
                source.getPixel(100, 100),
                marked.getPixel(100, 100)
            )
            val result = ForensicSpatialEngine.extract(marked)
            assertNotNull(result)
            assertEquals("B2C3D4E5", result!!.recipientId)
        } finally {
            marked.recycle()
            textured.recycle()
            source.recycle()
        }
    }

    @Test
    fun unmarkedImageDoesNotProduceRecipientMatch() {
        val source = texturedBitmap(256, 256)
        try {
            assertNull(ForensicSpatialEngine.extract(source))
        } finally {
            source.recycle()
        }
    }

    private fun texturedBitmap(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val value = 90 + ((x * 3 + y * 5 + (x * y) % 13) % 70)
                bitmap.setPixel(x, y, android.graphics.Color.rgb(value, value, value))
            }
        }
        return bitmap
    }
}
