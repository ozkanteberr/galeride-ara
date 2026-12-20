package com.galeriara.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.galeriara.data.GalleryAccess
import com.galeriara.data.LabelCount
import com.galeriara.data.PhotoEntity
import com.galeriara.data.search.PhotoNotIndexedException
import com.galeriara.data.search.SearchOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class GalleryViewModel(
    private val loadGallery: suspend () -> List<PhotoEntity>,
    private val search: suspend (String) -> SearchOutcome,
    private val loadTopTags: suspend () -> List<LabelCount> = { emptyList() },
    /** Scans made elsewhere (MediaStore observer, indexing worker) also update the grid. */
    photoUpdates: Flow<List<PhotoEntity>?> = emptyFlow(),
    /** "Find similar photos" with the stored vector of a photo. */
    private val findSimilar: suspend (PhotoEntity) -> SearchOutcome = { throw UnsupportedOperationException() },
) : ViewModel() {
    private val mutableState = MutableStateFlow(GalleryUiState())
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            photoUpdates.filterNotNull().collect { photos ->
                mutableState.update { if (it.access == GalleryAccess.DENIED) it else it.copy(photos = photos, loading = false) }
            }
        }
    }

    fun editQuery(query: String) {
        if (query == state.value.query && state.value.similarTo == null) return
        searchJob?.cancel()
        mutableState.update {
            it.copy(query = query, similarTo = null, outcome = null, showMore = false, searchError = null, searching = false)
        }
    }

    /** Leaves text or similar-photo results and shows the whole gallery again (back key and back arrow). */
    fun backToGallery() {
        searchJob?.cancel()
        mutableState.update {
            it.copy(query = "", similarTo = null, outcome = null, showMore = false, searchError = null, searching = false)
        }
    }

    /** Fills the field and searches at once (suggestion and tag chips). */
    fun searchFor(query: String) {
        editQuery(query)
        submit()
    }

    fun toggleMore() = mutableState.update { it.copy(showMore = !it.showMore) }

    fun submit() {
        val current = state.value
        if (current.query.isBlank() || current.searching || current.access == GalleryAccess.DENIED) return
        mutableState.update { it.copy(similarTo = null, searching = true, outcome = null, showMore = false, searchError = null) }
        launchSearch { search(current.query.trim()) }
    }

    /** Shows the photos that look like [photo] (button in the photo preview). */
    fun searchSimilar(photo: PhotoEntity) {
        if (state.value.access == GalleryAccess.DENIED) return
        searchJob?.cancel()
        mutableState.update {
            it.copy(query = "", similarTo = photo, searching = true, outcome = null, showMore = false, searchError = null)
        }
        launchSearch { findSimilar(photo) }
    }

    private fun launchSearch(block: suspend () -> SearchOutcome) {
        searchJob = viewModelScope.launch {
            try {
                val outcome = block()
                ensureActive()
                // No confident match: show the nearest candidates directly instead of an empty page.
                mutableState.update { it.copy(searching = false, outcome = outcome, showMore = outcome.best.isEmpty()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                val message = when (failure) {
                    is PhotoNotIndexedException -> "Bu fotoğraf henüz aramaya hazırlanmadı. Hazırlık bitince yeniden deneyin."
                    is java.io.FileNotFoundException -> "Metin modeli hazır değil. Model kurulumu bitince yeniden deneyin."
                    is SecurityException -> "Galeri izni değişti. Erişim ayarlarını kontrol edin."
                    else -> "Arama tamamlanamadı. Lütfen yeniden deneyin."
                }
                mutableState.update { it.copy(searching = false, searchError = message) }
            }
        }
    }

    /**
     * Rescans the gallery. The query and the shown results are kept (returning from the photo picker or
     * the settings screen must not wipe the search); only a revoked permission clears them.
     */
    fun refresh(access: GalleryAccess) {
        refreshJob?.cancel()
        if (access == GalleryAccess.DENIED) {
            searchJob?.cancel()
            mutableState.value = GalleryUiState(access = access)
            return
        }
        mutableState.update { it.copy(access = access, loading = it.photos.isEmpty(), error = null) }
        refreshJob = viewModelScope.launch {
            try {
                val photos = loadGallery()
                mutableState.update { it.copy(photos = photos, loading = false) }
                reloadTags()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                mutableState.value = GalleryUiState(error = "Galeri izni değişti. Yeniden erişim verin.")
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, error = "Galeri okunamadı. Yeniden deneyin.") }
            }
        }
    }

    /** Called after an indexing run: new tags may exist and a shown search may now have more photos. */
    fun onIndexChanged() {
        viewModelScope.launch {
            reloadTags()
            val current = state.value
            if (current.outcome != null && !current.searching) {
                val similar = current.similarTo
                runCatching { if (similar != null) findSimilar(similar) else search(current.query.trim()) }.getOrNull()?.let { outcome ->
                    mutableState.update {
                        if (it.query == current.query && it.similarTo == similar) it.copy(outcome = outcome) else it
                    }
                }
            }
        }
    }

    private suspend fun reloadTags() {
        val tags = runCatching { loadTopTags() }.getOrDefault(emptyList())
        mutableState.update { it.copy(topTags = tags) }
    }
}
