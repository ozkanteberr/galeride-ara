package com.galeriara.evaluation

import android.os.Build
import android.os.Debug
import android.os.Process
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.core.*
import com.galeriara.data.*
import com.galeriara.data.encoding.*
import com.galeriara.data.indexing.*
import com.galeriara.data.vectors.*
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class A15DeviceEvaluationTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val models get() = File(app.filesDir, "models")
    private val output get() = File(app.filesDir, "a15").apply { mkdirs() }
    private fun textFiles() = ClipTextFiles(File(models, "text.onnx"), File(models, "dense.f32"), File(models, "vocab.txt"))
    private fun now() = System.nanoTime()
    private fun elapsed(start: Long) = (now() - start) / 1e6
    private fun environment() = JSONObject().put("api", Build.VERSION.SDK_INT)
        .put("abi", Build.SUPPORTED_ABIS[0]).put("device", Build.MODEL).put("pid", Process.myPid())
        .put("runtime", "onnxruntime-android 1.23.2").put("model_revision", MultilingualClipProfile.identity.revision)

    @Test fun evaluate() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("a15Phase") == "cold") {
            val report = environment()
            var start = now()
            ClipQueryEncoder.open(textFiles()).close()
            report.put("text_open_ms", elapsed(start))
            start = now()
            ClipImageEncoder.open(File(models, "visual.onnx"), app.contentResolver).close()
            report.put("visual_open_ms", elapsed(start))
            File(output, "cold-" + args.getString("a15Repetition") + ".json").writeText(report.toString(2))
            return@runBlocking
        }
        val metadata = ContentPhotoMetadataReader(app.contentResolver)
        val fixtures = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val files = mutableListOf<File>()
        val photos = mutableListOf<PhotoEntity>()
        val idByUri = mutableMapOf<String, String>()
        val archive = ZipFile(File(models, "evaluation.zip"))
        val imageRows = archive.getInputStream(archive.getEntry("images.jsonl")).bufferedReader().readLines().map { JSONObject(it) }
        val queries = archive.getInputStream(archive.getEntry("queries.jsonl")).bufferedReader().readLines().map { JSONObject(it) }
        for (row in imageRows) {
            val id = row.getString("image_id")
            require(id.matches(Regex("[0-9a-f]{16}")))
            val file = File(fixtures, "a15-$id.jpg")
            archive.getInputStream(archive.getEntry("$id.jpg")).use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals(row.getString("sha256"), hash)
            files.add(file)
            val uri = "content://com.galeriara.a09test/" + file.name
            photos.add(metadata.read(uri))
            idByUri[uri] = id
        }
        archive.close()
        assertEquals(200, photos.size)
        app.deleteDatabase("a15-evaluation.db")
        val db = Room.databaseBuilder(app, GalleryDatabase::class.java, "a15-evaluation.db").build()
        val sampling = AtomicBoolean(true)
        val maxPss = AtomicLong(0)
        val sampler = Thread {
            while (sampling.get()) {
                maxPss.updateAndGet { old -> maxOf(old, Debug.getPss()) }
                Thread.sleep(500)
            }
        }.apply { isDaemon = true; start() }
        val report = environment().put("pss_sample_interval_ms", 500)
        val timings = JSONArray()
        var imageCalls = 0
        try {
            ClipImageEncoder.open(File(models, "visual.onnx"), app.contentResolver).use { native ->
                val encoder = object : ImageEncoder {
                    override val model = native.model
                    override suspend fun encodeImage(uri: String): Embedding {
                        imageCalls++
                        val start = now()
                        val value = native.encodeImage(uri)
                        timings.put(JSONObject().put("phase", "image_decode_preprocess_encode").put("image_id", idByUri[uri]).put("duration_ms", elapsed(start)))
                        return value
                    }
                }
                val runner = IncrementalPhotoIndexer(db, encoder, metadata)
                var start = now()
                assertEquals(200, runner.run(photos).indexedUris.size)
                report.put("initial_index_ms", elapsed(start))
                val refreshes = JSONArray()
                repeat(3) {
                    start = now()
                    assertEquals(0, runner.run(photos).indexedUris.size)
                    refreshes.put(elapsed(start))
                }
                assertEquals(200, imageCalls)
                report.put("unchanged_refresh_ms", refreshes)
                ClipQueryEncoder.open(textFiles()).use { queryEncoder ->
                    val vectors = AccessibleSearchVectors(db) { photos }
                    val search = SearchPhotos(queryEncoder, vectors)
                    val runs = File(output, "B2_runs.jsonl")
                    runs.bufferedWriter().use { writer ->
                        for (query in queries) {
                            val queryId = query.getString("query_id")
                            val hits = search(query.getString("text"), 200)
                            assertEquals(200, hits.size)
                            hits.forEachIndexed { index, hit ->
                                writer.appendLine(JSONObject().put("method_id", "B2").put("query_id", queryId)
                                    .put("image_id", idByUri.getValue(hit.uri)).put("rank", index + 1).put("similarity", hit.similarity).toString())
                            }
                        }
                    }
                    queries.filter { it.getString("split") == "dev" }.take(5).forEach { search(it.getString("text")) }
                    val warm = queries.filter { it.getString("split") == "test" }.flatMap { q -> List(3) { q } }.shuffled(kotlin.random.Random(42))
                    for (query in warm) {
                        start = now()
                        val embedding = queryEncoder.encodeTurkish(query.getString("text"))
                        val encodedMs = elapsed(start)
                        start = now()
                        val loaded = vectors.load(queryEncoder.model)
                        val loadedMs = elapsed(start)
                        start = now()
                        rank(embedding, loaded, 30)
                        val rankingMs = elapsed(start)
                        timings.put(JSONObject().put("phase", "warm_query").put("query_id", query.getString("query_id"))
                            .put("encoding_ms", encodedMs).put("vector_load_and_scope_ms", loadedMs).put("ranking_ms", rankingMs)
                            .put("duration_ms", encodedMs + loadedMs + rankingMs))
                    }
                    assertEquals(200, imageCalls)
                    report.put("query_image_encoder_calls", 0)
                }
                val changed = files.first()
                changed.appendBytes(byteArrayOf(0))
                val changedPhoto = metadata.read(photos.first().uri)
                val afterChange = listOf(changedPhoto) + photos.drop(1)
                start = now()
                assertEquals(1, runner.run(afterChange).indexedUris.size)
                assertEquals(201, imageCalls)
                report.put("single_change_ms", elapsed(start)).put("single_change_encoded", 1)
            }
            report.put("status", "passed").put("images", 200).put("queries", 45).put("warm_samples", 90)
            db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
            val databaseFile = app.getDatabasePath("a15-evaluation.db")
            report.put("index_db_bytes", databaseFile.length())
            report.put("index_db_with_wal_shm_bytes", listOf(databaseFile, File(databaseFile.path + "-wal"), File(databaseFile.path + "-shm")).sumOf { it.length() })
            File(output, "timings.json").writeText(timings.toString(2))
        } finally {
            sampling.set(false)
            sampler.join(2000)
            report.put("max_sampled_pss_kib", maxPss.get())
            File(output, "device.json").writeText(report.toString(2))
            db.close()
            files.forEach { it.delete() }
        }
    }

    @Test fun addAndDeleteControlledPhoto() = runBlocking<Unit> {
        val fixtures = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val image = File(fixtures, "a15-delta.png")
        InstrumentationRegistry.getInstrumentation().context.assets.open("a05/a05-pattern.png").use { source ->
            image.outputStream().use { source.copyTo(it) }
        }
        val uri = "content://com.galeriara.a09test/a15-delta.png"
        app.deleteDatabase("a15-delta.db")
        val db = Room.databaseBuilder(app, GalleryDatabase::class.java, "a15-delta.db").build()
        val report = environment().put("scope", "one controlled photo, separate database")
        try {
            val metadata = ContentPhotoMetadataReader(app.contentResolver)
            ClipImageEncoder.open(File(models, "visual.onnx"), app.contentResolver).use { native ->
                var calls = 0
                val encoder = object : ImageEncoder {
                    override val model = native.model
                    override suspend fun encodeImage(uri: String): Embedding {
                        calls++
                        return native.encodeImage(uri)
                    }
                }
                val runner = IncrementalPhotoIndexer(db, encoder, metadata)
                var start = now()
                assertEquals(1, runner.run(listOf(metadata.read(uri))).indexedUris.size)
                report.put("add_ms", elapsed(start))
                assertEquals(1, calls)
                start = now()
                assertTrue(image.delete())
                db.photos().delete(uri)
                assertEquals(0, runner.run(emptyList()).indexedUris.size)
                assertTrue(RoomVectorRepository(db).load(encoder.model).isEmpty())
                assertEquals(1, calls)
                report.put("delete_ms", elapsed(start)).put("add_encoded", 1).put("delete_encoded", 0)
            }
            report.put("status", "passed")
            File(output, "delta.json").writeText(report.toString(2))
        } finally {
            db.close()
            image.delete()
        }
    }
}
