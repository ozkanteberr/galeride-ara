package com.galeriara.evaluation

import android.content.Intent
import android.graphics.Bitmap
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.MainActivity
import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity
import com.galeriara.ui.gallery.GalleryScreen
import com.galeriara.ui.gallery.GalleryUiState
import com.galeriara.ui.theme.GaleriAraTheme
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GalleryDesignDeviceTest {
    @Test fun chatLayoutKeyboardThemesAndPreview() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "GaleriAra:DesignTest")
        val root = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val output = File(app.filesDir, "ui-design").apply { mkdirs() }
        val owned = mutableListOf<File>()
        var activity: MainActivity? = null
        fun capture(name: String) {
            Thread.sleep(700)
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(output, name + ".png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        try {
            lock.acquire(5 * 60 * 1000L)
            val photos = mutableListOf<PhotoEntity>()
            ZipFile(File(app.filesDir, "models/evaluation.zip")).use { archive ->
                val rows = archive.getInputStream(archive.getEntry("images.jsonl")).bufferedReader().use { it.readLines().map { row -> JSONObject(row) } }
                listOf(15 to "Kayalık sahil", 6 to "Bahçede köpek", 191 to "Pembe araba", 173 to "Çiçekler").forEach { (index, title) ->
                    val id = rows[index].getString("image_id")
                    val file = File(root, "ui-design-$id.jpg")
                    archive.getInputStream(archive.getEntry("$id.jpg")).use { source -> file.outputStream().use { source.copyTo(it) } }
                    owned.add(file)
                    photos.add(PhotoEntity("content://com.galeriara.a09test/" + file.name, title, 1, file.length()))
                }
            }
            activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            val screen = DeviceSearchScreen()
            val state = mutableStateOf(GalleryUiState(access = GalleryAccess.FULL, photos = photos))
            val dark = mutableStateOf(false)
            instrumentation.runOnMainSync {
                activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity.setContent {
                    GaleriAraTheme(darkTheme = dark.value) {
                        GalleryScreen(state.value, {}, {}, {}, { state.value = state.value.copy(query = it) }, {}, false, null, {})
                    }
                }
            }
            screen.waitNode { it.text?.toString()?.contains("Bir fotoğrafı nasıl") == true }
            capture("welcome")
            screen.query("Sahilde gün batımı")
            screen.waitNode { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val deadline = System.currentTimeMillis() + 10000
            while (ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) != true) {
                check(System.currentTimeMillis() < deadline) { "Keyboard did not open" }
                Thread.sleep(50)
            }
            assertTrue(screen.waitNode { it.contentDescription?.toString() == "Ara" }.isVisibleToUser)
            capture("keyboard")
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Thread.sleep(500)
            instrumentation.runOnMainSync {
                state.value = state.value.copy(query = "")
                dark.value = true
                WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightStatusBars = false
            }
            capture("dark")
            screen.click("Kayalık sahil")
            screen.waitNode { it.contentDescription?.toString() == "Seçilen fotoğraf" }
            capture("preview")
            screen.click("Kapat")
            screen.click("Galeri seçenekleri")
            screen.waitNode { it.text?.toString() == "Yeni fotoğrafları hazırla" }
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            File(output, "report.json").writeText(JSONObject().put("status", "passed")
                .put("keyboard_send_visible", true).put("light_and_dark_rendered", true)
                .put("full_screen_preview", true).put("options_menu", true)
                .put("fixture_source", "four public XM3600 images from the frozen A14 selection").toString(2))
        } finally {
            activity?.let { screen -> instrumentation.runOnMainSync { screen.finish() } }
            owned.forEach { it.delete() }
            if (lock.isHeld) lock.release()
        }
    }
}
