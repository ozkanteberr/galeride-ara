package com.galeriara.data.vectors

import androidx.room.withTransaction
import com.galeriara.core.IndexedPhoto
import com.galeriara.core.ModelIdentity
import com.galeriara.core.VectorRepository
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.PhotoEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AccessibleSearchVectors(
    private val database: GalleryDatabase,
    private val scan: suspend () -> List<PhotoEntity>,
) : VectorRepository {
    private val vectors = RoomVectorRepository(database)

    override suspend fun load(model: ModelIdentity): List<IndexedPhoto> = withContext(Dispatchers.Default) {
        val visible = scan().associateBy { it.uri }
        database.withTransaction {
            val currentUris = database.photos().all().asSequence().filter { stored ->
                val photo = visible[stored.uri]
                photo != null && photo.modifiedSeconds == stored.modifiedSeconds && photo.sizeBytes == stored.sizeBytes
            }.mapTo(HashSet()) { it.uri }
            // Validate every vector for the selected revision before filtering candidates.
            vectors.load(model).filter { it.uri in currentUris }
        }
    }
}
