package com.galeriara.data.indexing

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.room.withTransaction
import com.galeriara.core.ImageEncoder
import com.galeriara.core.IndexedPhoto
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.PhotoEntity
import com.galeriara.data.vectors.RoomVectorRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

fun interface PhotoMetadataReader { suspend fun read(uri: String): PhotoEntity }

class ContentPhotoMetadataReader(private val resolver: ContentResolver) : PhotoMetadataReader {
    override suspend fun read(uri: String): PhotoEntity = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        require(parsed.scheme == "content")
        resolver.query(parsed, arrayOf(MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.SIZE), null, null, null)?.use {
            check(it.moveToFirst()) { "Photo is no longer accessible" }
            check(!it.isNull(1) && !it.isNull(2)) { "Photo metadata is incomplete" }
            PhotoEntity(uri, it.getString(0) ?: "Fotoğraf", it.getLong(1), it.getLong(2)).also { p ->
                require(p.modifiedSeconds >= 0 && p.sizeBytes >= 0)
            }
        } ?: error("Photo metadata could not be read")
    }
}

/** No automatic scan/worker. Caller owns the encoder and database. */
class SinglePhotoIndexer(private val db: GalleryDatabase, private val encoder: ImageEncoder,
    private val metadata: PhotoMetadataReader) {
    suspend fun index(uri: String): IndexedPhoto {
        require(uri.isNotBlank())
        val before = metadata.read(uri)
        require(before.uri == uri)
        val catalogBefore = db.photos().find(uri)
        val embedding = encoder.encodeImage(uri)
        require(embedding.model == encoder.model) { "Image encoder returned a different model identity" }
        val after = metadata.read(uri)
        check(before == after) { "Photo changed while encoding; retry required" }
        currentCoroutineContext().ensureActive()
        db.withTransaction {
            check(db.photos().find(uri) == catalogBefore) { "Catalogue changed while encoding; retry required" }
            if (catalogBefore != null && (catalogBefore.modifiedSeconds != after.modifiedSeconds ||
                    catalogBefore.sizeBytes != after.sizeBytes)) db.photos().invalidate(uri)
            db.photos().upsert(after)
            RoomVectorRepository(db).save(uri, embedding)
            currentCoroutineContext().ensureActive()
        }
        return IndexedPhoto(uri, embedding)
    }
}
