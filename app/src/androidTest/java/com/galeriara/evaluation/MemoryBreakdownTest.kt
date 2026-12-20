package com.galeriara.evaluation

import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.GalleryApplication
import com.galeriara.data.encoding.ClipImageEncoder
import com.galeriara.data.encoding.ClipQueryEncoder
import com.galeriara.data.models.ModelState
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where the memory of the measured peak goes: Android's own PSS categories (as in "dumpsys meminfo",
 * App Summary) after each step of the benchmark's model use. "summary.code" holds mapped files such as the
 * models read straight from the APK; "summary.native-heap" holds ONNX Runtime's own copies and buffers.
 */
class MemoryBreakdownTest {
    @Test fun modelSessions() = runBlocking<Unit> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GalleryApplication
        assertEquals(ModelState.Ready, app.models.ensureReady())
        app.search.release()
        kotlinx.coroutines.delay(3000)
        val steps = JSONArray()
        fun sample(step: String) {
            Runtime.getRuntime().gc()
            val info = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            val row = JSONObject().put("step", step)
            info.memoryStats.forEach { (key, value) -> row.put(key, value.toLong()) }
            steps.put(row)
        }
        sample("start")
        val fixture = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }.let { File(it, "memory-probe.jpg") }
        ZipFile(File(app.filesDir, "models/evaluation.zip")).use { archive ->
            val id = JSONObject(archive.getInputStream(archive.getEntry("images.jsonl")).bufferedReader().readLine()).getString("image_id")
            archive.getInputStream(archive.getEntry("$id.jpg")).use { source -> fixture.outputStream().use { source.copyTo(it) } }
        }
        try {
            ClipImageEncoder.open(app.models.visualModel(), app.contentResolver).use { visual ->
                sample("visual_session_open")
                visual.encodeImage("content://com.galeriara.a09test/" + fixture.name)
                sample("after_one_image")
                ClipQueryEncoder.open(app.models.textSources()).use { text ->
                    sample("text_session_open")
                    text.encodeTurkish("sahilde gün batımı")
                    sample("after_one_query")
                }
            }
            sample("sessions_closed")
        } finally {
            fixture.delete()
            File(app.filesDir, "current").apply { mkdirs() }.let { File(it, "memory.json") }.writeText(steps.toString(2))
        }
    }
}
