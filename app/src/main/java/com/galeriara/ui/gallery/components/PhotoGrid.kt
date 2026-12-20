package com.galeriara.ui.gallery.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import coil.compose.AsyncImage
import com.galeriara.data.PhotoEntity

@Composable
fun PhotoGrid(
    photos: List<PhotoEntity>,
    onPhotoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    /** Optional second section, e.g. less similar search candidates. URIs must differ from [photos]. */
    secondaryHeader: (@Composable () -> Unit)? = null,
    secondaryPhotos: List<PhotoEntity> = emptyList(),
    state: LazyGridState = rememberLazyGridState(),
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        modifier = modifier,
        state = state,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") { header() }
        items(photos, key = { it.uri }, contentType = { "photo" }) { photo -> Thumbnail(photo, onPhotoClick) }
        if (secondaryHeader != null) {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") { secondaryHeader() }
            items(secondaryPhotos, key = { "more:" + it.uri }, contentType = { "photo" }) { photo -> Thumbnail(photo, onPhotoClick) }
        }
    }
}

@Composable
private fun Thumbnail(photo: PhotoEntity, onPhotoClick: (String) -> Unit) {
    AsyncImage(
        model = photo.uri,
        contentDescription = photo.name,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onPhotoClick(photo.uri) },
    )
}
