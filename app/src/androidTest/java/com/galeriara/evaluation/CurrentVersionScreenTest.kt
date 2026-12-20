package com.galeriara.evaluation

import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.galeriara.GalleryApplication
import com.galeriara.MainActivity
import com.galeriara.data.GalleryAccess
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.PhotoEntity
import com.galeriara.data.encoding.ClipImageEncoder
import com.galeriara.data.encoding.MultilingualClipProfile
import com.galeriara.data.indexing.ContentPhotoMetadataReader
import com.galeriara.data.indexing.GalleryIndexWork
import com.galeriara.data.indexing.IncrementalPhotoIndexer
import com.galeriara.data.models.ModelState
import com.galeriara.data.search.SearchEngine
import com.galeriara.debug.ScreenHostActivity
import com.galeriara.ui.gallery.GalleryScreen
import com.galeriara.ui.gallery.GalleryViewModel
import com.galeriara.ui.theme.GaleriAraTheme
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * The A15 visible-result protocol (90 test queries, 3 times each, seed 42, after 5 development warm-ups; first
 * result item visible in the accessibility tree) repeated for the current version. The real GalleryScreen,
 * GalleryViewModel and SearchEngine run over the 200 controlled photos in a separate database, inside an empty
 * debug activity; the app's own start-up indexing of the personal gallery is cancelled so it does not compete for
 * the CPU.
 * Also times 20 "find similar" searches. Needs files/models/evaluation.zip.
 */
class CurrentVersionScreenTest {
    private fun now() = System.nanoTime()
    private fun elapsed(start: Long) = (now() - start) / 1e6

    @Test fun measureVisibleSearches() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as GalleryApplication
        val output = File(app.filesDir, "current").apply { mkdirs() }
        val report = JSONObject().put("api", Build.VERSION.SDK_INT).put("device", Build.MODEL)
            .put("model_revision", MultilingualClipProfile.identity.revision).put("poll_interval_ms", 25)
            .put("ui_observation", "First visible result item in accessibility tree; image decode completion is not observed")
        assertEquals(ModelState.Ready, app.models.ensureReady())
        val vocabulary = app.concepts.vocabulary()
        app.search.release()

        val metadata = ContentPhotoMetadataReader(app.contentResolver)
        val fixtures = File(app.cacheDir, "a09-fixtures").apply { mkdirs() }
        val files = mutableListOf<File>()
        val photos = mutableListOf<PhotoEntity>()
        val queries: List<JSONObject>
        ZipFile(File(app.filesDir, "models/evaluation.zip")).use { archive ->
            val rows = archive.getInputStream(archive.getEntry("images.jsonl")).bufferedReader().readLines().map { JSONObject(it) }
            queries = archive.getInputStream(archive.getEntry("queries.jsonl")).bufferedReader().readLines().map { JSONObject(it) }
            for (row in rows) {
                val id = row.getString("image_id")
                require(id.matches(Regex("[0-9a-f]{16}")))
                val file = File(fixtures, "a15-$id.jpg")
                archive.getInputStream(archive.getEntry("$id.jpg")).use { source -> file.outputStream().use { source.copyTo(it) } }
                files.add(file)
                photos.add(metadata.read("content://com.galeriara.a09test/" + file.name))
            }
        }
        assertEquals(200, photos.size)
        val prefix = "a15-"
        assertTrue(photos.all { it.name.startsWith(prefix) })

        app.deleteDatabase("current-ui.db")
        val db = Room.databaseBuilder(app, GalleryDatabase::class.java, "current-ui.db").build()
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val displayLock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "GaleriAra:CurrentScreen")
        var activity: ScreenHostActivity? = null
        var launcher: android.app.Activity? = null
        try {
            // As in A15: the activity is opened (screen kept on) before the long work, so the phone cannot lock.
            displayLock.acquire(30 * 60 * 1000L)
            // Some systems (MIUI) refuse activities started while the app is in the background, so the app's
            // own launcher screen is opened first. Its start-up indexing of the personal gallery is cancelled
            // and checked again after the measurement.
            launcher = instrumentation.startActivitySync(Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            activity = instrumentation.startActivitySync(Intent(app, ScreenHostActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ScreenHostActivity
            Thread.sleep(2000)
            val work = WorkManager.getInstance(app)
            work.cancelUniqueWork(GalleryIndexWork.NAME).result.get()
            work.cancelUniqueWork(GalleryIndexWork.OBSERVER).result.get()
            ClipImageEncoder.open(app.models.visualModel(), app.contentResolver).use { encoder ->
                assertEquals(200, IncrementalPhotoIndexer(db, encoder, metadata, vocabulary).run(photos).indexedUris.size)
            }
            val visible = photos.associateBy { it.uri }
            val engine = SearchEngine(db, { visible }, app.models, app.concepts, app.scope)
            lateinit var viewModel: GalleryViewModel
            instrumentation.runOnMainSync {
                viewModel = GalleryViewModel({ photos }, { engine.search(it) }, { engine.topTags() },
                    findSimilar = { engine.similarTo(it) })
                viewModel.refresh(GalleryAccess.FULL)
                activity!!.setContent {
                    GaleriAraTheme {
                        val state by viewModel.state.collectAsState()
                        GalleryScreen(state, {}, {}, {}, viewModel::editQuery, viewModel::submit, false, null, {},
                            photoTags = { engine.tagsFor(it) }, onFindSimilar = viewModel::searchSimilar)
                    }
                }
            }
            val screen = DeviceSearchScreen()
            screen.waitNode { it.isEditable }
            fun waitResults(header: String) {
                screen.waitNode { it.text?.toString() == header }
                screen.waitNode { it.isVisibleToUser && it.contentDescription?.toString()?.startsWith(prefix) == true }
            }
            fun clear() {
                // Similar-photo results are left with "Galeriye dön", as a user would; text results by emptying the field.
                if (screen.find { it.text?.toString() == "Benzer fotoğraflar" } != null) screen.click("Galeriye dön")
                else screen.query("")
                val deadline = System.currentTimeMillis() + 10000
                while (screen.find { it.text?.toString() == "Arama sonuçları" || it.text?.toString() == "Benzer fotoğraflar" } != null) {
                    check(System.currentTimeMillis() < deadline)
                    Thread.sleep(25)
                }
            }
            val uiTimes = JSONArray()
            fun submit(query: JSONObject, order: Int?) {
                clear()
                screen.query(query.getString("text"))
                screen.waitNode { it.isEditable && it.text?.toString()?.contains(query.getString("text")) == true }
                val started = now()
                screen.click("Ara")
                waitResults("Arama sonuçları")
                if (order != null) uiTimes.put(JSONObject().put("query_id", query.getString("query_id"))
                    .put("order", order).put("duration_ms", elapsed(started)))
            }
            queries.filter { it.getString("split") == "dev" }.take(5).forEach { submit(it, null) }
            val sequence = queries.filter { it.getString("split") == "test" }.flatMap { q -> List(3) { q } }.shuffled(kotlin.random.Random(42))
            assertEquals(90, sequence.size)
            sequence.forEachIndexed { index, query -> submit(query, index) }
            report.put("ui_times", uiTimes)

            val similarTimes = JSONArray()
            for (photo in photos.take(20)) {
                clear()
                val started = now()
                instrumentation.runOnMainSync { viewModel.searchSimilar(photo) }
                waitResults("Benzer fotoğraflar")
                similarTimes.put(JSONObject().put("source", photo.name).put("duration_ms", elapsed(started)))
            }
            report.put("similar_ui_times", similarTimes)
            val indexRuns = WorkManager.getInstance(app).getWorkInfosForUniqueWork(GalleryIndexWork.NAME).get()
            report.put("personal_index_work_after_measurement", JSONArray(indexRuns.map { it.state.name }))
            report.put("status", "passed").put("warmup_queries", 5).put("ui_samples", 90).put("similar_samples", 20)
        } finally {
            activity?.let { host -> instrumentation.runOnMainSync { host.finish() } }
            launcher?.let { main -> instrumentation.runOnMainSync { main.finish() } }
            if (displayLock.isHeld) displayLock.release()
            File(output, "screen.json").writeText(report.toString(2))
            db.close()
            app.deleteDatabase("current-ui.db")
            files.forEach { it.delete() }
        }
    }
}
