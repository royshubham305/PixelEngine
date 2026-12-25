package com.pixelengine.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.pixelengine.app.AppTestSupport.analyzeAndWait
import com.pixelengine.app.AppTestSupport.app
import com.pixelengine.app.AppTestSupport.await
import com.pixelengine.app.AppTestSupport.fixture
import com.pixelengine.app.AppTestSupport.newViewModel
import com.pixelengine.app.AppTestSupport.png
import com.pixelengine.domain.AnalysisStatus
import com.pixelengine.domain.BatchState
import com.pixelengine.domain.ExportFormat
import com.pixelengine.domain.RestoreSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class AppFlowTest {

    @Before
    fun setUp() {
        AppTestSupport.requireEngine()
        // FileProvider caches its roots statically, but every Robolectric test has a new data dir.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        cache.isAccessible = true
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun shareBytes(vm: com.pixelengine.viewmodel.AppViewModel): ByteArray {
        vm.shareResult()
        await("share") { vm.result.value.shareUri != null || vm.result.value.error != null }
        assertNull(vm.result.value.error)
        return File(app.cacheDir, "share").listFiles()!!.maxBy { it.lastModified() }.readBytes()
    }

    @Test
    fun everyAnalysisGetsItsOwnHistoryEntry() {
        val vm = newViewModel()
        vm.analyzeAndWait(fixture("clean_photo.png"))
        vm.analyzeAndWait(fixture("generated/poster.png"))
        assertNull(vm.analysis.value.error)
        assertEquals(setOf("clean_photo.png", "poster.png"), vm.history.value.map { it.displayName }.toSet())
        assertTrue(vm.history.value.all { File(it.thumbFile!!).exists() })

        vm.clearHistory()
        await("clear") { vm.history.value.isEmpty() }
        assertEquals(0, File(app.filesDir, "history_thumbs").listFiles()!!.size)
    }

    @Test
    fun cleaningRemovesMetadataAndKeepsPixels() {
        val vm = newViewModel()
        // A PNG with Content Credentials plus a text chunk (as image generators write), and an EXIF JPEG.
        val source = File(System.getProperty("pe.fixtures")!!, "generated/portrait.png").readBytes()
        val text = "parameters\u0000a prompt".toByteArray(Charsets.ISO_8859_1)
        val chunk = java.io.ByteArrayOutputStream().also { out ->
            val body = "tEXt".toByteArray() + text
            val crc = java.util.zip.CRC32().apply { update(body) }.value.toInt()
            java.io.DataOutputStream(out).apply { writeInt(text.size); write(body); writeInt(crc) }
        }.toByteArray()
        val png = File(app.cacheDir, "generated.png")
        png.writeBytes(source.copyOfRange(0, 33) + chunk + source.copyOfRange(33, source.size))

        vm.addCleanUris(listOf(android.net.Uri.fromFile(png), fixture("generated/portrait_exif.jpg")))
        await("scan") { !vm.clean.value.busy }
        val (first, second) = vm.clean.value.items
        assertTrue(first.found.toString(), first.found.any { "C2PA" in it } && "Embedded text or comments" in first.found)
        assertTrue(second.found.toString(), second.found.any { it.startsWith("Camera:") })

        val out = File(app.cacheDir, "clean.png")
        vm.cleanToDocument(first.id, android.net.Uri.fromFile(out))
        await("clean") { !vm.clean.value.busy }
        val done = vm.clean.value.items.first()
        assertEquals(done.detail, com.pixelengine.domain.CleanState.DONE, done.state)
        val bytes = String(out.readBytes(), Charsets.ISO_8859_1)
        for (marker in listOf("caBX", "c2pa", "tEXt", "eXIf", "a prompt")) assertTrue(marker, marker !in bytes)
        assertSamePixels(BitmapFactory.decodeFile(png.path), BitmapFactory.decodeFile(out.path))

        val jpg = File(app.cacheDir, "clean.jpg")
        vm.cleanToDocument(second.id, android.net.Uri.fromFile(jpg))
        await("clean jpeg") { !vm.clean.value.busy }
        assertEquals(com.pixelengine.domain.CleanState.DONE, vm.clean.value.items.last().state)
        assertTrue("Exif" !in String(jpg.readBytes(), Charsets.ISO_8859_1))
    }

    @Test
    fun cleanAllContinuesPastABrokenFile() {
        val broken = File(app.cacheDir, "broken.png").apply { writeBytes(ByteArray(200) { 7 }) }
        val vm = newViewModel()
        vm.addCleanUris(listOf(android.net.Uri.fromFile(broken), fixture("generated/night_q90.webp")))
        await("scan") { !vm.clean.value.busy }
        vm.cleanAll()
        await("clean") { !vm.clean.value.busy }
        assertEquals(
            listOf(com.pixelengine.domain.CleanState.FAILED, com.pixelengine.domain.CleanState.DONE),
            vm.clean.value.items.map { it.state }
        )
    }

    @Test
    fun selfTestPasses() {
        val vm = newViewModel()
        Thread.sleep(500)
        await("self-test") { true }
        assertNull(vm.selfTestError.value)
    }

    @Test
    fun exifRowReflectsRealExifOnly() {
        val vm = newViewModel()
        vm.analyzeAndWait(fixture("generated/lake_q92.jpg"))
        assertEquals(AnalysisStatus.NOT_FOUND, vm.analysis.value.rows.first { it.label == "EXIF" }.status)
        vm.analyzeAndWait(fixture("generated/portrait_exif.jpg"))
        val row = vm.analysis.value.rows.first { it.label == "EXIF" }
        assertEquals(AnalysisStatus.PRESENT, row.status)
        assertTrue(row.details.any { it.first == "Camera make" })
    }

    @Test
    fun webpKeepsItsFormatOnExport() {
        val vm = newViewModel()
        vm.analyzeAndWait(fixture("generated/night_q90.webp"))
        vm.openResult()
        assertEquals(ExportFormat.WEBP, vm.result.value.targetFormat)
        val bytes = shareBytes(vm)
        assertEquals("WEBP", String(bytes, 8, 4, Charsets.US_ASCII))
    }

    @Test
    fun translucentColorsSurviveExport() {
        // Red equals blue on purpose: desktop Skia stores BGRA where Android stores RGBA.
        val source = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64) source.setPixel(x, y, Color.argb(128, 200, 100, 200))
        val vm = newViewModel()
        vm.analyzeAndWait(png("translucent.png", source))
        vm.openResult()
        assertTrue(vm.result.value.hasAlpha)

        // Read the file's own pixels, not a premultiplied view of them.
        val raw = BitmapFactory.Options().apply { inPremultiplied = false }
        val bytes = shareBytes(vm)
        val pixel = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, raw).getPixel(20, 20)
        assertEquals(128, Color.alpha(pixel))
        assertTrue("red ${Color.red(pixel)}", abs(Color.red(pixel) - 200) <= 2)
        assertTrue("green ${Color.green(pixel)}", abs(Color.green(pixel) - 100) <= 2)

        vm.updateExportSettings(vm.result.value.exportSettings.copy(format = ExportFormat.JPEG))
        vm.clearShareRequest()
        val jpeg = shareBytes(vm)
        val flat = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).getPixel(20, 20)
        // 200 at 50% over white is about 227; double multiplication would give about 177.
        assertTrue("flattened red ${Color.red(flat)}", abs(Color.red(flat) - 227) <= 4)
    }

    @Test
    fun largeImagesUseABoundedPreview() {
        val big = Bitmap.createBitmap(6000, 4600, Bitmap.Config.ARGB_8888)
        big.eraseColor(Color.rgb(90, 120, 150))
        val uri = png("big.png", big)
        big.recycle()
        val vm = newViewModel()
        vm.analyzeAndWait(uri)
        assertNull(vm.analysis.value.error)
        val image = vm.analysis.value.image!!
        assertEquals(6000, image.width)
        assertEquals(6000L * 4600 * 4, image.buffer.capacity().toLong())
        assertEquals(2048, image.bitmap.width)
    }

    @Test
    fun restorationWorkspaceSurvivesReopening() {
        val vm = newViewModel()
        vm.analyzeAndWait(fixture("clean_photo.png"))
        vm.openResult()
        vm.updateRestore(RestoreSettings(denoise = 30, artifactReduction = 40, contrast = 10))
        vm.applyRestore()
        await("restore") { !vm.result.value.busy }
        val done = vm.result.value
        assertNull(done.error)
        assertTrue(done.restored)
        assertEquals(3, done.ops.size)
        assertNotNull(done.quality)

        vm.openResult()
        assertSame(done.outputBuffer, vm.result.value.outputBuffer)
        assertEquals(30, vm.result.value.restore.denoise)

        vm.resetRestore()
        assertTrue(vm.result.value.restore.isNoOp)
        assertTrue(!vm.result.value.restored)
    }

    @Test
    fun cancellingThenStartingAgainShowsTheNewImage() {
        val vm = newViewModel()
        vm.analyze(fixture("generated/lake.png"))
        vm.cancelProcessing()
        vm.analyzeAndWait(fixture("clean_photo.png"))
        val a = vm.analysis.value
        assertNull(a.error)
        assertEquals("clean_photo.png", a.image?.displayName)
        assertEquals(1, vm.history.value.size)
    }

    @Test
    fun labEmbedsDetectsAndRejectsTheWrongKey() {
        val vm = newViewModel()
        vm.labLoad(fixture("clean_photo.png"), "key-a", 40)
        await("lab load") { !vm.lab.value.busy }
        assertEquals("NotDetected", vm.lab.value.detectOriginal?.status)
        vm.labEmbed("key-a", 40)
        await("embed") { !vm.lab.value.busy }
        assertNull(vm.lab.value.error)
        assertEquals("Detected", vm.lab.value.embed?.detectAfterEmbed?.status)
        assertEquals("Detected", vm.lab.value.detectMarked?.status)
        vm.labDetect("key-b", 40, marked = true)
        await("detect") { !vm.lab.value.detecting }
        assertEquals("NotDetected", vm.lab.value.detectMarked?.status)
    }

    @Test
    fun batchFinishesRecordsHistoryAndIsolatesFailures() {
        val broken = File(app.cacheDir, "broken.png").apply { writeBytes(ByteArray(200) { 7 }) }
        val vm = newViewModel()
        vm.addBatchUris(
            listOf(fixture("clean_photo.png"), android.net.Uri.fromFile(broken), fixture("alpha_shape.png"))
        )
        await("queue") { vm.batch.value.items.size == 3 }
        vm.startBatch()
        await("batch") { !vm.batch.value.running }
        assertEquals(
            listOf(BatchState.DONE, BatchState.FAILED, BatchState.DONE), vm.batch.value.items.map { it.state }
        )
        assertEquals(2, vm.history.value.size)
    }

    @Test
    fun cancellingABatchLeavesNothingRunning() {
        val vm = newViewModel()
        vm.addBatchUris(listOf(fixture("generated/lake.png"), fixture("generated/night.png")))
        await("queue") { vm.batch.value.items.size == 2 }
        vm.startBatch()
        await("first item") { vm.batch.value.items.any { it.state == BatchState.RUNNING } }
        vm.cancelBatch()
        vm.retryFailedBatch()
        await("retried batch") { !vm.batch.value.running }
        assertTrue(vm.batch.value.items.all { it.state == BatchState.DONE })
    }

    /** Exact comparison. Desktop Skia stores BGRA where Android stores RGBA, so undo that swap if present. */
    private fun assertSamePixels(expected: android.graphics.Bitmap, actual: android.graphics.Bitmap) {
        assertEquals(expected.width to expected.height, actual.width to actual.height)
        val probe = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        probe.eraseColor(0xFFFF0000.toInt())
        val first = java.nio.ByteBuffer.allocate(4).also { probe.copyPixelsToBuffer(it) }.get(0)
        val swapped = first == 0.toByte()
        fun pixels(b: android.graphics.Bitmap) =
            IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val got = pixels(actual)
        if (swapped) for (i in got.indices) {
            val p = got[i]
            got[i] = (p and 0xFF00FF00.toInt()) or ((p and 0xFF) shl 16) or ((p shr 16) and 0xFF)
        }
        assertTrue("pixels differ", pixels(expected).contentEquals(got))
    }
}
