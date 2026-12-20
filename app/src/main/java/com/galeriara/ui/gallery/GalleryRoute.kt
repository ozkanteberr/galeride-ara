package com.galeriara.ui.gallery

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.galeriara.GalleryApplication
import com.galeriara.data.GalleryAccess
import com.galeriara.data.galleryAccess
import com.galeriara.data.galleryPermissions
import com.galeriara.data.indexing.GalleryIndexWork
import com.galeriara.data.indexing.IndexingPause
import com.galeriara.data.models.ModelState

@Composable
fun GalleryRoute() {
    val context = LocalContext.current
    val application = context.applicationContext as GalleryApplication
    val viewModel: GalleryViewModel = viewModel(factory = viewModelFactory {
        initializer {
            GalleryViewModel(application.gallery::refresh, { application.search.search(it) }, { application.search.topTags() },
                application.gallery.photos, { application.search.similarTo(it) })
        }
    })
    val state by viewModel.state.collectAsStateWithLifecycle()
    val models by application.models.state.collectAsStateWithLifecycle()
    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.refresh(context.galleryAccess()) }

    val openSettings: () -> Unit = {
        context.startActivity(Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh(context.galleryAccess())
    }

    val manager = remember(application) { WorkManager.getInstance(application) }
    val jobs by remember(manager) { manager.getWorkInfosForUniqueWorkFlow(GalleryIndexWork.NAME) }
        .collectAsStateWithLifecycle(emptyList())
    val job = jobs.lastOrNull()
    val running = jobs.any { !it.state.isFinished }
    val paused by remember(application) { IndexingPause.state(application) }.collectAsStateWithLifecycle()
    val index = IndexStatus(
        running = running,
        done = job?.progress?.getInt(GalleryIndexWork.PROGRESS_DONE, 0) ?: 0,
        total = job?.progress?.getInt(GalleryIndexWork.PROGRESS_TOTAL, 0) ?: 0,
        summary = job?.takeIf { it.state == WorkInfo.State.SUCCEEDED }?.outputData?.getString("summary"),
        error = job?.takeIf { it.state == WorkInfo.State.FAILED }?.outputData?.getString("error"),
        unsupported = job?.outputData?.getInt("unsupported", 0) ?: 0,
    )

    // Prepare new photos automatically as soon as the models are installed and access is granted.
    LaunchedEffect(models, state.access) {
        if (models == ModelState.Ready && state.access != GalleryAccess.DENIED) {
            GalleryIndexWork.startAutomatically(application, manager)
            GalleryIndexWork.observeNewPhotos(manager)
        }
    }
    LaunchedEffect(job?.id, job?.state) {
        if (job?.state == WorkInfo.State.SUCCEEDED) viewModel.onIndexChanged()
    }

    GalleryScreen(
        state = state,
        onRequestAccess = {
            if (context.galleryAccess() == GalleryAccess.FULL) {
                openSettings()
            } else {
                val notifications = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
                permissions.launch(galleryPermissions() + notifications)
            }
        },
        onOpenSettings = openSettings,
        onRefresh = { viewModel.refresh(context.galleryAccess()) },
        onQueryChange = viewModel::editQuery,
        onBackToGallery = viewModel::backToGallery,
        onSearch = viewModel::submit,
        indexing = index.running,
        indexError = index.error,
        indexPaused = paused && !running,
        onIndex = { if (running) GalleryIndexWork.pause(application, manager) else GalleryIndexWork.resume(application, manager) },
        indexSummary = index.summary,
        indexUnsupportedCount = index.unsupported,
        indexProgress = index,
        models = models,
        onSearchFor = viewModel::searchFor,
        onToggleMore = viewModel::toggleMore,
        photoTags = { application.search.tagsFor(it) },
        onFindSimilar = viewModel::searchSimilar,
    )
}
