package com.galeriara.ui.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.galeriara.data.GalleryAccess
import com.galeriara.ui.gallery.components.GalleryAccessCard
import com.galeriara.ui.gallery.components.PhotoGrid
import com.galeriara.ui.gallery.components.PhotoPreviewDialog

@Composable
fun GalleryScreen(
    state: GalleryUiState,
    onRequestAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    indexing: Boolean,
    indexError: String?,
    onIndex: () -> Unit,
) {
    var selectedUri by remember { mutableStateOf<String?>(null) }
    val showingSearch = state.searching || state.results != null || state.searchError != null
    val visiblePhotos = if (showingSearch) state.results.orEmpty() else state.photos
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val submit = { keyboard?.hide(); onSearch() }
    LaunchedEffect(visiblePhotos) {
        if (visiblePhotos.none { it.uri == selectedUri }) selectedUri = null
    }

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(20.dp))
            Text("GaleriAra", style = MaterialTheme.typography.headlineLarge)
            Text("Fotoğraflarına kendi kelimelerinle ulaş.", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(20.dp))
            GalleryAccessCard(
                access = state.access,
                photoCount = state.photos.size,
                onRequestAccess = onRequestAccess,
                onOpenSettings = onOpenSettings,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                enabled = state.access != GalleryAccess.DENIED,
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { submit() }),
                trailingIcon = {
                    TextButton(onClick = submit, enabled = state.query.isNotBlank() && !state.searching && state.access != GalleryAccess.DENIED) {
                        Text("Ara")
                    }
                },
                label = { Text("Örn. sahilde gün batımı") },
                modifier = Modifier.fillMaxWidth(),
            )
            state.searchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.results?.isEmpty() == true) Text("Aranabilir fotoğraf bulunamadı. Fotoğrafları indeksleyip yeniden deneyin.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (showingSearch) "Arama sonuçları" else "Fotoğrafların",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 10.dp),
                )
                if (showingSearch) TextButton(onClick = { onQueryChange("") }) { Text("Galeriye dön") }
                else TextButton(
                    onClick = onRefresh,
                    enabled = !state.loading && state.access != GalleryAccess.DENIED,
                ) { Text("Yenile") }
            }
            TextButton(onClick = onIndex, enabled = indexing || state.access != GalleryAccess.DENIED) {
                Text(if (indexing) "İndekslemeyi iptal et" else "Fotoğrafları indeksle")
            }
            indexError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.loading || state.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!showingSearch && !state.loading && state.photos.isEmpty() && state.access != GalleryAccess.DENIED) {
                Text("Erişilebilir fotoğraf bulunamadı. Seçimini değiştirebilirsin.")
            }
            PhotoGrid(
                photos = visiblePhotos,
                onPhotoClick = { selectedUri = it },
                modifier = Modifier.weight(1f),
            )
        }
    }

    selectedUri?.let { uri ->
        PhotoPreviewDialog(uri = uri, onDismiss = { selectedUri = null })
    }
}
