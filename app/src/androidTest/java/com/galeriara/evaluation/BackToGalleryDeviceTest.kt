package com.galeriara.evaluation

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.PowerManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.MainActivity
import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity
import com.galeriara.data.search.SearchOutcome
import com.galeriara.data.search.SearchResult
import com.galeriara.ui.gallery.GalleryScreen
import com.galeriara.ui.gallery.GalleryUiState
import com.galeriara.ui.theme.GaleriAraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** The system back key and the back arrow leave search results for the gallery instead of closing the app. */
class BackToGalleryDeviceTest {
    @Test fun backLeavesResultsBeforeTheAppCloses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "GaleriAra:BackToGallery")
        val directory = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val fixtures = (1..2).map { File(directory, "back-$it.jpg") }
        var activity: MainActivity? = null
        val screen = DeviceSearchScreen()
        val gallery = { screen.waitNode { it.text?.toString()?.contains("Bir fotoğrafı nasıl") == true } }
        fun back() = assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        try {
            lock.acquire(5 * 60 * 1000L)
            fixtures.forEach { file -> instrumentation.context.assets.open("a13/dog.jpg").use { source -> file.outputStream().use { source.copyTo(it) } } }
            val photos = fixtures.mapIndexed { index, file ->
                PhotoEntity("content://com.galeriara.a09test/${file.name}", "Fotoğraf ${index + 1}", 1, file.length())
            }
            val galleryState = GalleryUiState(access = GalleryAccess.FULL, photos = photos)
            val results = galleryState.copy(query = "köpek", outcome = SearchOutcome("köpek",
                listOf(SearchResult(photos[1], .4f)), emptyList(), emptyList(), null, photos.size, 0, 1))
            val state = mutableStateOf(results)
            var backCalls = 0
            activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            instrumentation.runOnMainSync {
                activity.setContent {
                    GaleriAraTheme {
                        GalleryScreen(state.value, {}, {}, {}, {}, {}, false, null, {},
                            onBackToGallery = { backCalls++; state.value = galleryState })
                    }
                }
            }

            // System back key: results -> gallery, and the activity stays open.
            screen.waitNode { it.text?.toString() == "Arama sonuçları" }
            back()
            gallery()
            assertEquals(1, backCalls)
            assertFalse(activity.isFinishing)

            // An open preview closes first; the next back leaves the results.
            instrumentation.runOnMainSync { state.value = results }
            screen.click("Fotoğraf 2")
            screen.waitNode { it.text?.toString() == "1 / 1" }
            back()
            screen.waitNode { it.text?.toString() == "Arama sonuçları" }
            assertEquals(1, backCalls)
            back()
            gallery()
            assertEquals(2, backCalls)

            // The back arrow in the top bar does the same.
            instrumentation.runOnMainSync { state.value = results }
            screen.click("Galeriye dön")
            gallery()
            assertEquals(3, backCalls)
            assertFalse(activity.isFinishing)
            File(app.filesDir, "back-to-gallery.json").writeText("{\"status\": \"passed\"}")
        } finally {
            activity?.let { screenActivity -> instrumentation.runOnMainSync { screenActivity.finish() } }
            fixtures.forEach { it.delete() }
            if (lock.isHeld) lock.release()
        }
    }
}
