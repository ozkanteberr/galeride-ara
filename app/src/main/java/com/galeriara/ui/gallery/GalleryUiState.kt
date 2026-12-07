package com.galeriara.ui.gallery

import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity

data class GalleryUiState(
    val access: GalleryAccess = GalleryAccess.DENIED,
    val photos: List<PhotoEntity> = emptyList(),
    val loading: Boolean = false,
    val query: String = "",
    val searching: Boolean = false,
    val results: List<PhotoEntity>? = null,
    val searchError: String? = null,
    val error: String? = null,
)
