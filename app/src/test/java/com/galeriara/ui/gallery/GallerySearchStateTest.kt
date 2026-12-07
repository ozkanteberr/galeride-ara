package com.galeriara.ui.gallery

import com.galeriara.data.GalleryAccess
import com.galeriara.data.PhotoEntity
import java.io.FileNotFoundException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GallerySearchStateTest {
    @Test fun explicitSubmissionAndPermissionChanges() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val photo = PhotoEntity("content://test/1", "Kedi", 1, 10)
            val gate = CompletableDeferred<Unit>()
            val calls = mutableListOf<String>()
            val vm = GalleryViewModel({ listOf(photo) }) { query ->
                calls.add(query)
                when (query) {
                    "kedi" -> { gate.await(); listOf(photo) }
                    "eksik" -> throw FileNotFoundException()
                    else -> emptyList()
                }
            }
            vm.refresh(GalleryAccess.FULL)
            vm.editQuery(" kedi ")
            runCurrent()
            assertTrue(calls.isEmpty())
            vm.submit()
            vm.submit()
            runCurrent()
            assertTrue(vm.state.value.searching)
            assertEquals(listOf("kedi"), calls)
            gate.complete(Unit)
            runCurrent()
            assertEquals(listOf(photo), vm.state.value.results)
            vm.editQuery("boş")
            vm.submit()
            runCurrent()
            assertEquals(emptyList<PhotoEntity>(), vm.state.value.results)
            vm.editQuery("eksik")
            vm.submit()
            runCurrent()
            assertTrue(vm.state.value.searchError.orEmpty().contains("Metin modeli eksik"))
            vm.editQuery("")
            vm.submit()
            assertNull(vm.state.value.results)
            assertNull(vm.state.value.searchError)
            vm.refresh(GalleryAccess.DENIED)
            vm.editQuery("kedi")
            vm.submit()
            runCurrent()
            assertEquals(listOf("kedi", "boş", "eksik"), calls)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun editingDuringSearchDiscardsPendingResults() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val response = CompletableDeferred<List<PhotoEntity>>()
            val vm = GalleryViewModel({ emptyList() }) { response.await() }
            vm.refresh(GalleryAccess.FULL)
            vm.editQuery("eski")
            vm.submit()
            runCurrent()
            vm.editQuery("yeni")
            response.complete(listOf(PhotoEntity("content://old", "eski", 1, 1)))
            runCurrent()
            assertEquals("yeni", vm.state.value.query)
            assertFalse(vm.state.value.searching)
            assertNull(vm.state.value.results)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
