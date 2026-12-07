package com.galeriara.ui.gallery

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.galeriara.GalleryApplication
import com.galeriara.data.GalleryAccess
import com.galeriara.data.galleryAccess
import com.galeriara.data.galleryPermissions

@Composable
fun GalleryRoute() {
    val context = LocalContext.current
    val application = context.applicationContext as GalleryApplication
    val viewModel: GalleryViewModel = viewModel(factory = viewModelFactory {
        initializer { GalleryViewModel(application.gallery::refresh, application::searchGallery) }
    })
    val state by viewModel.state.collectAsStateWithLifecycle()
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

    val manager = androidx.compose.runtime.remember(application) { androidx.work.WorkManager.getInstance(application) }
    val workFlow = androidx.compose.runtime.remember(manager) {
        manager.getWorkInfosForUniqueWorkFlow(com.galeriara.data.indexing.GalleryIndexWork.NAME)
    }
    val jobs by workFlow.collectAsStateWithLifecycle(emptyList())
    val active = jobs.any { !it.state.isFinished }
    GalleryScreen(
        onQueryChange = viewModel::editQuery,
        onSearch = viewModel::submit,
        indexing = active,
        indexError = jobs.singleOrNull()?.outputData?.getString("error"),
        indexUnsupportedCount = jobs.singleOrNull()?.outputData?.getInt("unsupported", 0) ?: 0,
        indexSummary = jobs.singleOrNull()?.takeIf { it.state == androidx.work.WorkInfo.State.SUCCEEDED }
            ?.outputData?.getString("summary"),
        onIndex = {
            if (active) com.galeriara.data.indexing.GalleryIndexWork.cancel(manager)
            else com.galeriara.data.indexing.GalleryIndexWork.start(manager)
        },
        state = state,
        onRequestAccess = {
            if (context.galleryAccess() == GalleryAccess.FULL) {
                openSettings()
            } else {
                permissions.launch(galleryPermissions())
            }
        },
        onOpenSettings = openSettings,
        onRefresh = { viewModel.refresh(context.galleryAccess()) },
    )
}
