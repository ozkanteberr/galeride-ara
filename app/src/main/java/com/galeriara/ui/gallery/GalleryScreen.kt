package com.galeriara.ui.gallery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.galeriara.core.TagGuess
import com.galeriara.core.TagGuesses
import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity
import com.galeriara.data.models.ModelState
import com.galeriara.data.search.SearchOutcome
import com.galeriara.ui.gallery.components.*
import java.text.DecimalFormat

private val defaultSuggestions = listOf("Sahilde gün batımı", "Köpek", "Geçen yaz deniz", "Çiçekler", "Karlı dağ", "Doğum günü pastası")

@OptIn(ExperimentalLayoutApi::class)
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
    /** The user paused preparation; automatic starts stay off until they resume it. */
    indexPaused: Boolean = false,
    indexSummary: String? = null,
    indexUnsupportedCount: Int = 0,
    indexProgress: IndexStatus = IndexStatus(running = indexing),
    models: ModelState = ModelState.Ready,
    onSearchFor: (String) -> Unit = { onQueryChange(it); onSearch() },
    onToggleMore: () -> Unit = {},
    photoTags: suspend (String) -> List<TagGuess> = { emptyList() },
    onFindSimilar: ((PhotoEntity) -> Unit)? = null,
    onBackToGallery: () -> Unit = { onQueryChange("") },
) {
    var selectedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showIndexDetails by remember { mutableStateOf(false) }
    val outcome = state.outcome
    val searching = state.searching || outcome != null || state.searchError != null
    val best = outcome?.best.orEmpty().map { it.photo }
    val more = if (state.showMore) outcome?.more.orEmpty().map { it.photo } else emptyList()
    val photos = if (searching) best else state.photos
    val previewPhotos = if (searching) best + more else state.photos
    val scores = remember(outcome) { outcome?.let { (it.best + it.more).associate { r -> r.photo.uri to r } }.orEmpty() }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val submit = {
        keyboard?.hide()
        onSearch()
    }
    LaunchedEffect(previewPhotos) {
        if (previewPhotos.none { it.uri == selectedUri }) selectedUri = null
    }
    // Results and the gallery keep separate scroll positions: going back returns to where the gallery was,
    // and every new search starts at its first result.
    val galleryGrid = rememberLazyGridState()
    val resultGrid = rememberLazyGridState()
    LaunchedEffect(state.query.takeIf { searching }, state.similarTo, outcome == null) { resultGrid.scrollToItem(0) }
    val backToGallery = {
        keyboard?.hide()
        onBackToGallery()
    }
    // The system back key leaves the results first; only the gallery itself closes the app.
    // An open photo preview handles back itself (its dialog closes).
    BackHandler(enabled = searching) { backToGallery() }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(color = colors.background) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = if (searching) 6.dp else 22.dp, end = 22.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (searching) {
                            IconButton(onClick = backToGallery) {
                                Icon(GalleryIcons.Back, "Galeriye dön", tint = colors.onSurface)
                            }
                            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                Text(if (state.similarTo != null) "Benzer fotoğraflar" else "Arama sonuçları",
                                    style = MaterialTheme.typography.titleLarge)
                                Text(if (state.similarTo != null) "Seçtiğin fotoğrafa göre" else state.query,
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            Column(Modifier.weight(1f)) {
                                Text("Galeride Ara", style = MaterialTheme.typography.titleLarge)
                                Text("Türkçe tarif et, cihazında bul", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(GalleryIcons.Options, "Galeri seçenekleri", tint = colors.onSurface)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Galeriyi yenile") }, enabled = !state.loading && state.access != GalleryAccess.DENIED,
                                    onClick = { menu = false; onRefresh() })
                                DropdownMenuItem(text = { Text(when { indexing -> "Hazırlamayı duraklat"; indexPaused -> "Hazırlamaya devam et"; else -> "Yeni fotoğrafları hazırla" }) },
                                    enabled = indexing || (state.access != GalleryAccess.DENIED && models == ModelState.Ready),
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
                        // A hardware Enter key inserts a line break: treat it as "search".
                        onValueChange = { value ->
                            if ('\n' in value) {
                                onQueryChange(value.replace('\n', ' ').trim())
                                submit()
                            } else onQueryChange(value)
                        },
                        placeholder = { Text("ör. geçen yaz sahilde köpek", color = colors.onSurfaceVariant) },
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
                    Text("Fotoğrafların cihazdan çıkmaz; arama çevrimdışı çalışır.", color = colors.onSurfaceVariant,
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
            state = if (searching) resultGrid else galleryGrid,
            secondaryHeader = outcome?.more?.takeIf { it.isNotEmpty() }?.let { candidates ->
                {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (outcome.best.isEmpty()) "En yakın sonuçlar" else "Daha az benzer sonuçlar",
                            style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = onToggleMore) {
                            Text(if (state.showMore) "Gizle" else "Göster (${candidates.size})")
                        }
                    }
                }
            },
            secondaryPhotos = more,
            header = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (searching) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = colors.primaryContainer, shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp),
                                modifier = Modifier.widthIn(max = 310.dp)) {
                                val source = state.similarTo
                                if (source != null) {
                                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        coil.compose.AsyncImage(model = source.uri, contentDescription = "Kaynak fotoğraf",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)))
                                        Text("Bu fotoğrafa benzeyenler", style = MaterialTheme.typography.bodyLarge,
                                            modifier = Modifier.padding(horizontal = 12.dp))
                                    }
                                } else {
                                    Text(state.query, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 18.dp, vertical = 13.dp))
                                }
                            }
                        }
                        if (outcome != null) SearchSummary(outcome)
                    } else {
                        Spacer(Modifier.height(16.dp))
                        Text("Bir fotoğrafı nasıl\nhatırlıyorsun?", style = MaterialTheme.typography.headlineLarge)
                        Text("Aklında kalan bir anı, renk ya da yerle başla.", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        val suggestions = state.topTags.map { it.label.replaceFirstChar { c -> c.titlecase() } }
                            .ifEmpty { defaultSuggestions }
                        if (state.topTags.isNotEmpty()) {
                            Text("Galerinde sık görülenler", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                            suggestions.forEach { example ->
                                SuggestionChip(onClick = { onSearchFor(example) },
                                    enabled = state.access != GalleryAccess.DENIED && models == ModelState.Ready,
                                    label = { Text(example) }, shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, colors.outlineVariant))
                            }
                        }
                    }
                    if (state.access != GalleryAccess.FULL) {
                        GalleryAccessCard(state.access, state.photos.size, onRequestAccess, onOpenSettings)
                    }
                    ModelStatusCard(models)
                    if (indexing) {
                        Surface(color = colors.primaryContainer, shape = RoundedCornerShape(16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text(
                                        if (indexProgress.total > 0) "Fotoğraflar aramaya hazırlanıyor · ${indexProgress.done}/${indexProgress.total}"
                                        else "Fotoğraflar hazırlanıyor",
                                        Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium,
                                    )
                                    TextButton(onClick = onIndex) { Text("Duraklat") }
                                }
                                if (indexProgress.total > 0) {
                                    LinearProgressIndicator(
                                        progress = { indexProgress.done.toFloat() / indexProgress.total },
                                        modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                                    )
                                }
                                Text("Hazırlanan fotoğraflar hemen aranabilir.", style = MaterialTheme.typography.labelSmall,
                                    color = colors.onPrimaryContainer, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                    if (indexPaused && !indexing) {
                        Surface(color = colors.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("Hazırlama duraklatıldı. Yeni fotoğraflar aramaya eklenmiyor.",
                                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = onIndex, enabled = state.access != GalleryAccess.DENIED && models == ModelState.Ready) {
                                    Text("Devam et")
                                }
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
                    if (outcome != null && outcome.best.isEmpty()) {
                        Text(
                            when {
                                outcome.more.isNotEmpty() -> "Kesin bir eşleşme bulunamadı; aşağıda en yakın fotoğraflar var. Daha ayrıntılı bir tarif deneyebilirsin."
                                outcome.searchedPhotos == 0 && outcome.unindexedPhotos > 0 -> "Fotoğrafların henüz aramaya hazırlanmadı. Hazırlık bitince tekrar dene."
                                outcome.dateLabel != null -> "Bu tarih aralığında fotoğraf bulunamadı."
                                else -> "Aramana uygun fotoğraf bulunamadı. Farklı bir tarif deneyebilirsin."
                            },
                            color = colors.onSurfaceVariant,
                        )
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
    selectedUri?.takeIf { uri -> previewPhotos.any { it.uri == uri } }?.let { uri ->
        PhotoPreviewDialog(previewPhotos, uri, onPhotoChange = { selectedUri = it }, onDismiss = { selectedUri = null },
            onFindSimilar = onFindSimilar?.let { find -> { photo: PhotoEntity -> selectedUri = null; find(photo) } },
            details = { photo ->
                val tags = runCatching { photoTags(photo.uri) }.getOrDefault(emptyList())
                listOfNotNull(
                    formatDate(photo.effectiveDateMillis),
                    scores[photo.uri]?.score?.let { "Benzerlik ${similarityFormat.format(it)}" },
                    TagGuesses.describe(tags),
                ).joinToString("  ·  ")
            })
    }
}

private val similarityFormat = DecimalFormat("0.000")

private fun formatDate(millis: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.forLanguageTag("tr-TR"))
        .format(java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchSummary(outcome: SearchOutcome) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val seconds = DecimalFormat("0.00").format(outcome.elapsedMillis / 1000.0)
        Text("${outcome.best.size} eşleşme · ${outcome.searchedPhotos} fotoğraf tarandı · $seconds sn",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (outcome.dateLabel != null || outcome.matchedConcepts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                outcome.dateLabel?.let { AssistChip(onClick = {}, label = { Text("Tarih: $it") }) }
                outcome.matchedConcepts.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
            }
        }
        if (outcome.unindexedPhotos > 0) {
            Text("${outcome.unindexedPhotos} fotoğraf henüz hazırlanmadı; sonuçlar eksik olabilir.",
                style = MaterialTheme.typography.bodySmall, color = colors.tertiary)
        }
    }
}

@Composable
private fun ModelStatusCard(models: ModelState) {
    val colors = MaterialTheme.colorScheme
    val (text, progress) = when (models) {
        ModelState.Ready -> return
        ModelState.Checking -> "Arama modeli kontrol ediliyor…" to null
        is ModelState.Verifying -> "Arama modeli ilk açılışta doğrulanıyor · %${(models.fraction * 100).toInt()}" to models.fraction
        ModelState.Missing -> "Bu sürümde model dosyaları yok. README'deki model hazırlama adımını uygulayın." to null
        is ModelState.Failed -> models.message to null
    }
    val failed = models is ModelState.Missing || models is ModelState.Failed
    Surface(color = if (failed) colors.errorContainer else colors.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium,
                color = if (failed) colors.onErrorContainer else colors.onSecondaryContainer)
            when {
                progress != null -> LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                !failed -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}
