package com.pixelengine.domain

import com.pixelengine.repository.AppSettings
import com.pixelengine.repository.previewSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {

    @Test
    fun restoreSettings_isNoOpOnlyWhenEverythingIsZero() {
        assertTrue(RestoreSettings().isNoOp)
        assertFalse(RestoreSettings(denoise = 1).isNoOp)
        assertFalse(RestoreSettings(contrast = -1).isNoOp)
    }

    @Test
    fun restoreSettings_jsonContainsEveryField() {
        val json = RestoreSettings(denoise = 35, sharpen = 15, contrast = 5, saturation = 5, artifactReduction = 15).toJson()
        assertEquals(
            """{"denoise":35,"sharpen":15,"contrast":5,"saturation":5,"artifactReduction":15}""",
            json
        )
    }

    @Test
    fun memoryBudgetMapsToPixelCeiling() {
        assertEquals(16_777_216L, AppSettings(memoryBudgetMb = 128).maxPixels)
        assertEquals(50_331_648L, AppSettings(memoryBudgetMb = 384).maxPixels)
        assertEquals(64_000_000L, AppSettings(memoryBudgetMb = 2048).maxPixels)
    }

    @Test
    fun exportFormatsExposeMimeAndExtension() {
        assertEquals("image/jpeg", ExportFormat.JPEG.mime)
        assertEquals("jpg", ExportFormat.JPEG.extension)
        assertEquals("image/webp", ExportFormat.WEBP.mime)
        assertFalse(ExportFormat.WEBP.nativeEncodable)
        assertTrue(ExportFormat.PNG.nativeEncodable)
    }

    @Test
    fun exportSettingsDefaultToKeepingSourceFormat() {
        val settings = ExportSettings()
        assertEquals(ExportFormat.KEEP, settings.format)
        assertEquals(95, settings.jpegQuality)
    }

    @Test
    fun keepSourceFormatResolvesDetectedContainerNames() {
        // The engine reports "WebP", not "WEBP"; a case-sensitive match exported PNG instead.
        assertEquals(ExportFormat.WEBP, resolveExportFormat(ExportFormat.KEEP, "WebP"))
        assertEquals(ExportFormat.JPEG, resolveExportFormat(ExportFormat.KEEP, "JPEG"))
        assertEquals(ExportFormat.PNG, resolveExportFormat(ExportFormat.KEEP, "HEIF"))
        assertEquals(ExportFormat.PNG, resolveExportFormat(ExportFormat.KEEP, null))
        assertEquals(ExportFormat.JPEG, resolveExportFormat(ExportFormat.JPEG, "WebP"))
    }

    @Test
    fun previewIsCappedAndNeverUpscaled() {
        assertEquals(2048 to 1536, previewSize(8160, 6120))
        assertEquals(640 to 480, previewSize(640, 480))
        assertEquals(2048 to 1, previewSize(30000, 3))
    }
}
