package com.galeriara.ui.gallery.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import com.galeriara.data.PhotoEntity
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

@Composable
fun PhotoPreviewDialog(
    photos: List<PhotoEntity>,
    selectedUri: String,
    onPhotoChange: (String) -> Unit,
    onDismiss: () -> Unit,
    /** Optional one-line description (date, similarity, tags) loaded for the current photo. */
    details: (suspend (PhotoEntity) -> String)? = null,
    /** Shows a "find similar" action for the current photo when set. */
    onFindSimilar: ((PhotoEntity) -> Unit)? = null,
) {
    if (photos.isEmpty()) return
    val pager = rememberPagerState(initialPage = photos.indexOfFirst { it.uri == selectedUri }.coerceAtLeast(0),
        pageCount = { photos.size })
    val scope = rememberCoroutineScope()
    val currentPhotos by rememberUpdatedState(photos)
    val currentOnPhotoChange by rememberUpdatedState(onPhotoChange)
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            currentPhotos.getOrNull(page)?.let { currentOnPhotoChange(it.uri) }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as DialogWindowProvider).window
            val controller = WindowCompat.getInsetsController(window, view)
            val previousStatusAppearance = controller.isAppearanceLightStatusBars
            val previousNavigationAppearance = controller.isAppearanceLightNavigationBars
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            onDispose {
                controller.isAppearanceLightStatusBars = previousStatusAppearance
                controller.isAppearanceLightNavigationBars = previousNavigationAppearance
            }
        }
        Box(Modifier.fillMaxSize().background(Color(0xFF101612))) {
            HorizontalPager(
                state = pager,
                key = { photos[it].uri },
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(vertical = 72.dp),
            ) { page ->
                AsyncImage(
                    model = photos[page].uri,
                    contentDescription = if (page == pager.currentPage) "Seçilen fotoğraf" else null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(photos.getOrNull(pager.currentPage)?.name ?: "Fotoğraf", color = Color.White,
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onFindSimilar != null) {
                    TextButton(onClick = { photos.getOrNull(pager.settledPage)?.let(onFindSimilar) }) {
                        Text("Benzerlerini bul", color = Color.White)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Kapat", color = Color.White) }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                val buttonColors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = .35f))
                TextButton(
                    onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                    enabled = pager.currentPage > 0 && !pager.isScrollInProgress, colors = buttonColors,
                ) { Text("Önceki") }
                Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White, style = MaterialTheme.typography.bodyMedium)
                TextButton(
                    onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    enabled = pager.currentPage < photos.lastIndex && !pager.isScrollInProgress, colors = buttonColors,
                ) { Text("Sonraki") }
            }
            if (details != null) {
                val current = photos.getOrNull(pager.settledPage)
                val description by produceState<String?>(null, current?.uri) { value = current?.let { details(it) } }
                description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = Color.White.copy(alpha = .85f), style = MaterialTheme.typography.bodySmall,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                            .padding(start = 20.dp, end = 20.dp, bottom = 60.dp))
                }
            }
        }
    }
}
