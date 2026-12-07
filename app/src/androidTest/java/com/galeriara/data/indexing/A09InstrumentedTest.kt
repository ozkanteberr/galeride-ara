package com.galeriara.data.indexing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galeriara.core.*
import com.galeriara.data.*
import com.galeriara.data.encoding.*
import com.galeriara.data.vectors.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class A09InstrumentedTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = inst.targetContext
    private fun fixture(name: String) = File(context.cacheDir, "a09-fixtures").apply { mkdirs() }.resolve(name)
    private fun uri(file: File) = Uri.parse("content://com.galeriara.a09test/${file.name}")
    private suspend fun fails(block: suspend () -> Unit) {
        try { block() } catch (_: Exception) { return }
        throw AssertionError("Expected failure")
    }
    @Test fun exifAllEightOrientationsAreAppliedExactlyOnce() {
        val f = fixture("orientation.jpg")
        val source = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        for (y in 0 until 12) for (x in 0 until 16) source.setPixel(x,y,android.graphics.Color.rgb(x*15,y*20,(x+y)*8))
        f.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG,100,it) }; source.recycle()
        val baseline = BitmapFactory.decodeFile(f.path)
        val decoder = UriBitmapDecoder(context.contentResolver)
        for (o in 1..8) {
            ExifInterface(f).apply { setAttribute(ExifInterface.TAG_ORIENTATION,o.toString()); saveAttributes() }
            val b = decoder.decode(uri(f))
            try {
                assertEquals(if(o>=5)12 else 16,b.width); assertEquals(if(o>=5)16 else 12,b.height)
                for(y in 0 until 12) for(x in 0 until 16) {
                    val (dx,dy) = when(o) {
                        1 -> x to y; 2 -> 15-x to y; 3 -> 15-x to 11-y; 4 -> x to 11-y
                        5 -> y to x; 6 -> 11-y to x; 7 -> 11-y to 15-x; else -> y to 15-x
                    }
                    assertEquals("orientation $o at $x,$y",baseline.getPixel(x,y),b.getPixel(dx,dy))
                }
            } finally { b.recycle() }
        }
        baseline.recycle()
    }
    @Test fun decoderRejectsInvalidAndOversizedDataAndCompositesTransparency() = runBlocking<Unit> {
        val f=fixture("alpha.png")
        val b=Bitmap.createBitmap(224,224,Bitmap.Config.ARGB_8888)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) };b.recycle()
        val decoded=UriBitmapDecoder(context.contentResolver).decode(uri(f))
        val tensor=try { ClipImagePreprocessor.toTensor(decoded) } finally {decoded.recycle()}
        assertEquals(((1f-.48145466f)/.26862954f),tensor[0],1e-6f)
        fails {UriBitmapDecoder(context.contentResolver,maxPixels=1).decode(uri(f))}
        fails {UriBitmapDecoder(context.contentResolver,maxBytes=1).decode(uri(f))}
        val corrupt=fixture("corrupt.png").apply {writeText("not an image")}
        fails {UriBitmapDecoder(context.contentResolver).decode(uri(corrupt))}
    }
    @Suppress("DEPRECATION")
    @Test fun webpIsClassifiedAsUnsupportedWithoutBroadlySkippingCorruption() {
        val webp=fixture("unsupported-format.webp")
        val corrupt=fixture("unsupported-corrupt.png")
        val bitmap=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888)
        try {
            webp.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.WEBP,100,it)) }
            try {
                UriBitmapDecoder(context.contentResolver).decode(uri(webp)).recycle()
                fail("Expected unsupported WebP")
            } catch (failure: UnsupportedPhotoException) {
                assertEquals(UnsupportedPhotoReason.FORMAT,failure.reason)
            }
            corrupt.writeText("not an image")
            try {
                UriBitmapDecoder(context.contentResolver).decode(uri(corrupt)).recycle()
                fail("Expected corrupt image failure")
            } catch (failure: IllegalArgumentException) {
                assertFalse(failure is UnsupportedPhotoException)
            }
        } finally { bitmap.recycle();webp.delete();corrupt.delete() }
    }
    @Test fun realUriImageIsEncodedAndPersistedWithMatchingMetadata() = runBlocking<Unit> {
        val f=fixture("pattern.png")
        inst.context.assets.open("a05/a05-pattern.png").use { input->f.outputStream().use {input.copyTo(it)} }
        val db=Room.inMemoryDatabaseBuilder(context,GalleryDatabase::class.java).build()
        val modelFile=File(InstrumentationRegistry.getArguments().getString("visualModelPath") ?: error("visualModelPath required"))
        try {
            ClipImageEncoder.open(modelFile,context.contentResolver).use { encoder ->
                val reader=ContentPhotoMetadataReader(context.contentResolver)
                val result=SinglePhotoIndexer(db,encoder,reader).index(uri(f).toString())
                assertEquals(reader.read(uri(f).toString()),db.photos().all().single())
                val restored=RoomVectorRepository(db).load(encoder.model).single()
                assertArrayEquals(result.embedding.values(),restored.embedding.values(),0f)
                val bytes=inst.context.assets.open("a05/reference.f32").use {it.readBytes()}
                val buffer=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                val expected=Embedding(encoder.model,FloatArray(512).also {buffer.get(it)})
                val cosine=expected.similarity(restored.embedding).toDouble()
                assertTrue(cosine.toString(),cosine>=.999)
                File(context.filesDir,"a09").apply {mkdirs()}.resolve("report.json").writeText(JSONObject()
                    .put("status","passed").put("cosine_vs_pytorch",cosine).put("persisted_values_exact",true)
                    .put("model_revision",encoder.model.revision).put("api",android.os.Build.VERSION.SDK_INT)
                    .put("abi",android.os.Build.SUPPORTED_ABIS.first()).toString(2))
            }
        } finally {db.close()}
    }
    private fun encoder(action: suspend ()->Unit = {}): ImageEncoder = object: ImageEncoder {
        override val model=MultilingualClipProfile.identity
        override suspend fun encodeImage(uri:String):Embedding {action();return Embedding(model,FloatArray(512).apply {this[0]=1f})}
    }
    @Test fun changedMetadataCatalogueAndEncodingErrorsLeaveNoPartialWrites() = runBlocking<Unit> {
        val db=Room.inMemoryDatabaseBuilder(context,GalleryDatabase::class.java).build()
        val p=PhotoEntity("content://a09/test","fixture",1,12)
        try {
            var calls=0
            fails {SinglePhotoIndexer(db,encoder(),PhotoMetadataReader {if(calls++==0)p else p.copy(sizeBytes=13)}).index(p.uri)}
            assertTrue(db.photos().all().isEmpty())
            fails {SinglePhotoIndexer(db,encoder {error("controlled")},PhotoMetadataReader {p}).index(p.uri)}
            assertTrue(db.photos().all().isEmpty())
            fails {SinglePhotoIndexer(db,encoder {db.photos().upsert(p.copy(name="concurrent"))},PhotoMetadataReader {p}).index(p.uri)}
            assertEquals("concurrent",db.photos().all().single().name)
            assertTrue(RoomVectorRepository(db).load(MultilingualClipProfile.identity).isEmpty())
        } finally {db.close()}
    }
    @Test fun vectorFailureRollsBackMetadataAndSuccessfulUpdateInvalidatesOldRevisions() = runBlocking<Unit> {
        val db=Room.inMemoryDatabaseBuilder(context,GalleryDatabase::class.java).build()
        val p=PhotoEntity("content://a09/test","original",1,12)
        val current=MultilingualClipProfile.identity
        try {
            db.photos().upsert(p)
            db.embeddings().upsert(EmbeddingEntity("content://a09/test",current.id,current.revision,2,byteArrayOf(0)))
            fails {SinglePhotoIndexer(db,encoder(),PhotoMetadataReader {p.copy(name="new")}).index(p.uri)}
            assertEquals(p,db.photos().all().single())
            assertEquals(2,db.embeddings().forModel(current.id,current.revision).single().dimensions)
            db.photos().invalidate(p.uri)
            val old=current.copy(revision="old")
            RoomVectorRepository(db).save(p.uri,Embedding(old,FloatArray(512).apply {this[0]=1f}))
            SinglePhotoIndexer(db,encoder(),PhotoMetadataReader {p.copy(sizeBytes=13)}).index(p.uri)
            assertTrue(RoomVectorRepository(db).load(old).isEmpty())
            assertEquals(1,RoomVectorRepository(db).load(current).size)
        } finally {db.close()}
    }
}
