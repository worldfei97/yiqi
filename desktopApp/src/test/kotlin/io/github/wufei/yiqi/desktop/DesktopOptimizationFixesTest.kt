package io.github.wufei.yiqi.desktop

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopOptimizationFixesTest {

    private fun buildSyntheticExifJpeg(orientation: Int, bigEndian: Boolean): ByteArray {
        val tiff = ByteArrayOutputStream()
        fun writeU16(v: Int) {
            if (bigEndian) {
                tiff.write((v ushr 8) and 0xFF)
                tiff.write(v and 0xFF)
            } else {
                tiff.write(v and 0xFF)
                tiff.write((v ushr 8) and 0xFF)
            }
        }
        fun writeU32(v: Int) {
            if (bigEndian) {
                tiff.write((v ushr 24) and 0xFF)
                tiff.write((v ushr 16) and 0xFF)
                tiff.write((v ushr 8) and 0xFF)
                tiff.write(v and 0xFF)
            } else {
                tiff.write(v and 0xFF)
                tiff.write((v ushr 8) and 0xFF)
                tiff.write((v ushr 16) and 0xFF)
                tiff.write((v ushr 24) and 0xFF)
            }
        }
        // TIFF header
        if (bigEndian) {
            tiff.write('M'.code); tiff.write('M'.code)
        } else {
            tiff.write('I'.code); tiff.write('I'.code)
        }
        writeU16(42)
        writeU32(8) // IFD0 offset
        // IFD0: 1 entry -> Orientation (0x0112), SHORT (3), count=1, value=orientation
        writeU16(1)
        writeU16(0x0112)
        writeU16(3)
        writeU32(1)
        writeU16(orientation)
        writeU16(0) // padding
        writeU32(0) // next IFD

        val tiffBytes = tiff.toByteArray()
        val app1Payload = byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0) + tiffBytes
        val app1Len = app1Payload.size + 2
        val out = ByteArrayOutputStream()
        out.write(0xFF); out.write(0xD8) // SOI
        out.write(0xFF); out.write(0xE1) // APP1
        out.write((app1Len ushr 8) and 0xFF)
        out.write(app1Len and 0xFF)
        out.write(app1Payload)
        out.write(0xFF); out.write(0xD9) // EOI
        return out.toByteArray()
    }

    @Test
    fun exifOrientationParsesBigEndianAndLittleEndianJpegAndFallsBack() {
        for (o in listOf(1, 3, 6, 8)) {
            assertEquals(o, WindowsMedia.jpegExifOrientation(buildSyntheticExifJpeg(o, bigEndian = true)))
            assertEquals(o, WindowsMedia.jpegExifOrientation(buildSyntheticExifJpeg(o, bigEndian = false)))
        }
        assertEquals(1, WindowsMedia.jpegExifOrientation(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertEquals(1, WindowsMedia.jpegExifOrientation(byteArrayOf()))
    }

    @Test
    fun applyExifOrientationRotatesPortraitDimensionsAndPixels() {
        // 4x2 image with distinct RGB corners:
        // (0,0)=RED, (3,0)=GREEN, (0,1)=BLUE, (3,1)=YELLOW
        val src = BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB).apply {
            setRGB(0, 0, 0xFF0000)
            setRGB(3, 0, 0x00FF00)
            setRGB(0, 1, 0x0000FF)
            setRGB(3, 1, 0xFFFF00)
        }

        val rot180 = WindowsMedia.applyExifOrientation(src, 3)
        assertEquals(4, rot180.width)
        assertEquals(2, rot180.height)
        assertEquals(0xFFFF00, rot180.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0xFF0000, rot180.getRGB(3, 1) and 0xFFFFFF)

        val rot90Cw = WindowsMedia.applyExifOrientation(src, 6)
        assertEquals(2, rot90Cw.width)
        assertEquals(4, rot90Cw.height)
        // (0,0) -> (1,0), (3,0) -> (1,3), (0,1) -> (0,0), (3,1) -> (0,3)
        assertEquals(0x0000FF, rot90Cw.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0xFF0000, rot90Cw.getRGB(1, 0) and 0xFFFFFF)
        assertEquals(0xFFFF00, rot90Cw.getRGB(0, 3) and 0xFFFFFF)
        assertEquals(0x00FF00, rot90Cw.getRGB(1, 3) and 0xFFFFFF)

        val rot90Ccw = WindowsMedia.applyExifOrientation(src, 8)
        assertEquals(2, rot90Ccw.width)
        assertEquals(4, rot90Ccw.height)
        // (3,0) -> (0,0), (0,0) -> (0,3), (3,1) -> (1,0), (0,1) -> (1,3)
        assertEquals(0x00FF00, rot90Ccw.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0xFF0000, rot90Ccw.getRGB(0, 3) and 0xFFFFFF)
        assertEquals(0xFFFF00, rot90Ccw.getRGB(1, 0) and 0xFFFFFF)
        assertEquals(0x0000FF, rot90Ccw.getRGB(1, 3) and 0xFFFFFF)
    }

    @Test
    fun pcmLruCacheEnforcesByteBudgetAcrossMultipleEvictionsAndOverwrites() {
        val cache = PcmLruCache(maxEntries = 12, maxTotalBytes = 32L * 1024L)
        fun pcm(bytes: Int) = DecodedPcm(16000, 1, ByteArray(bytes), 100L)

        // Insert 10 x 3KB = 30KB
        for (i in 0 until 10) {
            cache.put("k$i", pcm(3 * 1024))
        }
        assertEquals(10, cache.entryCount())
        assertEquals(30L * 1024L, cache.totalBytes())

        // Inserting 16KB must evict MULTIPLE eldest entries to stay <= 32KB (5 x 3KB + 16KB = 31KB)
        cache.put("big", pcm(16 * 1024))
        assertTrue(cache.totalBytes() <= 32L * 1024L, "Expected totalBytes <= 32KB, got ${cache.totalBytes()}")
        assertEquals(31L * 1024L, cache.totalBytes())
        assertEquals(6, cache.entryCount())
        assertNotNull(cache.get("big"))
        assertNull(cache.get("k0"))
        assertNull(cache.get("k4"))
        assertNotNull(cache.get("k5"))

        // Overwrite existing key with a different size: totalBytes must stay exact (no drift)
        cache.put("k5", pcm(1 * 1024))
        assertEquals(29L * 1024L, cache.totalBytes())

        // Entry larger than maxTotalBytes is skipped without corrupting cache
        cache.put("too-big", pcm(40 * 1024))
        assertNull(cache.get("too-big"))
        assertEquals(29L * 1024L, cache.totalBytes())
    }

    @Test
    fun reminderQueuePreservesFifoWithoutOverwritingActive() {
        val q = ReminderQueue()
        val a1 = ReminderAlert(1L, 10L, "First", 1000L)
        val a2 = ReminderAlert(2L, 20L, "Second", 2000L)
        val a3 = ReminderAlert(3L, 30L, "Third", 3000L)

        q.enqueue(a1)
        q.enqueue(a2)
        q.enqueue(a3)
        assertEquals(3, q.pendingCount())

        // While another alert is active, nothing is polled
        assertNull(q.pollNextIfIdle(hasActive = true))
        assertEquals(3, q.pendingCount())

        // Once idle, polled in strict FIFO order
        assertEquals(a1, q.pollNextIfIdle(hasActive = false))
        assertEquals(a2, q.pollNextIfIdle(hasActive = false))
        assertEquals(1, q.pendingCount())

        q.clear()
        assertEquals(0, q.pendingCount())
        assertNull(q.pollNextIfIdle(hasActive = false))
    }
}
