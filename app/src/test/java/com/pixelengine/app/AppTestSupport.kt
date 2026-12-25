package com.pixelengine.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.pixelengine.engine.NativeEngine
import com.pixelengine.viewmodel.AppViewModel
import org.junit.Assume.assumeTrue
import org.robolectric.Shadows.shadowOf
import java.io.File

/** Drives the real view model, repository, storage and C++ engine on the JVM. */
internal object AppTestSupport {
    val app: Application get() = ApplicationProvider.getApplicationContext()
    private val fixtures = File(System.getProperty("pe.fixtures") ?: "../test_images")

    fun requireEngine() = assumeTrue(
        "Host engine library not built; use scripts/run_app_tests.sh", NativeEngine.isAvailable
    )

    fun newViewModel() = AppViewModel(app)

    fun fixture(name: String): Uri = Uri.fromFile(File(fixtures, name).also { check(it.exists()) { "$it" } })

    fun png(name: String, bitmap: Bitmap): Uri {
        val file = File(app.cacheDir, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }

    /** Pumps the main looper until [condition] holds. */
    fun await(what: String, timeoutMs: Long = 60_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            check(System.nanoTime() < deadline) { "Timed out waiting for: $what" }
            Thread.sleep(5)
        }
    }

    fun AppViewModel.analyzeAndWait(uri: Uri) {
        val before = history.value.size
        analyze(uri)
        await("analysis of $uri") {
            val a = analysis.value
            !a.busy && !processing.value.active && (a.error != null || history.value.size > before)
        }
    }
}
