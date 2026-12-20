package com.galeriara

import android.app.Application
import android.content.ComponentCallbacks2
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.room.Room
import androidx.work.WorkManager
import com.galeriara.data.GalleryAccess
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.GalleryRepository
import com.galeriara.data.MediaStoreGallery
import com.galeriara.data.PhotoEntity
import com.galeriara.data.galleryAccess
import com.galeriara.data.indexing.GalleryIndexWork
import com.galeriara.data.models.ModelManager
import com.galeriara.data.models.ModelState
import com.galeriara.data.search.ConceptRepository
import com.galeriara.data.search.SearchEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class GalleryApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database by lazy {
        Room.databaseBuilder(this, GalleryDatabase::class.java, "gallery.db")
            .addMigrations(GalleryDatabase.MIGRATION_1_2)
            .build()
    }
    private val media by lazy { MediaStoreGallery(this) }
    val gallery by lazy { GalleryRepository(media, database) }
    val models by lazy { ModelManager(this) }
    val concepts by lazy { ConceptRepository(assets) }
    val search by lazy { SearchEngine(database, gallery::snapshot, models, concepts, scope) }
    private var pendingRefresh: Job? = null

    override fun onCreate() {
        super.onCreate()
        // Map (and, once per APK version, verify) the bundled models while the gallery screen loads.
        scope.launch {
            if (models.ensureReady() == ModelState.Ready) search.warmUp()
        }
        contentResolver.registerContentObserver(media.collection, true, object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onGalleryChanged()
        })
    }

    /** Debounced: a camera burst or a copy of many files results in a single rescan and indexing pass. */
    private fun onGalleryChanged() {
        if (galleryAccess() == GalleryAccess.DENIED) return
        pendingRefresh?.cancel()
        pendingRefresh = scope.launch {
            delay(1_500)
            runCatching { gallery.refresh() }
            if (models.state.value == ModelState.Ready) {
                GalleryIndexWork.startAutomatically(this@GalleryApplication, WorkManager.getInstance(this@GalleryApplication))
            }
        }
    }

    /** Confident matches only; kept for the device measurement tests. */
    suspend fun searchGallery(query: String): List<PhotoEntity> = search.searchPhotos(query)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) search.release()
    }
}
