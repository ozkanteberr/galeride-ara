package com.galeriara.evaluation

import android.content.Intent
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.MainActivity
import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity
import com.galeriara.ui.gallery.GalleryScreen
import com.galeriara.ui.gallery.GalleryUiState
import com.galeriara.ui.theme.GaleriAraTheme
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhotoNavigationDeviceTest {
    @Test fun navigationKeepsGalleryAndSearchScopesAndHandlesBoundaries() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "GaleriAra:PhotoNavigation")
        val directory = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val fixtures = (1..3).map { File(directory, "navigation-$it.jpg") }
        var activity: MainActivity? = null
        val screen = DeviceSearchScreen()
        fun assertDisabled(text: String) {
            var node: AccessibilityNodeInfo? = screen.waitNode { it.text?.toString() == text }
            var disabled = false
            while (node != null) {
                disabled = disabled || !node.isEnabled
                node = node.parent
            }
            assertTrue("Expected disabled button: $text", disabled)
        }
        fun position(text: String) { screen.waitNode { it.text?.toString() == text }; Thread.sleep(350) }
        try {
            lock.acquire(5 * 60 * 1000L)
            fixtures.forEach { file -> instrumentation.context.assets.open("a13/dog.jpg").use { source -> file.outputStream().use { source.copyTo(it) } } }
            val photos = fixtures.mapIndexed { index, file ->
                PhotoEntity("content://com.galeriara.a09test/${file.name}", "Fotoğraf ${index + 1}", 1, file.length())
            }
            val state = mutableStateOf(GalleryUiState(access = GalleryAccess.FULL, photos = photos))
            activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            instrumentation.runOnMainSync {
                activity.setContent {
                    GaleriAraTheme {
                        GalleryScreen(state.value, {}, {}, {}, {}, {}, false, null, {})
                    }
                }
            }
            screen.click("Fotoğraf 2")
            position("2 / 3")
            screen.click("Sonraki")
            position("3 / 3")
            assertDisabled("Sonraki")
            screen.click("Önceki")
            position("2 / 3")
            // Exercise the pager's scroll semantics as well as the explicit controls.
            val pager = screen.waitNode { it.isScrollable && it.actionList.any { action -> action.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD } }
            assertTrue(pager.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            position("3 / 3")
            screen.click("Önceki")
            position("2 / 3")
            screen.click("Önceki")
            position("1 / 3")
            assertDisabled("Önceki")
            screen.click("Kapat")
            screen.click("Fotoğraf 3")
            position("3 / 3")
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            screen.waitNode { it.text?.toString()?.contains("Bir fotoğrafı nasıl") == true }
            instrumentation.runOnMainSync { state.value = state.value.copy(query = "köpek", outcome = outcome(photos[0], photos[2])) }
            screen.click("Fotoğraf 1")
            position("1 / 2")
            screen.click("Sonraki")
            position("2 / 2")
            screen.waitNode { it.text?.toString() == "Fotoğraf 3" }
            assertNull(screen.find { it.text?.toString() == "Fotoğraf 2" })
            instrumentation.runOnMainSync { state.value = state.value.copy(outcome = outcome(photos[0])) }
            screen.waitNode { it.contentDescription?.toString() == "Fotoğraf 1" }
            assertNull(screen.find { it.text?.toString() == "Kapat" })
            screen.click("Fotoğraf 1")
            position("1 / 1")
            assertDisabled("Önceki")
            assertDisabled("Sonraki")
            screen.click("Kapat")
            File(app.filesDir, "photo-navigation.json").writeText(JSONObject().put("status", "passed")
                .put("middle_photo_start", true).put("previous_next", true).put("pager_scroll", true)
                .put("boundary_buttons", true).put("search_scope", true).put("removed_photo_closes_preview", true)
                .put("single_photo", true).put("back_closes_preview", true).toString(2))
        } finally {
            activity?.let { screenActivity -> instrumentation.runOnMainSync { screenActivity.finish() } }
            fixtures.forEach { it.delete() }
            if (lock.isHeld) lock.release()
        }
    }
}

private fun outcome(vararg photos: com.galeriara.data.PhotoEntity) = com.galeriara.data.search.SearchOutcome(
    "köpek", photos.map { com.galeriara.data.search.SearchResult(it, .3f) }, emptyList(), emptyList(), null, photos.size, 0, 1,
)
