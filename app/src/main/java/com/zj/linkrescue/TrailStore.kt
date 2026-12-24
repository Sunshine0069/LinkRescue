package com.zj.linkrescue

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(primaryKeys = ["owner", "session", "at"])
data class TrailPoint(
    val owner: String, val session: String, val at: Long,
    val latitude: Double, val longitude: Double, val accuracy: Double, val system: String,
    val placeName: String? = null, val source: String? = null
)

data class TrailSummary(val session: String, val started: Long, val ended: Long, val count: Int)

@Dao
interface Trails {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(point: TrailPoint)

    @Query("""SELECT session, MIN(at) AS started, MAX(at) AS ended, COUNT(*) AS count
        FROM TrailPoint WHERE owner=:owner GROUP BY session ORDER BY started DESC""")
    fun history(owner: String): Flow<List<TrailSummary>>

    @Query("SELECT * FROM TrailPoint WHERE owner=:owner AND session=:session ORDER BY at")
    fun points(owner: String, session: String): Flow<List<TrailPoint>>

    @Query("DELETE FROM TrailPoint WHERE owner=:owner AND session=:session")
    suspend fun delete(owner: String, session: String)
}

// Separate history from the reliable outbox so existing SOS records need no migration.
@Database(entities = [TrailPoint::class], version = 2, exportSchema = false)
abstract class TrailStore : RoomDatabase() {
    abstract fun trails(): Trails
    companion object {
        internal val addLocationDetails = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE TrailPoint ADD COLUMN placeName TEXT")
                db.execSQL("ALTER TABLE TrailPoint ADD COLUMN source TEXT")
            }
        }

        fun open(context: Context) = Room.databaseBuilder(context.applicationContext,
            TrailStore::class.java, "trails.db").addMigrations(addLocationDetails).build()
    }
}
