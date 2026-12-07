package com.galeriara.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class GalleryViewModel(
    private val loadGallery: suspend () -> List<PhotoEntity>,
    private val search: suspend (String) -> List<PhotoEntity>,
) : ViewModel() {
    private val mutableState = MutableStateFlow(GalleryUiState())
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null

    private var searchJob: Job? = null

    fun editQuery(query: String) {
        if (query == state.value.query) return
        searchJob?.cancel()
        mutableState.update { it.copy(query = query, results = null, searchError = null, searching = false) }
    }

    fun submit() {
        val current = state.value
        if (current.query.isBlank() || current.searching || current.access == GalleryAccess.DENIED) return
        mutableState.update { it.copy(searching = true, results = null, searchError = null) }
        searchJob = viewModelScope.launch {
            try {
                val photos = search(current.query.trim())
                ensureActive()
                mutableState.update { it.copy(searching = false, results = photos) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                val message = when (failure) {
                    is java.io.FileNotFoundException -> "Metin modeli eksik. Arama için model dosyalarını yükleyin."
                    is SecurityException -> "Galeri izni değişti. Erişim ayarlarını kontrol edin."
                    else -> "Arama tamamlanamadı. Modeli ve galeri erişimini kontrol edip yeniden deneyin."
                }
                mutableState.update { it.copy(searching = false, searchError = message) }
            }
        }
    }

    fun refresh(access: GalleryAccess) {
        searchJob?.cancel()
        refreshJob?.cancel()
        mutableState.value = GalleryUiState(access = access, loading = access != GalleryAccess.DENIED)
        if (access == GalleryAccess.DENIED) return
        refreshJob = viewModelScope.launch {
            try {
                val photos = loadGallery()
                mutableState.update { it.copy(photos = photos, loading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                mutableState.value = GalleryUiState(error = "Galeri izni değişti. Yeniden erişim verin.")
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, error = "Galeri okunamadı. Yeniden deneyin.") }
            }
        }
    }
}
