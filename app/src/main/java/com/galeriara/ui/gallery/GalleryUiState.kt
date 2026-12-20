package com.galeriara.ui.gallery

import com.galeriara.data.GalleryAccess
import com.galeriara.data.LabelCount
import com.galeriara.data.PhotoEntity
import com.galeriara.data.search.SearchOutcome

data class GalleryUiState(
    val access: GalleryAccess = GalleryAccess.DENIED,
    val photos: List<PhotoEntity> = emptyList(),
    val loading: Boolean = false,
    val query: String = "",
    /** Set while the shown results are "photos similar to this one" instead of a text search. */
    val similarTo: PhotoEntity? = null,
    val searching: Boolean = false,
    val outcome: SearchOutcome? = null,
    val showMore: Boolean = false,
    val searchError: String? = null,
    val error: String? = null,
    val topTags: List<LabelCount> = emptyList(),
) {
    /** Confident matches of the last search, or null when no search is shown. */
    val results: List<PhotoEntity>? get() = outcome?.best?.map { it.photo }
}

/** Background indexing as shown on screen (from WorkManager). */
data class IndexStatus(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val summary: String? = null,
    val error: String? = null,
    val unsupported: Int = 0,
)
