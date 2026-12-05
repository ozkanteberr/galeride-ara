package com.galeriara.data.vectors

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.core.*
import com.galeriara.data.*
import com.galeriara.data.encoding.MultilingualClipProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AccessibleSearchVectorsTest {
    @Test fun deletedMediaStorePhotoImmediatelyLeavesSearchCandidates() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        org.junit.Assume.assumeTrue(context.galleryAccess() == GalleryAccess.FULL)
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "galeriara-a12.png")
            if (android.os.Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
        }
        val db = Room.inMemoryDatabaseBuilder(context, GalleryDatabase::class.java).build()
        try {
            val uri = checkNotNull(resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            var deleted = false
            try {
                instrumentation.context.assets.open("a05/a05-pattern.png").use { source ->
                    checkNotNull(resolver.openOutputStream(uri)).use { source.copyTo(it) }
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val publish = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    assertEquals(1, resolver.update(uri, publish, null, null))
                }
                val gallery = MediaStoreGallery(context)
                val id = android.content.ContentUris.parseId(uri)
                val photo = gallery.scan().single { android.content.ContentUris.parseId(android.net.Uri.parse(it.uri)) == id }
                val model = MultilingualClipProfile.identity
                db.photos().upsert(photo)
                val repository = RoomVectorRepository(db)
                repository.save(photo.uri, Embedding(model, FloatArray(model.dimensions).apply { this[0] = 1f }))
                val candidates = AccessibleSearchVectors(db, gallery::scan)
                assertEquals(photo.uri, candidates.load(model).single().uri)
                deleted = resolver.delete(uri, null, null) == 1
                assertTrue(deleted)
                assertTrue(candidates.load(model).isEmpty())
                assertEquals(photo.uri, repository.load(model).single().uri)
            } finally {
                if (!deleted) resolver.delete(uri, null, null)
            }
        } finally {
            db.close()
        }
    }

    @Test fun scansEachQueryAndFiltersBeforeTopK() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, GalleryDatabase::class.java).build()
        try {
            val model = MultilingualClipProfile.identity
            val encoder = object : QueryEncoder {
                override val model = MultilingualClipProfile.identity
                override suspend fun encodeTurkish(query: String) =
                    Embedding(model, FloatArray(model.dimensions).apply { this[0] = 1f })
            }
            val photos = listOf("first", "second", "obsolete").map {
                PhotoEntity("content://test/$it", it, 10, 30)
            }
            val (first, second, obsolete) = photos
            val repo = RoomVectorRepository(db)
            for (photo in photos) {
                db.photos().upsert(photo)
                val version = if (photo == obsolete) model.copy(revision = "old") else model
                val values = FloatArray(model.dimensions)
                values[if (photo == second) 1 else 0] = 1f
                repo.save(photo.uri, Embedding(version, values))
            }
            var visible = photos
            var denied = false
            val search = SearchPhotos(encoder, AccessibleSearchVectors(db) {
                if (denied) throw SecurityException("Access revoked")
                visible
            })
            assertEquals(listOf(first.uri, second.uri), search("kedi").map { it.uri })
            visible = listOf(second.copy(name = "renamed"), obsolete)
            assertEquals(second.uri, search("kedi", 1).single().uri)
            visible = listOf(second.copy(sizeBytes = 31), obsolete)
            assertTrue(search("kedi").isEmpty())
            visible = emptyList()
            assertTrue(search("kedi").isEmpty())
            denied = true
            try {
                search("kedi")
                fail("Expected scan failure")
            } catch (_: SecurityException) { }
            assertEquals(3, db.photos().all().size)
            assertEquals(2, repo.load(model).size)
        } finally {
            db.close()
        }
    }
}
