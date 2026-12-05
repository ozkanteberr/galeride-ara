package com.galeriara.data.indexing

import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.galeriara.GalleryApplication
import com.galeriara.data.encoding.MultilingualClipProfile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class GalleryIndexWorkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as GalleryApplication
    private val manager get() = WorkManager.getInstance(app)

    @Test fun duplicateIsKeptAndCancelledWorkCanBeScheduledAgain() {
        fun delayed() = OneTimeWorkRequestBuilder<GalleryIndexWorker>().setInitialDelay(1, TimeUnit.DAYS).build()
        val first = delayed()
        val duplicate = delayed()
        val restart = delayed()
        try {
            GalleryIndexWork.enqueue(manager, first).result.get(10, TimeUnit.SECONDS)
            GalleryIndexWork.enqueue(manager, duplicate).result.get(10, TimeUnit.SECONDS)
            assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoById(first.id).get()!!.state)
            assertNull(manager.getWorkInfoById(duplicate.id).get())
            GalleryIndexWork.cancel(manager).result.get()
            assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfoById(first.id).get()!!.state)
            GalleryIndexWork.enqueue(manager, restart).result.get()
            assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoById(restart.id).get()!!.state)
        } finally {
            GalleryIndexWork.cancel(manager).result.get()
        }
    }

    @Test fun realWorkerIndexesFixtureAndSkipsItOnRestart() = runBlocking<Unit> {
        // Explicit opt-in: this runs the normal worker against the emulator's accessible gallery.
        assumeTrue(InstrumentationRegistry.getArguments().getString("a11Fixture") == "true")
        val resolver = app.contentResolver
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "galeriara-worker-test.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        }))
        suspend fun runWorker(): WorkInfo {
            val request = OneTimeWorkRequestBuilder<GalleryIndexWorker>().build()
            GalleryIndexWork.enqueue(manager, request).result.get()
            return withTimeout(180000) {
                var info = manager.getWorkInfoById(request.id).get()!!
                while (!info.state.isFinished) {
                    delay(100)
                    info = manager.getWorkInfoById(request.id).get()!!
                }
                assertEquals(info.outputData.toString(), WorkInfo.State.SUCCEEDED, info.state)
                info
            }
        }
        try {
            instrumentation.context.assets.open("a05/a05-pattern.png").use { input ->
                checkNotNull(resolver.openOutputStream(uri)).use { input.copyTo(it) }
            }
            assertTrue(runWorker().outputData.getInt("indexed", 0) >= 1)
            val model = MultilingualClipProfile.identity
            val id = android.content.ContentUris.parseId(uri)
            val photo = app.database.photos().all().single { android.content.ContentUris.parseId(android.net.Uri.parse(it.uri)) == id }
            assertNotNull(app.database.embeddings().find(photo.uri, model.id, model.revision))
            val second = runWorker()
            assertEquals(0, second.outputData.getInt("indexed", -1))
            assertTrue(second.outputData.getInt("skipped", 0) >= 1)
        } finally {
            GalleryIndexWork.cancel(manager).result.get()
            resolver.delete(uri, null, null)
        }
    }
}
