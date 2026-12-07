package com.galeriara

import android.app.Application
import java.io.File
import java.io.FileNotFoundException
import com.galeriara.data.encoding.ClipTextFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.galeriara.core.SearchPhotos
import com.galeriara.core.RelevanceFilter
import com.galeriara.data.encoding.ClipQueryEncoder
import com.galeriara.data.vectors.AccessibleSearchVectors
import androidx.room.Room
import com.galeriara.data.GalleryDatabase
import com.galeriara.data.GalleryRepository
import com.galeriara.data.MediaStoreGallery

class GalleryApplication : Application() {
    val database by lazy {
        Room.databaseBuilder(this, GalleryDatabase::class.java, "gallery.db").build()
    }
    private val media by lazy { MediaStoreGallery(this) }
    val gallery by lazy { GalleryRepository(media, database) }

    fun searchPhotos(encoder: ClipQueryEncoder) =
        SearchPhotos(encoder, AccessibleSearchVectors(database, media::scan))

    // UI filter calibrated on A14 development queries; see validation/SEARCH_FILTER.json.
    private val searchRelevance = RelevanceFilter(minimumSimilarity = 0.25f, maximumDropFromBest = 0.03f)

    suspend fun searchGallery(query: String) = withContext(Dispatchers.IO) {
        val directory = File(filesDir, "models")
        val files = ClipTextFiles(File(directory, "text.onnx"), File(directory, "dense.f32"), File(directory, "vocab.txt"))
        if (listOf(files.model, files.dense, files.vocabulary).any { !it.isFile }) {
            throw FileNotFoundException("Metin modeli dosyaları eksik.")
        }
        ClipQueryEncoder.open(files).use { encoder ->
            val hits = searchRelevance.select(searchPhotos(encoder)(query))
            val photos = database.photos().all().associateBy { it.uri }
            hits.mapNotNull { photos[it.uri] }
        }
    }
}
