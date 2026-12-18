package com.galeriara.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "photos")
data class PhotoEntity(
    @PrimaryKey val uri: String,
    val name: String,
    val modifiedSeconds: Long,
    val sizeBytes: Long,
    /** MediaStore DATE_TAKEN in epoch millis; null when the photo has no capture time. */
    val dateTakenMillis: Long? = null,
) {
    /** Capture time used by date filters; falls back to the file modification time. */
    val effectiveDateMillis: Long get() = dateTakenMillis?.takeIf { it > 0 } ?: (modifiedSeconds * 1000)
}

@Entity(
    tableName = "embeddings",
    primaryKeys = ["photoUri", "modelId", "revision"],
    foreignKeys = [ForeignKey(
        entity = PhotoEntity::class, parentColumns = ["uri"], childColumns = ["photoUri"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class EmbeddingEntity(
    val photoUri: String,
    val modelId: String,
    val revision: String,
    val dimensions: Int,
    val vector: ByteArray,
)

/** Turkish concept tags derived from a photo vector; [version] pins the model revision and vocabulary. */
@Entity(
    tableName = "photo_tags",
    primaryKeys = ["photoUri", "version", "label"],
    foreignKeys = [ForeignKey(
        entity = PhotoEntity::class, parentColumns = ["uri"], childColumns = ["photoUri"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["version", "label"])],
)
data class PhotoTagEntity(
    val photoUri: String,
    val version: String,
    val label: String,
    val score: Float,
)

data class LabelCount(val label: String, val photos: Int)

@Dao
interface PhotoDao {
    @Query("SELECT * FROM photos WHERE uri = :uri") suspend fun find(uri: String): PhotoEntity?
    @Query("SELECT * FROM photos ORDER BY modifiedSeconds DESC, uri")
    suspend fun all(): List<PhotoEntity>
    @Upsert suspend fun upsert(photo: PhotoEntity)
    @Query("DELETE FROM photos WHERE uri = :uri") suspend fun delete(uri: String)
    @Query("DELETE FROM embeddings WHERE photoUri = :uri") suspend fun invalidate(uri: String)
    @Query("DELETE FROM photo_tags WHERE photoUri = :uri") suspend fun invalidateTags(uri: String)
}

@Dao
interface EmbeddingDao {
    @Query("SELECT * FROM embeddings WHERE photoUri = :uri AND modelId = :modelId AND revision = :revision")
    suspend fun find(uri: String, modelId: String, revision: String): EmbeddingEntity?
    @Upsert suspend fun upsert(embedding: EmbeddingEntity)

    @Query("SELECT * FROM embeddings WHERE modelId = :modelId AND revision = :revision ORDER BY photoUri")
    suspend fun forModel(modelId: String, revision: String): List<EmbeddingEntity>

    @Query("SELECT photoUri FROM embeddings WHERE modelId = :modelId AND revision = :revision " +
        "AND dimensions != :dimensions ORDER BY photoUri LIMIT 1")
    suspend fun dimensionMismatch(modelId: String, revision: String, dimensions: Int): String?

    @Query("SELECT COUNT(*) FROM embeddings WHERE modelId = :modelId AND revision = :revision")
    suspend fun count(modelId: String, revision: String): Int
}

@Dao
interface TagDao {
    @Upsert suspend fun upsertAll(tags: List<PhotoTagEntity>)
    @Query("DELETE FROM photo_tags WHERE photoUri = :uri") suspend fun deleteFor(uri: String)
    @Query("SELECT * FROM photo_tags WHERE version = :version") suspend fun forVersion(version: String): List<PhotoTagEntity>
    @Query("SELECT * FROM photo_tags WHERE photoUri = :uri AND version = :version ORDER BY score DESC")
    suspend fun forPhoto(uri: String, version: String): List<PhotoTagEntity>

    @Query("SELECT label, COUNT(*) AS photos FROM photo_tags WHERE version = :version AND score >= :minScore " +
        "GROUP BY label ORDER BY photos DESC, label LIMIT :limit")
    suspend fun topLabels(version: String, minScore: Float, limit: Int): List<LabelCount>

    @Query("SELECT e.photoUri FROM embeddings e WHERE e.modelId = :modelId AND e.revision = :revision AND NOT EXISTS " +
        "(SELECT 1 FROM photo_tags t WHERE t.photoUri = e.photoUri AND t.version = :version) ORDER BY e.photoUri")
    suspend fun untagged(modelId: String, revision: String, version: String): List<String>

    @Query("DELETE FROM photo_tags WHERE version != :version") suspend fun deleteOtherVersions(version: String)
}

@Database(entities = [PhotoEntity::class, EmbeddingEntity::class, PhotoTagEntity::class], version = 2, exportSchema = true)
abstract class GalleryDatabase : RoomDatabase() {
    abstract fun photos(): PhotoDao
    abstract fun embeddings(): EmbeddingDao
    abstract fun tags(): TagDao

    companion object {
        /** v1 -> v2: capture date for Turkish date queries and the Turkish concept tag index. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `photos` ADD COLUMN `dateTakenMillis` INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS `photo_tags` (`photoUri` TEXT NOT NULL, `version` TEXT NOT NULL, " +
                    "`label` TEXT NOT NULL, `score` REAL NOT NULL, PRIMARY KEY(`photoUri`, `version`, `label`), " +
                    "FOREIGN KEY(`photoUri`) REFERENCES `photos`(`uri`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_photo_tags_version_label` ON `photo_tags` (`version`, `label`)")
            }
        }
    }
}
