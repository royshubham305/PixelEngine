package com.pixelengine.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.pixelengine.app.AppTestSupport.analyzeAndWait
import com.pixelengine.app.AppTestSupport.await
import com.pixelengine.app.AppTestSupport.fixture
import com.pixelengine.domain.RestoreSettings
import com.pixelengine.ui.navigation.AppNav
import com.pixelengine.ui.theme.PixelEngineTheme
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Walks every screen in both themes. Screenshots land in app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() = AppTestSupport.requireEngine()

    private fun shot(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        System.getProperty("pe.screenshots")?.let { dir ->
            File(dir).mkdirs()
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun walk(theme: String) {
        val vm = AppTestSupport.newViewModel()
        vm.analyzeAndWait(fixture("generated/portrait.png"))
        vm.labLoad(fixture("clean_photo.png"), "pe-lab-key", 40)
        await("lab") { !vm.lab.value.busy }
        vm.labEmbed("pe-lab-key", 40)
        await("embed") { !vm.lab.value.busy }
        vm.addBatchUris(listOf(fixture("generated/lake_q92.jpg")))
        await("queue") { vm.batch.value.items.isNotEmpty() }
        vm.startBatch()
        await("batch") { !vm.batch.value.running }

        compose.setContent { PixelEngineTheme(theme) { Surface { AppNav(vm) } } }
        shot("$theme-1-home")
        vm.addCleanUris(listOf(fixture("generated/portrait.png"), fixture("generated/portrait_exif.jpg")))
        await("scan") { !vm.clean.value.busy }
        compose.onNodeWithText("Clean metadata").performClick()
        shot("$theme-11-clean")
        compose.onNodeWithText("Save 2 clean copies").performClick()
        await("clean") { vm.clean.value.items.all { it.state == com.pixelengine.domain.CleanState.DONE } }
        shot("$theme-12-clean-done")
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Back")).performClick()
        compose.onNodeWithText("Lab").performClick()
        shot("$theme-2-lab")
        compose.onNodeWithText("Save marked copy (PNG)").performScrollTo().assertIsDisplayed()
        shot("$theme-3-lab-end")
        compose.onNodeWithText("Gallery").performClick()
        compose.onNodeWithText("lake_q92.jpg").assertIsDisplayed()
        shot("$theme-4-gallery")
        compose.onNodeWithText("Settings").performClick()
        shot("$theme-5-settings")

        // Batch result opens in the analysis screen, then the restoration workspace.
        compose.onNodeWithText("Batch").performClick()
        shot("$theme-6-batch")
        compose.onNode(hasText("lake_q92.jpg") and hasClickAction()).performClick()
        await("reanalysis") { vm.analysis.value.image?.displayName == "lake_q92.jpg" && !vm.processing.value.active }
        shot("$theme-7-analysis")
        compose.onNodeWithText("FREQUENCY DOMAIN").performScrollTo()
        compose.onNodeWithText("Haar wavelet detail").performScrollTo()
        shot("$theme-8-analysis-frequency")
        compose.onNodeWithText("Open restoration workspace").performScrollTo().performClick()
        compose.runOnIdle { vm.updateRestore(RestoreSettings(denoise = 60, contrast = 40, saturation = 40)) }
        compose.onNodeWithText("Apply").performScrollTo().performClick()
        await("restore") { vm.result.value.restored }
        shot("$theme-9-result-controls")
        compose.onNodeWithText("BEFORE").performScrollTo()
        shot("$theme-10-result")
    }

    @Test
    fun darkTheme() = walk("dark")

    @Test
    fun lightTheme() = walk("light")

    @Test
    fun swipingUpOnTheImageScrollsThePage() {
        val vm = AppTestSupport.newViewModel()
        vm.labLoad(fixture("clean_photo.png"), "k", 40)
        await("lab") { !vm.lab.value.busy }
        compose.setContent { PixelEngineTheme("dark") { Surface { AppNav(vm) } } }
        compose.onNodeWithText("Lab").performClick()
        val hint = compose.onNodeWithText("Pinch to zoom", substring = true)
        val before = hint.fetchSemanticsNode().positionInRoot.y
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Image preview")).performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(hint.fetchSemanticsNode().positionInRoot.y < before - 50)
    }

    @Test
    fun homeViewAllOpensTheLibrary() {
        val vm = AppTestSupport.newViewModel()
        vm.analyzeAndWait(fixture("clean_photo.png"))
        compose.setContent { PixelEngineTheme("dark") { Surface { AppNav(vm) } } }
        compose.onNodeWithText("View all").performScrollTo().performClick()
        compose.onNodeWithText("Clear").assertIsDisplayed()
    }
}
