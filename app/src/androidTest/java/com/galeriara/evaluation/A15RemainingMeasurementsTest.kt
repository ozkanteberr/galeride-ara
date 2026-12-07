package com.galeriara.evaluation

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.GalleryApplication
import com.galeriara.MainActivity
import com.galeriara.core.Embedding
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.encoding.*
import com.galeriara.data.vectors.RoomVectorRepository
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class A15RemainingMeasurementsTest {
    private fun now() = System.nanoTime()
    private fun elapsed(start: Long) = (now() - start) / 1e6

    @Test fun measurePhasesAndVisibleSearches() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as GalleryApplication
        val resolver = app.contentResolver
        val output = File(app.filesDir, "a15").apply { mkdirs() }
        val report = JSONObject().put("api", Build.VERSION.SDK_INT).put("device", Build.MODEL)
            .put("model_revision", MultilingualClipProfile.identity.revision)
            .put("ui_observation", "First visible result item in accessibility tree; image decode completion is not observed")
            .put("poll_interval_ms", 25)
        val inserted = mutableListOf<Uri>()
        val catalogUris = mutableListOf<String>()
        val idsByMediaId = mutableMapOf<Long, String>()
        val phases = JSONArray()
        val uiTimes = JSONArray()
        val tag = UUID.randomUUID().toString()
        val prefix = "galeriara-a15-$tag-"
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        @Suppress("DEPRECATION")
        val displayLock = power.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
            android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "GaleriAra:A15ScreenTest")
        var activity: android.app.Activity? = null
        val cleanupFailures = JSONArray()
        try {
            displayLock.acquire(10 * 60 * 1000L)
            activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            instrumentation.runOnMainSync {
                activity!!.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val queryRows: List<JSONObject>
            ZipFile(File(app.filesDir, "models/evaluation.zip")).use { archive ->
                val rows = archive.getInputStream(archive.getEntry("images.jsonl")).bufferedReader()
                    .use { reader -> reader.readLines().map { JSONObject(it) } }
                queryRows = archive.getInputStream(archive.getEntry("queries.jsonl")).bufferedReader()
                    .use { reader -> reader.readLines().map { JSONObject(it) } }
                for (row in rows) {
                    val id = row.getString("image_id")
                    require(id.matches(Regex("[0-9a-f]{16}")))
                    val bytes = archive.getInputStream(archive.getEntry("$id.jpg")).use { it.readBytes() }
                    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    assertEquals(row.getString("sha256"), digest)
                    val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, prefix + id + ".jpg")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }))
                    inserted.add(uri)
                    idsByMediaId[android.content.ContentUris.parseId(uri)] = id
                    checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
                    assertEquals(1, resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null))
                }
            }
            assertEquals(200, inserted.size)
            val photos = app.gallery.refresh().filter { idsByMediaId.containsKey(android.content.ContentUris.parseId(Uri.parse(it.uri))) }
            assertEquals(200, photos.size)
            catalogUris.addAll(photos.map { it.uri })
            val referenceFile = app.getDatabasePath("a15-evaluation.db")
            val reference = if (referenceFile.exists()) {
                val db = Room.databaseBuilder(app, GalleryDatabase::class.java, "a15-evaluation.db").build()
                try { RoomVectorRepository(db).load(MultilingualClipProfile.identity).associateBy { it.uri } }
                finally { db.close() }
            } else emptyMap()
            val repository = RoomVectorRepository(app.database)
            val decoder = UriBitmapDecoder(resolver)
            var compared = 0
            if (InstrumentationRegistry.getArguments().getString("a15Phase") == "reuse_phases") {
                val cached = JSONObject(File(output, "completed-phases.json").readText())
                assertEquals(MultilingualClipProfile.identity.revision, cached.getString("model_revision"))
                assertEquals(200, cached.getInt("reference_vector_comparisons"))
                val previous = cached.getJSONArray("phases")
                assertEquals(200, previous.length())
                val cachedIds = (0 until previous.length()).map { previous.getJSONObject(it).getString("image_id") }.toSet()
                assertEquals(idsByMediaId.values.toSet(), cachedIds)
                for (i in 0 until previous.length()) phases.put(previous.getJSONObject(i))
                for (photo in photos) {
                    val id = idsByMediaId.getValue(android.content.ContentUris.parseId(Uri.parse(photo.uri)))
                    val vector = reference.getValue("content://com.galeriara.a09test/a15-$id.jpg").embedding
                    repository.save(photo.uri, vector)
                }
                compared = 200
                report.put("phase_measurement_source", "completed-phases.json")
                report.put("visual_model_open_ms", cached.getDouble("visual_model_open_ms"))
            } else {
                var start = now()
                ClipVisualModel(File(app.filesDir, "models/visual.onnx"), MultilingualClipProfile.VISUAL_SHA256).use { model ->
                    report.put("visual_model_open_ms", elapsed(start))
                    for ((index, photo) in photos.withIndex()) {
                        val id = idsByMediaId.getValue(android.content.ContentUris.parseId(Uri.parse(photo.uri)))
                        start = now()
                        val bitmap = decoder.decode(Uri.parse(photo.uri))
                        val decodeMs = elapsed(start)
                        val pixels = try {
                            start = now()
                            ClipImagePreprocessor.toTensor(bitmap)
                        } finally { bitmap.recycle() }
                        val preprocessingMs = elapsed(start)
                        start = now()
                        val raw = model.encodeTensor(pixels)
                        val inferenceMs = elapsed(start)
                        start = now()
                        val embedding = Embedding(MultilingualClipProfile.identity, raw)
                        val normalizationMs = elapsed(start)
                        reference["content://com.galeriara.a09test/a15-$id.jpg"]?.let {
                            assertTrue(embedding.similarity(it.embedding) >= 0.99999f)
                            compared++
                        }
                        start = now()
                        app.database.withTransaction {
                            app.database.photos().upsert(photo)
                            repository.save(photo.uri, embedding)
                        }
                        phases.put(JSONObject().put("image_id", id).put("decode_exif_ms", decodeMs)
                            .put("preprocessing_ms", preprocessingMs).put("inference_ms", inferenceMs)
                            .put("normalization_ms", normalizationMs).put("room_transaction_ms", elapsed(start)))
                        if ((index + 1) % 25 == 0) android.util.Log.i("A15Remaining", "Phases complete " + (index + 1) + "/200")
                    }
                }
            }
            report.put("phases", phases).put("reference_vector_comparisons", compared)
            File(output, "remaining.json").writeText(report.toString(2))
            val screen = DeviceSearchScreen()
            screen.waitNode { it.isEditable }
            fun submit(query: JSONObject, record: Boolean, order: Int) {
                screen.query("")
                val deadline = System.currentTimeMillis() + 10000
                while (screen.find { it.text?.toString() == "Arama sonuçları" } != null) {
                    check(System.currentTimeMillis() < deadline)
                    Thread.sleep(25)
                }
                screen.query(query.getString("text"))
                screen.waitNode { it.isEditable && it.text?.toString()?.contains(query.getString("text")) == true }
                val started = now()
                screen.click("Ara")
                screen.waitNode { it.text?.toString() == "Arama sonuçları" }
                screen.waitNode {
                    it.isVisibleToUser && it.contentDescription?.toString()?.startsWith(prefix) == true
                }
                if (record) {
                    uiTimes.put(JSONObject().put("query_id", query.getString("query_id"))
                        .put("order", order).put("duration_ms", elapsed(started)))
                    report.put("ui_times", uiTimes)
                    File(output, "remaining.json").writeText(report.toString(2))
                }
            }
            val development = queryRows.filter { it.getString("split") == "dev" }.take(5)
            development.forEach { submit(it, false, -1) }
            val sequence = queryRows.filter { it.getString("split") == "test" }
                .flatMap { q -> List(3) { q } }.shuffled(kotlin.random.Random(42))
            assertEquals(90, sequence.size)
            sequence.forEachIndexed { index, query ->
                submit(query, true, index)
                if ((index + 1) % 10 == 0) android.util.Log.i("A15Remaining", "UI queries complete " + (index + 1) + "/90")
            }
            report.put("status", "passed").put("warmup_queries", 5).put("ui_samples", 90)
        } finally {
            inserted.forEach { uri ->
                runCatching { resolver.delete(uri, null, null) }.onFailure { cleanupFailures.put(it.toString()) }
            }
            catalogUris.forEach { uri ->
                runCatching { app.database.photos().delete(uri) }.onFailure { cleanupFailures.put(it.toString()) }
            }
            activity?.let { screen -> instrumentation.runOnMainSync { screen.finish() } }
            if (displayLock.isHeld) displayLock.release()
            report.put("cleanup_failures", cleanupFailures).put("created_test_photos", inserted.size)
            File(output, "remaining.json").writeText(report.toString(2))
            assertEquals("Test fixture cleanup failed", 0, cleanupFailures.length())
        }
    }

    @Test fun verifyFixturesCleaned() = runBlocking<Unit> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GalleryApplication
        val photos = app.gallery.refresh()
        val remaining = photos.count { it.name.startsWith("galeriara-a15-") }
        assertEquals("Temporary MediaStore photos remain", 0, remaining)
        assertEquals(0, app.database.photos().all().count { it.name.startsWith("galeriara-a15-") })
        File(app.filesDir, "a15/cleanup.json").writeText(JSONObject()
            .put("status", "passed").put("remaining_test_photos", 0).put("remaining_test_catalog_rows", 0).toString(2))
    }
}
