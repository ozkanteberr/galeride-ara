package com.galeriara.data.indexing

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.galeriara.GalleryApplication
import com.galeriara.data.encoding.ClipImageEncoder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object GalleryIndexWork {
    const val NAME = "gallery-photo-index"

    fun start(manager: WorkManager) = enqueue(manager, OneTimeWorkRequestBuilder<GalleryIndexWorker>().build())

    internal fun enqueue(manager: WorkManager, request: OneTimeWorkRequest) =
        manager.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)

    fun cancel(manager: WorkManager) = manager.cancelUniqueWork(NAME)
}

class GalleryIndexWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as GalleryApplication
        try {
            val photos = app.gallery.refresh()
            if (photos.isEmpty()) return@withContext Result.success()
            val model = File(app.filesDir, "models/visual.onnx")
            if (!model.isFile) return@withContext Result.failure(workDataOf("error" to "Görsel model yüklü değil."))
            ClipImageEncoder.open(model, app.contentResolver).use { encoder ->
                val result = IncrementalPhotoIndexer(app.database, encoder, ContentPhotoMetadataReader(app.contentResolver)).run(photos)
                Result.success(workDataOf("indexed" to result.indexedUris.size, "skipped" to result.skippedUris.size))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.e("GalleryIndexWorker", "Gallery indexing failed", failure)
            Result.failure(workDataOf("error" to "İndeksleme tamamlanamadı. Galeri iznini ve model dosyasını kontrol edin."))
        }
    }
}
