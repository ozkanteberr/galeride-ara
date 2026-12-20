package com.galeriara.evaluation

import android.os.Build
import android.os.Debug
import android.os.Process
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.GalleryApplication
import com.galeriara.core.*
import com.galeriara.data.*
import com.galeriara.data.encoding.*
import com.galeriara.data.indexing.ContentPhotoMetadataReader
import com.galeriara.data.indexing.IncrementalPhotoIndexer
import com.galeriara.data.models.ModelState
import com.galeriara.data.search.SearchEngine
import com.galeriara.data.vectors.RoomVectorRepository
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * The A15 backend protocol (evaluation/a15/redmi) repeated for the current version, so both versions can be
 * compared on the same phone: the 200 frozen A14 photos come from the controlled, non-exported test provider
 * and go into a separate Room database, never into the personal gallery or the app's own index.
 *
 * Differences from A15 are only what this version changed: the bundled FP16-weight models opened through
 * [com.galeriara.data.models.ModelManager], Turkish tags written during indexing, and the [SearchEngine] query
 * path (date parsing, in-memory index, hybrid ranking, relevance split). Needs files/models/evaluation.zip.
 */
class CurrentVersionDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GalleryApplication
    private val output get() = File(app.filesDir, "current").apply { mkdirs() }
    private fun now() = System.nanoTime()
    private fun elapsed(start: Long) = (now() - start) / 1e6

    @Test fun measureIndexAndSearch() = runBlocking<Unit> {
        val report = JSONObject().put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS[0])
            .put("device", Build.MODEL).put("pid", Process.myPid()).put("runtime", "onnxruntime-android 1.23.2")
            .put("model_revision", MultilingualClipProfile.identity.revision).put("pss_sample_interval_ms", 500)

        assertEquals(ModelState.Ready, app.models.ensureReady())
        val vocabulary = app.concepts.vocabulary()
        // The app opens its own text session at start-up (warm-up); close it so memory is not counted twice.
        app.search.release()
        kotlinx.coroutines.delay(3000)
        var start: Long

        val metadata = ContentPhotoMetadataReader(app.contentResolver)
        val fixtures = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val files = mutableListOf<File>()
        val photos = mutableListOf<PhotoEntity>()
        val idByUri = mutableMapOf<String, String>()
        val queries: List<JSONObject>
        ZipFile(File(app.filesDir, "models/evaluation.zip")).use { archive ->
            val rows = archive.getInputStream(archive.getEntry("images.jsonl")).bufferedReader().readLines().map { JSONObject(it) }
            queries = archive.getInputStream(archive.getEntry("queries.jsonl")).bufferedReader().readLines().map { JSONObject(it) }
            for (row in rows) {
                val id = row.getString("image_id")
                require(id.matches(Regex("[0-9a-f]{16}")))
                val file = File(fixtures, "a15-$id.jpg")
                archive.getInputStream(archive.getEntry("$id.jpg")).use { source -> file.outputStream().use { source.copyTo(it) } }
                val hash = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
                assertEquals(row.getString("sha256"), hash)
                files.add(file)
                val uri = "content://com.galeriara.a09test/" + file.name
                photos.add(metadata.read(uri))
                idByUri[uri] = id
            }
        }
        assertEquals(200, photos.size)

        app.deleteDatabase("current-evaluation.db")
        val db = Room.databaseBuilder(app, GalleryDatabase::class.java, "current-evaluation.db").build()
        val sampling = AtomicBoolean(true)
        val maxPss = AtomicLong(0)
        val sampler = Thread {
            while (sampling.get()) {
                maxPss.updateAndGet { old -> maxOf(old, Debug.getPss()) }
                Thread.sleep(500)
            }
        }.apply { isDaemon = true; start() }
        try {
            start = now()
            val native = ClipImageEncoder.open(app.models.visualModel(), app.contentResolver)
            report.put("visual_open_ms", elapsed(start))
            var imageCalls = 0
            native.use {
                val encoder = object : ImageEncoder {
                    override val model = native.model
                    override suspend fun encodeImage(uri: String): Embedding {
                        imageCalls++
                        return native.encodeImage(uri)
                    }
                }
                val indexer = IncrementalPhotoIndexer(db, encoder, metadata, vocabulary)
                start = now()
                assertEquals(200, indexer.run(photos).indexedUris.size)
                report.put("initial_index_ms", elapsed(start))
                val refreshes = JSONArray()
                repeat(3) {
                    start = now()
                    assertEquals(0, indexer.run(photos).indexedUris.size)
                    refreshes.put(elapsed(start))
                }
                report.put("unchanged_refresh_ms", refreshes)
                assertEquals(200, imageCalls)

                // Search exactly as SearchEngine does it, over the controlled database.
                start = now()
                val textEncoder = ClipQueryEncoder.open(app.models.textSources())
                report.put("text_open_ms", elapsed(start))
                textEncoder.use { text ->
                    start = now()
                    val tags = db.tags().forVersion(vocabulary.version).groupBy({ it.photoUri }, { it.label to it.score })
                        .mapValues { (_, pairs) -> pairs.toMap() }
                    val index = RoomVectorRepository(db).load(MultilingualClipProfile.identity)
                        .map { TaggedPhoto(it.uri, it.embedding, tags[it.uri].orEmpty()) }
                    report.put("index_load_ms", elapsed(start)).put("tagged_photos", index.count { it.tags.isNotEmpty() })
                    assertEquals(200, index.size)
                    val today = LocalDate.now()
                    suspend fun search(query: String, limit: Int): Triple<List<RankedPhoto>, Double, Double> {
                        val begin = now()
                        val parsed = DateQueryParser.parse(query, today)
                        val vector = text.encodeTurkish(QueryPrompt.wrap(parsed.text))
                        val encodedMs = elapsed(begin)
                        val rankStart = now()
                        val ranked = HybridRanker.rank(vector, index, vocabulary.match(parsed.text), limit)
                        SearchEngine.FILTER.split(ranked.take(SearchEngine.CANDIDATES))
                        return Triple(ranked, encodedMs, elapsed(rankStart))
                    }
                    File(output, "B3_device_runs.jsonl").bufferedWriter().use { writer ->
                        for (query in queries) {
                            val (ranked, _, _) = search(query.getString("text"), 200)
                            assertEquals(200, ranked.size)
                            ranked.forEachIndexed { i, hit ->
                                writer.appendLine(JSONObject().put("method_id", "B3_device").put("query_id", query.getString("query_id"))
                                    .put("image_id", idByUri.getValue(hit.uri)).put("rank", i + 1).put("similarity", hit.score.toDouble()).toString())
                            }
                        }
                    }
                    queries.filter { it.getString("split") == "dev" }.take(5).forEach { search(it.getString("text"), SearchEngine.CANDIDATES) }
                    val warm = queries.filter { it.getString("split") == "test" }.flatMap { q -> List(3) { q } }.shuffled(kotlin.random.Random(42))
                    assertEquals(90, warm.size)
                    val timings = JSONArray()
                    for (query in warm) {
                        val (_, encodedMs, rankingMs) = search(query.getString("text"), SearchEngine.CANDIDATES)
                        timings.put(JSONObject().put("query_id", query.getString("query_id")).put("encoding_ms", encodedMs)
                            .put("ranking_ms", rankingMs).put("duration_ms", encodedMs + rankingMs))
                    }
                    File(output, "timings.json").writeText(timings.toString(2))
                }
                assertEquals("Search never runs the visual model", 200, imageCalls)
                report.put("query_image_encoder_calls", 0)

                val changed = files.first()
                changed.appendBytes(byteArrayOf(0))
                val afterChange = listOf(metadata.read(photos.first().uri)) + photos.drop(1)
                start = now()
                assertEquals(1, indexer.run(afterChange).indexedUris.size)
                assertEquals(201, imageCalls)
                report.put("single_change_ms", elapsed(start))
            }
            db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
            report.put("index_db_bytes", app.getDatabasePath("current-evaluation.db").length())
            report.put("status", "passed").put("images", 200).put("queries", queries.size).put("warm_samples", 90)
            sampling.set(false)
            sampler.join(2000)
            // First launch of a new APK: the bundled models are checked once (SHA-256), later launches skip it.
            // Measured last, with a fresh manager, so its extra mapping is not in the memory samples.
            File(app.noBackupFilesDir, "models-verified.json").delete()
            start = now()
            assertEquals(ModelState.Ready, com.galeriara.data.models.ModelManager(app).ensureReady())
            report.put("first_launch_model_check_ms", elapsed(start))
        } finally {
            sampling.set(false)
            sampler.join(2000)
            report.put("max_sampled_pss_kib", maxPss.get())
            File(output, "device.json").writeText(report.toString(2))
            db.close()
            app.deleteDatabase("current-evaluation.db")
            files.forEach { it.delete() }
        }
    }
}
