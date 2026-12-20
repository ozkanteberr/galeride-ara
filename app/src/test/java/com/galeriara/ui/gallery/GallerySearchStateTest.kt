package com.galeriara.ui.gallery

import com.galeriara.data.GalleryAccess
import com.galeriara.data.LabelCount
import com.galeriara.data.PhotoEntity
import com.galeriara.data.search.SearchOutcome
import com.galeriara.data.search.SearchResult
import java.io.FileNotFoundException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GallerySearchStateTest {
    private val photo = PhotoEntity("content://test/1", "Kedi", 1, 10)
    private val other = PhotoEntity("content://test/2", "Ev", 1, 10)

    private fun outcome(query: String, best: List<PhotoEntity>, more: List<PhotoEntity> = emptyList()) = SearchOutcome(
        query, best.map { SearchResult(it, .3f) }, more.map { SearchResult(it, .2f) }, emptyList(), null, 2, 0, 5,
    )

    @Test fun explicitSubmissionAndPermissionChanges() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val gate = CompletableDeferred<Unit>()
            val calls = mutableListOf<String>()
            val vm = GalleryViewModel({ listOf(photo, other) }, { query ->
                calls.add(query)
                when (query) {
                    "kedi" -> { gate.await(); outcome(query, listOf(photo)) }
                    "eksik" -> throw FileNotFoundException()
                    else -> outcome(query, emptyList(), listOf(other))
                }
            }, { listOf(LabelCount("kedi", 1)) })
            vm.refresh(GalleryAccess.FULL)
            vm.editQuery(" kedi ")
            runCurrent()
            assertTrue(calls.isEmpty())
            assertEquals(listOf(LabelCount("kedi", 1)), vm.state.value.topTags)
            vm.submit()
            vm.submit()
            runCurrent()
            assertTrue(vm.state.value.searching)
            assertEquals(listOf("kedi"), calls)
            gate.complete(Unit)
            runCurrent()
            assertEquals(listOf(photo), vm.state.value.results)
            assertFalse(vm.state.value.showMore)

            // Returning to the app (ON_RESUME refresh) keeps the query and its results.
            vm.refresh(GalleryAccess.FULL)
            runCurrent()
            assertEquals(" kedi ", vm.state.value.query)
            assertEquals(listOf(photo), vm.state.value.results)

            vm.editQuery("boş")
            vm.submit()
            runCurrent()
            assertEquals(emptyList<PhotoEntity>(), vm.state.value.results)
            assertTrue("Nearest candidates are shown when nothing is confident", vm.state.value.showMore)
            vm.toggleMore()
            assertFalse(vm.state.value.showMore)
            vm.searchFor("eksik")
            runCurrent()
            assertTrue(vm.state.value.searchError.orEmpty().contains("Metin modeli"))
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

    @Test fun similarPhotosReplaceTheTextSearchUntilTheUserGoesBack() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val texts = mutableListOf<String>()
            val sources = mutableListOf<PhotoEntity>()
            val vm = GalleryViewModel({ listOf(photo, other) }, { query -> texts.add(query); outcome(query, listOf(photo)) },
                findSimilar = { source ->
                    sources.add(source)
                    if (source == other) throw com.galeriara.data.search.PhotoNotIndexedException()
                    outcome(source.name, listOf(other))
                })
            vm.refresh(GalleryAccess.FULL)
            vm.searchFor("kedi")
            runCurrent()
            vm.searchSimilar(photo)
            runCurrent()
            assertEquals(photo, vm.state.value.similarTo)
            assertEquals("", vm.state.value.query)
            assertEquals(listOf(other), vm.state.value.results)

            // A finished indexing run refreshes the similar-photo results, not a text search.
            vm.onIndexChanged()
            runCurrent()
            assertEquals(listOf(photo, photo), sources)
            assertEquals(listOf("kedi"), texts)

            // An empty query also leaves the similar-photo view.
            vm.editQuery("")
            assertNull(vm.state.value.similarTo)
            assertNull(vm.state.value.results)

            // Back (key or arrow) leaves text results and clears the field.
            vm.editQuery("kedi")
            vm.submit()
            runCurrent()
            assertNotNull(vm.state.value.results)
            vm.backToGallery()
            assertEquals("", vm.state.value.query)
            assertNull(vm.state.value.results)
            assertNull(vm.state.value.similarTo)
            assertFalse(vm.state.value.searching)

            vm.searchSimilar(other)
            runCurrent()
            assertTrue(vm.state.value.searchError.orEmpty().contains("henüz aramaya hazırlanmadı"))
            vm.refresh(GalleryAccess.DENIED)
            vm.searchSimilar(photo)
            runCurrent()
            assertEquals(3, sources.size)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
