package com.galeriara

import android.app.Application
import com.galeriara.core.SearchPhotos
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
}
