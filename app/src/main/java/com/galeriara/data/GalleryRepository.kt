package com.galeriara.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Catalog metadata is distinct from a semantic index: scanning never marks a photo as encoded.
 * The latest accessible snapshot is kept in memory so searches do not rescan MediaStore.
 */
class GalleryRepository(private val media: MediaStoreGallery, private val db: GalleryDatabase) {
    private val mutex = Mutex()
    private val visible = MutableStateFlow<List<PhotoEntity>?>(null)

    /** Photos accessible at the last scan, newest first; null before the first scan. */
    val photos: StateFlow<List<PhotoEntity>?> = visible.asStateFlow()

    suspend fun refresh(): List<PhotoEntity> = mutex.withLock {
        val current = try {
            media.scan() // Never reconcile after an incomplete/failed scan.
        } catch (failure: SecurityException) {
            visible.value = emptyList()
            throw failure
        }
        val fullAccess = media.access() == GalleryAccess.FULL
        db.withTransaction {
            val old = db.photos().all().associateBy { it.uri }
            val seen = current.mapTo(HashSet()) { it.uri }
            current.forEach { photo ->
                val previous = old[photo.uri]
                if (previous != null && (previous.modifiedSeconds != photo.modifiedSeconds ||
                        previous.sizeBytes != photo.sizeBytes)) {
                    db.photos().invalidate(photo.uri)
                    db.photos().invalidateTags(photo.uri)
                }
                if (previous != photo) db.photos().upsert(photo)
            }
            // With full access a missing photo was deleted. With "selected photos" access it may only be
            // outside the current selection, so its vector is kept and simply not searched.
            if (fullAccess) old.keys.filterNot { it in seen }.forEach { db.photos().delete(it) }
        }
        visible.value = current
        current
    }

    /** Current accessible photos by URI, scanning once if the gallery has not been read yet. */
    suspend fun snapshot(): Map<String, PhotoEntity> = (visible.value ?: refresh()).associateBy { it.uri }

    fun clear() { visible.value = emptyList() }
}
