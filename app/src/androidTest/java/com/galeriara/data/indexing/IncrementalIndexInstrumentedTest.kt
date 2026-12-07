package com.galeriara.data.indexing

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.core.*
import com.galeriara.data.encoding.UnsupportedPhotoException
import com.galeriara.data.encoding.UnsupportedPhotoReason
import com.galeriara.data.*
import com.galeriara.data.vectors.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class IncrementalIndexInstrumentedTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: GalleryDatabase
    private val model=ModelIdentity("incremental-test","one",3)
    private val photos=linkedMapOf<String,PhotoEntity>()
    private val calls=mutableListOf<String>()
    @Before fun setup(){db=Room.inMemoryDatabaseBuilder(context,GalleryDatabase::class.java).build()}
    @After fun close(){db.close()}
    private fun photo(id:String)=PhotoEntity("content://a10/$id",id,1,10)
    private fun value(m:ModelIdentity=model)=Embedding(m,floatArrayOf(1f,0f,0f))
    private fun reader()=PhotoMetadataReader {photos.getValue(it)}
    private fun encoder(m:ModelIdentity=model, action:suspend(String)->Unit={}):ImageEncoder=object:ImageEncoder{
        override val model=m
        override suspend fun encodeImage(uri:String):Embedding{calls.add(uri);action(uri);return value(m)}
    }
    private suspend fun saved(p:PhotoEntity,m:ModelIdentity=model){db.photos().upsert(p);RoomVectorRepository(db).save(p.uri,value(m))}
    private suspend fun fails(block:suspend()->Unit){try{block()}catch(_:Exception){return};throw AssertionError("Expected failure")}

    @Test fun plansOnlyNewChangedAndMissingCurrentVectors()=runBlocking<Unit>{
        val same=photo("same");val renamed=photo("rename");val time=photo("time");val size=photo("size")
        val missing=photo("missing");val old=photo("old");val fresh=photo("new")
        for(p in listOf(same,renamed,time,size))saved(p)
        db.photos().upsert(missing);saved(old,model.copy(revision="old"))
        val input=listOf(same,renamed.copy(name="new name"),time.copy(modifiedSeconds=2),size.copy(sizeBytes=11),missing,old,fresh)
        val plan=IncrementalIndexPlanner(db).plan(input,model)
        assertEquals(setOf(same.uri,renamed.uri),plan.skippedUris.toSet())
        assertEquals(5,plan.pending.size)
        assertEquals(IndexReason.NEW_PHOTO,plan.pending.single{it.photo.uri==fresh.uri}.reason)
        assertEquals(IndexReason.CONTENT_METADATA_CHANGED,plan.pending.single{it.photo.uri==time.uri}.reason)
        assertEquals(IndexReason.CURRENT_VECTOR_MISSING,plan.pending.single{it.photo.uri==old.uri}.reason)
        assertEquals(6,db.photos().all().size) // Planning does not insert the new photo or rename rows.
        assertEquals(renamed.name,db.photos().find(renamed.uri)!!.name)
    }
    @Test fun rerunSkipsCompletedPhotosAndEncodesOnlyChangedContent()=runBlocking<Unit>{
        for(id in listOf("a","b")){val p=photo(id);photos[p.uri]=p}
        val runner=IncrementalPhotoIndexer(db,encoder(),reader())
        assertEquals(2,runner.run(photos.values.toList()).indexedUris.size)
        assertEquals(0,IncrementalPhotoIndexer(db,encoder(),reader()).run(photos.values.toList()).indexedUris.size)
        assertEquals(2,calls.size)
        val a=photos.keys.first();photos[a]=photos.getValue(a).copy(sizeBytes=20)
        assertEquals(listOf(a),runner.run(photos.values.toList()).indexedUris)
        assertEquals(3,calls.size)
        File(context.filesDir,"a10").apply{mkdirs()}.resolve("report.json").writeText(JSONObject()
            .put("status","passed").put("first_run_encoded",2).put("unchanged_rerun_encoded",0)
            .put("changed_run_encoded",1).put("api",android.os.Build.VERSION.SDK_INT)
            .put("abi",android.os.Build.SUPPORTED_ABIS.first()).toString(2))
    }
    @Test fun newRevisionQueuesAllPhotosWithoutMixingExistingVectors()=runBlocking<Unit>{
        val p=photo("a");photos[p.uri]=p;saved(p)
        val next=model.copy(revision="two")
        assertEquals(1,IncrementalPhotoIndexer(db,encoder(next),reader()).run(listOf(p)).indexedUris.size)
        assertEquals(1,RoomVectorRepository(db).load(model).size)
        assertEquals(next,RoomVectorRepository(db).load(next).single().embedding.model)
    }
    @Test fun failureKeepsCompletedPrefixAndNewRunnerRetriesOnlyRemainingWork()=runBlocking<Unit>{
        for(id in listOf("a","b")){val p=photo(id);photos[p.uri]=p}
        fails{IncrementalPhotoIndexer(db,encoder{if(it.endsWith("/b"))error("controlled failure")},reader()).run(photos.values.toList())}
        assertEquals(1,RoomVectorRepository(db).load(model).size)
        calls.clear()
        val result=IncrementalPhotoIndexer(db,encoder(),reader()).run(photos.values.toList())
        assertEquals(listOf(photo("b").uri),calls);assertEquals(1,result.skippedUris.size)
    }
    @Test fun cancellationKeepsCommittedWorkAndPropagates()=runBlocking<Unit>{
        for(id in listOf("a","b")){val p=photo(id);photos[p.uri]=p}
        val entered=CompletableDeferred<Unit>()
        val run=async{IncrementalPhotoIndexer(db,encoder{if(it.endsWith("/b")){entered.complete(Unit);awaitCancellation()}},reader()).run(photos.values.toList())}
        withTimeout(10000){entered.await()};run.cancelAndJoin()
        assertTrue(run.isCancelled);assertEquals(1,RoomVectorRepository(db).load(model).size)
        calls.clear();IncrementalPhotoIndexer(db,encoder(),reader()).run(photos.values.toList())
        assertEquals(listOf(photo("b").uri),calls)
    }
    @Test fun corruptCurrentVectorStopsPlanningWithoutEncodingOrDeleting()=runBlocking<Unit>{
        val p=photo("a");photos[p.uri]=p;db.photos().upsert(p)
        db.embeddings().upsert(EmbeddingEntity(p.uri,model.id,model.revision,3,byteArrayOf(1)))
        try{IncrementalPhotoIndexer(db,encoder(),reader()).run(listOf(p));fail("Expected integrity failure")}
        catch(_:VectorIntegrityException){}
        assertTrue(calls.isEmpty());assertEquals(1,db.embeddings().forModel(model.id,model.revision).size)
    }
    @Test fun recheckSkipsWorkCompletedAfterInitialPlanning()=runBlocking<Unit>{
        val a=photo("a");val b=photo("b");photos[a.uri]=a;photos[b.uri]=b
        val result=IncrementalPhotoIndexer(db,encoder{if(it==a.uri)saved(b)},reader()).run(listOf(b,a))
        assertEquals(listOf(a.uri),calls);assertEquals(listOf(b.uri),result.skippedUris)
        assertEquals(2,RoomVectorRepository(db).load(model).size)
    }
    @Test fun invalidSnapshotsFailBeforeWritesAndAbsentPhotosAreNotDeleted()=runBlocking<Unit>{
        val a=photo("a");saved(a)
        val planner=IncrementalIndexPlanner(db)
        fails{planner.plan(listOf(a,a),model)}
        fails{planner.plan(listOf(a.copy(sizeBytes=-1)),model)}
        assertTrue(planner.plan(emptyList(),model).pending.isEmpty())
        assertEquals(1,RoomVectorRepository(db).load(model).size)
    }
    @Test fun unsupportedPhotosAreReportedAndLaterPhotosStillCommit()=runBlocking<Unit>{
        val good=photo("z-good");photos[good.uri]=good
        val unsupported=UnsupportedPhotoReason.entries.mapIndexed { i, reason ->
            val p=photo("a-$i");photos[p.uri]=p;p.uri to reason
        }.toMap()
        val result=IncrementalPhotoIndexer(db,encoder { uri ->
            unsupported[uri]?.let { throw UnsupportedPhotoException(it) }
        },reader()).run(photos.values.toList())
        assertEquals(listOf(good.uri),result.indexedUris)
        assertTrue(result.skippedUris.isEmpty())
        assertEquals(unsupported,result.unsupportedPhotos.associate { it.uri to it.reason })
        assertEquals(listOf(good.uri),RoomVectorRepository(db).load(model).map { it.uri })
        assertEquals(5,calls.size)
        calls.clear()
        val rerun=IncrementalPhotoIndexer(db,encoder { uri ->
            unsupported[uri]?.let { throw UnsupportedPhotoException(it) }
        },reader()).run(photos.values.toList())
        assertTrue(rerun.indexedUris.isEmpty())
        assertEquals(listOf(good.uri),rerun.skippedUris)
        assertEquals(unsupported.keys,calls.toSet())
    }
    @Test fun unexpectedArgumentFailureIsNotTreatedAsUnsupported()=runBlocking<Unit>{
        val p=photo("a");photos[p.uri]=p
        try {
            IncrementalPhotoIndexer(db,encoder { throw IllegalArgumentException("invalid model output") },reader()).run(listOf(p))
            fail("Expected unexpected failure to propagate")
        } catch (failure: IllegalArgumentException) {
            assertEquals("invalid model output",failure.message)
        }
        assertTrue(RoomVectorRepository(db).load(model).isEmpty())
    }
}
