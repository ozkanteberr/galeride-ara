package com.galeriara.evaluation

import android.content.ContentValues
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.GalleryApplication
import com.galeriara.MainActivity
import com.galeriara.data.encoding.ClipImageEncoder
import com.galeriara.data.indexing.ContentPhotoMetadataReader
import com.galeriara.data.indexing.SinglePhotoIndexer
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class DeviceSearchScreen {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (predicate(node)) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                visit(child)?.let { return it }
            }
            return null
        }
        return instrumentation.uiAutomation.rootInActiveWindow?.let { visit(it) }
    }
    fun waitNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + 90000
        while (System.currentTimeMillis() < deadline) {
            find(predicate)?.let { return it }
            Thread.sleep(25)
        }
        error("Expected app accessibility element did not appear. Check the unlocked device screen.")
    }
    fun click(text: String) {
        val deadline = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < deadline) {
            var node = find { it.text?.toString() == text || it.contentDescription?.toString() == text }
            while (node != null && !node.isClickable) node = node.parent
            if (node != null && node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            Thread.sleep(25)
        }
        error("Clickable enabled element did not appear: $text")
    }
    fun query(text: String) {
        val node = waitNode { it.isEditable }
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
    }

}

class A13ScreenDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val screen = DeviceSearchScreen()
    @Test fun explicitSearchPreviewAndMissingModelError() = runBlocking<Unit> {
        val app = instrumentation.targetContext.applicationContext as GalleryApplication
        val resolver = app.contentResolver
        val name = "galeriara-a13-device-dog.jpg"
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        var catalogUri: String? = null
        var activity: android.app.Activity? = null
        val vocabulary = File(app.filesDir, "models/vocab.txt")
        val held = File(app.filesDir, "models/a13-vocab-held.txt")
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        @Suppress("DEPRECATION")
        val displayLock = power.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
            android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "GaleriAra:A13ScreenTest")
        try {
            displayLock.acquire(10 * 60 * 1000L)
            instrumentation.context.assets.open("a13/dog.jpg").use { source ->
                checkNotNull(resolver.openOutputStream(uri)).use { source.copyTo(it) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val id = android.content.ContentUris.parseId(uri)
            val photo = app.gallery.refresh().single { android.content.ContentUris.parseId(android.net.Uri.parse(it.uri)) == id }
            catalogUri = photo.uri
            ClipImageEncoder.open(File(app.filesDir, "models/visual.onnx"), resolver).use { encoder ->
                SinglePhotoIndexer(app.database, encoder, ContentPhotoMetadataReader(resolver)).index(photo.uri)
            }
            activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            screen.waitNode { it.isEditable }
            if (screen.find { it.text?.toString()?.startsWith("Galeri hazır") == true } != null) {
                assertNull(screen.find { it.text?.toString()?.startsWith("Hazırlama tamamlandı.") == true })
                screen.click("Ayrıntılar")
                screen.waitNode { it.text?.toString() == "Galeri hazırlama sonucu" }
                screen.click("Kapat")
            }
            screen.query("köpek")
            assertNull(screen.find { it.text?.toString() == "Arama sonuçları" })
            val start = System.nanoTime()
            screen.click("Ara")
            screen.waitNode { it.text?.toString() == "Arama sonuçları" }
            val result = screen.waitNode { it.contentDescription?.toString() == name }
            val queryMs = (System.nanoTime() - start) / 1e6
            var clickable = result
            while (!clickable.isClickable) clickable = checkNotNull(clickable.parent)
            assertTrue(clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            screen.waitNode { it.contentDescription?.toString() == "Seçilen fotoğraf" }
            screen.click("Kapat")
            screen.click("Galeriye dön")
            assertTrue(vocabulary.isFile)
            assertFalse(held.exists())
            assertTrue(vocabulary.renameTo(held))
            screen.query("köpek")
            screen.click("Ara")
            screen.waitNode { it.text?.toString()?.startsWith("Metin modeli eksik.") == true }
            assertTrue(held.renameTo(vocabulary))
            var emptyChecked = false
            if (app.searchGallery("köpek").all { it.uri == photo.uri }) {
                app.database.photos().invalidate(photo.uri)
                screen.click("Galeriye dön")
                screen.query("köpek")
                screen.click("Ara")
                screen.waitNode { it.text?.toString()?.startsWith("Aramana uygun fotoğraf bulunamadı.") == true }
                emptyChecked = true
            }
            val output = File(app.filesDir, "a15").apply { mkdirs() }
            File(output, "screen.json").writeText(JSONObject().put("status", "passed")
                .put("explicit_submit", true).put("real_model_result", true).put("preview_open_close", true)
                .put("empty_result", emptyChecked).put("missing_model_error", true).put("query_to_visible_result_ms", queryMs).toString(2))
        } finally {
            if (held.exists()) check(held.renameTo(vocabulary))
            activity?.let { screen -> instrumentation.runOnMainSync { screen.finish() } }
            resolver.delete(uri, null, null)
            catalogUri?.let { app.database.photos().delete(it) }
            if (displayLock.isHeld) displayLock.release()
        }
    }
}
