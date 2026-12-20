package com.galeriara.data.indexing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.galeriara.GalleryApplication
import com.galeriara.R
import com.galeriara.core.ConceptVocabulary
import com.galeriara.data.GalleryAccess
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.PhotoTagEntity
import com.galeriara.data.encoding.ClipImageEncoder
import com.galeriara.data.encoding.MultilingualClipProfile
import com.galeriara.data.galleryAccess
import com.galeriara.data.vectors.RoomVectorRepository
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

object GalleryIndexWork {
    const val NAME = "gallery-photo-index"
    const val OBSERVER = "gallery-photo-observer"
    const val PROGRESS_DONE = "done"
    const val PROGRESS_TOTAL = "total"

    fun start(manager: WorkManager) = enqueue(manager, OneTimeWorkRequestBuilder<GalleryIndexWorker>().build())

    internal fun enqueue(manager: WorkManager, request: OneTimeWorkRequest) =
        manager.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)

    fun cancel(manager: WorkManager) = manager.cancelUniqueWork(NAME)

    /** Automatic starts (app start, new photos) respect the user's pause. */
    fun startAutomatically(context: Context, manager: WorkManager) {
        if (!IndexingPause.isPaused(context)) start(manager)
    }

    /** The user's pause: stops the running pass and keeps automatic starts off until [resume]. */
    fun pause(context: Context, manager: WorkManager) {
        IndexingPause.set(context, true)
        cancel(manager)
    }

    fun resume(context: Context, manager: WorkManager) {
        IndexingPause.set(context, false)
        start(manager)
    }

    /** Wakes up when MediaStore images change, even when the app is closed, and indexes new photos. */
    fun observeNewPhotos(manager: WorkManager) {
        manager.enqueueUniqueWork(OBSERVER, ExistingWorkPolicy.KEEP, observerRequest())
    }

    internal fun observerRequest() = OneTimeWorkRequestBuilder<NewPhotoTriggerWorker>().setConstraints(
        Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(10))
            .setTriggerContentMaxDelay(Duration.ofMinutes(2))
            .build(),
    ).build()
}

/**
 * "Duraklat" is a lasting choice: without it a paused run would start again with the next new photo or the
 * next app start. Stored on disk so it survives the app being closed.
 */
object IndexingPause {
    private const val PREFS = "indexing"
    private const val KEY = "paused"
    private val paused = MutableStateFlow(false)
    @Volatile private var loaded = false

    fun state(context: Context): StateFlow<Boolean> {
        load(context)
        return paused.asStateFlow()
    }

    fun isPaused(context: Context): Boolean {
        load(context)
        return paused.value
    }

    fun set(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY, value).apply()
        paused.value = value
        loaded = true
    }

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (!loaded) {
                paused.value = prefs(context).getBoolean(KEY, false)
                loaded = true
            }
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Content-URI trigger requests fire once; this worker starts indexing and re-arms the trigger. */
class NewPhotoTriggerWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val manager = WorkManager.getInstance(applicationContext)
        if (applicationContext.galleryAccess() != GalleryAccess.DENIED) GalleryIndexWork.startAutomatically(applicationContext, manager)
        // Trigger requests fire once: append the next one, which waits for the next MediaStore change.
        manager.enqueueUniqueWork(GalleryIndexWork.OBSERVER, ExistingWorkPolicy.APPEND_OR_REPLACE,
            GalleryIndexWork.observerRequest())
        return Result.success()
    }
}

/** Writes missing Turkish concept tags for photos that already have a current vector (e.g. after an update). */
internal suspend fun backfillTags(db: GalleryDatabase, vocabulary: ConceptVocabulary): Int {
    db.tags().deleteOtherVersions(vocabulary.version)
    val model = vocabulary.model
    val missing = db.tags().untagged(model.id, model.revision, vocabulary.version)
    if (missing.isEmpty()) return 0
    val vectors = RoomVectorRepository(db).load(model).associateBy { it.uri }
    var written = 0
    for (chunk in missing.chunked(250)) {
        db.withTransaction {
            for (uri in chunk) {
                val embedding = vectors[uri]?.embedding ?: continue
                db.tags().upsertAll(vocabulary.tag(embedding).map { PhotoTagEntity(uri, vocabulary.version, it.label, it.score) })
                written++
            }
        }
    }
    return written
}

class GalleryIndexWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val notifications = context.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as GalleryApplication
        try {
            app.models.requireReady()
            val vocabulary = app.concepts.vocabulary()
            backfillTags(app.database, vocabulary)
            val metadata = ContentPhotoMetadataReader(app.contentResolver)
            var indexed = 0; var skipped = 0
            val unsupported = mutableListOf<UnsupportedPhoto>()
            var encoder: ClipImageEncoder? = null
            try {
                // Photos added while a pass is running are picked up by the next pass (bounded).
                for (pass in 0 until 3) {
                    val photos = app.gallery.refresh()
                    val planned = IncrementalIndexPlanner(app.database).plan(photos, MultilingualClipProfile.identity)
                    if (pass == 0) skipped = planned.skippedUris.size
                    val failed = unsupported.mapTo(HashSet()) { it.uri }
                    val plan = planned.copy(pending = planned.pending.filterNot { it.photo.uri in failed })
                    if (plan.pending.isEmpty()) break
                    foreground(0, plan.pending.size)
                    // The ~176 MB visual session is opened only when there is work to do.
                    val opened = encoder ?: ClipImageEncoder.open(app.models.visualModel(), app.contentResolver).also { encoder = it }
                    val result = IncrementalPhotoIndexer(app.database, opened, metadata, vocabulary).run(photos, plan) { done, total ->
                        setProgress(workDataOf(GalleryIndexWork.PROGRESS_DONE to done, GalleryIndexWork.PROGRESS_TOTAL to total))
                        if (done % 5 == 0 || done == total) foreground(done, total)
                    }
                    indexed += result.indexedUris.size
                    unsupported += result.unsupportedPhotos
                }
            } finally {
                encoder?.close()
            }
            val reasons = unsupported.groupingBy { it.reason }.eachCount()
            val summary = buildString {
                append(if (indexed == 0) "Tüm fotoğraflar aramaya hazır." else "$indexed yeni fotoğraf aramaya eklendi.")
                if (unsupported.isNotEmpty()) {
                    append("\n${unsupported.size} fotoğraf desteklenmediği için atlandı.")
                    reasons.forEach { (reason, count) -> append("\n${reason.description}: $count") }
                }
            }
            Result.success(workDataOf("indexed" to indexed, "skipped" to skipped,
                "unsupported" to unsupported.size, "summary" to summary))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.e("GalleryIndexWorker", "Gallery indexing failed", failure)
            Result.failure(workDataOf("error" to when (failure) {
                is SecurityException -> "Galeri izni olmadan fotoğraflar hazırlanamaz."
                is java.io.FileNotFoundException -> "Model dosyaları hazır değil."
                else -> "Fotoğraflar hazırlanamadı. Lütfen tekrar deneyin."
            }))
        }
    }

    /** Long runs continue as a visible foreground job; if the system refuses (background start), work continues. */
    private suspend fun foreground(done: Int, total: Int) {
        runCatching { setForeground(foregroundInfo(done, total)) }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0)

    private fun foregroundInfo(done: Int, total: Int): ForegroundInfo {
        if (notifications.getNotificationChannel(CHANNEL) == null) {
            notifications.createNotificationChannel(NotificationChannel(CHANNEL,
                applicationContext.getString(R.string.index_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_index)
            .setContentTitle(applicationContext.getString(R.string.index_notification_title))
            .setContentText(if (total > 0) "$done / $total fotoğraf" else applicationContext.getString(R.string.index_notification_text))
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIFICATION_ID, notification)
    }

    private companion object {
        const val CHANNEL = "indexing"
        const val NOTIFICATION_ID = 41
    }
}
