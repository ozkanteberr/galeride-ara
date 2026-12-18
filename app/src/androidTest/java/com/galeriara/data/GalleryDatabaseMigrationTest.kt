package com.galeriara.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Users upgrading from 0.1.0 keep their catalog and every stored vector (no re-indexing needed). */
@RunWith(AndroidJUnit4::class)
class GalleryDatabaseMigrationTest {
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), GalleryDatabase::class.java)

    @Test fun version1KeepsPhotosAndVectors() = runBlocking<Unit> {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO photos (uri, name, modifiedSeconds, sizeBytes) VALUES ('content://t/1', 'a.jpg', 10, 20)")
            execSQL("INSERT INTO embeddings (photoUri, modelId, revision, dimensions, vector) VALUES ('content://t/1', 'm', 'r', 1, X'0000803F')")
            close()
        }
        helper.runMigrationsAndValidate(name, 2, true, GalleryDatabase.MIGRATION_1_2).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, GalleryDatabase::class.java, name)
            .addMigrations(GalleryDatabase.MIGRATION_1_2).build()
        try {
            val photo = db.photos().find("content://t/1")!!
            assertNull(photo.dateTakenMillis)
            assertEquals(10_000L, photo.effectiveDateMillis)
            assertNotNull(db.embeddings().find("content://t/1", "m", "r"))
            db.tags().upsertAll(listOf(PhotoTagEntity("content://t/1", "v", "köpek", .6f)))
            assertEquals(listOf(LabelCount("köpek", 1)), db.tags().topLabels("v", .1f, 5))
            assertEquals(emptyList<String>(), db.tags().untagged("m", "r", "v"))
            db.photos().delete("content://t/1")
            assertTrue("Tags follow their photo", db.tags().forVersion("v").isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
