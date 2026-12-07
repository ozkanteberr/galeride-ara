package com.galeriara.ui.gallery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.galeriara.data.GalleryAccess
import com.galeriara.ui.gallery.components.*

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
    indexSummary: String? = null,
    indexUnsupportedCount: Int = 0,
) {
    var selectedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showIndexDetails by remember { mutableStateOf(false) }
    val searching = state.searching || state.results != null || state.searchError != null
    val photos = if (searching) state.results.orEmpty() else state.photos
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val submit = {
        keyboard?.hide()
        onSearch()
    }
    LaunchedEffect(photos) {
        if (photos.none { it.uri == selectedUri }) selectedUri = null
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(color = colors.background) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Galeride Ara", style = MaterialTheme.typography.titleLarge)
                            Text("Fotoğraflarını tarif et", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(GalleryIcons.Options, "Galeri seçenekleri", tint = colors.onSurface)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Galeriyi yenile") }, enabled = !state.loading && state.access != GalleryAccess.DENIED,
                                    onClick = { menu = false; onRefresh() })
                                DropdownMenuItem(text = { Text(if (indexing) "Hazırlamayı iptal et" else "Arama için hazırla") },
                                    enabled = indexing || state.access != GalleryAccess.DENIED,
                                    onClick = { menu = false; onIndex() })
                                DropdownMenuItem(text = { Text("Fotoğraf erişimini değiştir") }, onClick = { menu = false; onRequestAccess() })
                                DropdownMenuItem(text = { Text("Uygulama ayarları") }, onClick = { menu = false; onOpenSettings() })
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .6f))
                }
            }
        },
        bottomBar = {
            Surface(color = colors.background) {
                Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 18.dp, vertical = 12.dp)) {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        placeholder = { Text("Bir fotoğrafı tarif et…", color = colors.onSurfaceVariant) },
                        enabled = state.access != GalleryAccess.DENIED,
                        maxLines = 4,
                        shape = RoundedCornerShape(28.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        trailingIcon = {
                            FilledIconButton(
                                onClick = submit,
                                enabled = state.query.isNotBlank() && !state.searching && state.access != GalleryAccess.DENIED,
                                modifier = Modifier.padding(end = 7.dp).size(42.dp),
                                shape = CircleShape,
                            ) {
                                Icon(GalleryIcons.Send, "Ara", Modifier.size(22.dp))
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface,
                            disabledContainerColor = colors.surfaceVariant,
                            focusedBorderColor = colors.primary, unfocusedBorderColor = colors.outlineVariant,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Arama bu cihazda yapılır.", color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp))
                }
            }
        },
    ) { padding ->
        PhotoGrid(
            photos = photos,
            onPhotoClick = { selectedUri = it },
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            header = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (searching) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = colors.primaryContainer, shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp),
                                modifier = Modifier.widthIn(max = 310.dp)) {
                                Text(state.query, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 18.dp, vertical = 13.dp))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(GalleryIcons.Photo, null, Modifier.size(21.dp), tint = colors.primary)
                            Text("Arama sonuçları", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 9.dp))
                            TextButton(onClick = { onQueryChange("") }) { Text("Galeriye dön") }
                        }
                    } else {
                        Spacer(Modifier.height(16.dp))
                        Text("Bir fotoğrafı nasıl\nhatırlıyorsun?", style = MaterialTheme.typography.headlineLarge)
                        Text("Aklında kalan bir anı, renk ya da yerle başla.", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Sahilde gün batımı", "Çiçekler").forEach { example ->
                                SuggestionChip(onClick = { onQueryChange(example) },
                                    enabled = state.access != GalleryAccess.DENIED,
                                    label = { Text(example) }, shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, colors.outlineVariant))
                            }
                        }
                    }
                    if (state.access != GalleryAccess.FULL) {
                        GalleryAccessCard(state.access, state.photos.size, onRequestAccess, onOpenSettings)
                    }
                    if (indexing) {
                        Surface(color = colors.primaryContainer, shape = RoundedCornerShape(16.dp)) {
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Fotoğraflar hazırlanıyor", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = onIndex) { Text("İptal") }
                            }
                        }
                    }
                    if (!searching && !indexing && indexSummary != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (indexUnsupportedCount > 0) "Galeri hazır · $indexUnsupportedCount fotoğraf atlandı" else "Galeri hazır",
                                modifier = Modifier.weight(1f), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(onClick = { showIndexDetails = true }) { Text("Ayrıntılar") }
                        }
                    }
                    for (error in listOfNotNull(state.searchError, state.error, indexError)) {
                        Surface(color = colors.errorContainer, shape = RoundedCornerShape(16.dp)) {
                            Text(error, Modifier.padding(15.dp), color = colors.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (state.loading || state.searching) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (state.searching) "Fotoğrafların aranıyor…" else "Galeri yükleniyor…", color = colors.onSurfaceVariant)
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary, trackColor = colors.outlineVariant)
                        }
                    }
                    if (state.results?.isEmpty() == true) {
                        Text("Aramana uygun fotoğraf bulunamadı. Farklı bir tarif deneyebilir veya galerini arama için hazırlayabilirsin.", color = colors.onSurfaceVariant)
                        FilledTonalButton(onClick = onIndex, enabled = !indexing) { Text("Fotoğrafları arama için hazırla") }
                    }
                    if (!searching && state.access != GalleryAccess.DENIED) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Fotoğrafların", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text("${state.photos.size} fotoğraf", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        if (!state.loading && state.photos.isEmpty()) {
                            Text("Erişilebilir fotoğraf bulunamadı. Seçimini değiştirebilirsin.", color = colors.onSurfaceVariant)
                        }
                    }
                }
            },
        )
    }
    if (showIndexDetails && indexSummary != null) {
        AlertDialog(
            onDismissRequest = { showIndexDetails = false },
            title = { Text("Galeri hazırlama sonucu") },
            text = { Text(indexSummary) },
            confirmButton = { TextButton(onClick = { showIndexDetails = false }) { Text("Kapat") } },
        )
    }
    selectedUri?.takeIf { uri -> photos.any { it.uri == uri } }?.let { uri ->
        PhotoPreviewDialog(photos, uri, onPhotoChange = { selectedUri = it }, onDismiss = { selectedUri = null })
    }
}
