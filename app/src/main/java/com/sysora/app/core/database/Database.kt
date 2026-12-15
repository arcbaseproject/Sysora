package com.sysora.app.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** The value a target had before Sysora first changed it. Kept until restored. */
@Entity(tableName = "original_values")
data class OriginalValueEntity(
    @PrimaryKey val key: String,
    val label: String,
    val value: String,
    val savedAt: Long,
)

@Entity(tableName = "operations")
data class OperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val batchId: String,
    val timestamp: Long,
    val kind: String,
    val key: String,
    val label: String,
    val oldValue: String?,
    val newValue: String?,
    val success: Boolean,
    val message: String,
)

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** JSON array of {key, value}. */
    val entries: String,
    val createdAt: Long,
)

@Entity(tableName = "benchmarks")
data class BenchmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val cpuSingle: Double,
    val cpuMulti: Double,
    val memoryGbps: Double,
    val latencyAvgMs: Double,
    val latencyP95Ms: Double,
    val frameP95Ms: Double?,
    val jankPercent: Double?,
    val thermalStart: Int?,
    val thermalEnd: Int?,
    val appliedChanges: Int,
)

@Entity(tableName = "battery_samples")
data class BatterySampleEntity(
    @PrimaryKey val timestamp: Long,
    val level: Int,
    val temperatureC: Float?,
    val currentMa: Int?,
    val charging: Boolean,
)

@Dao
interface OriginalDao {
    @Query("SELECT * FROM original_values ORDER BY savedAt")
    fun observe(): Flow<List<OriginalValueEntity>>

    @Query("SELECT * FROM original_values ORDER BY savedAt")
    suspend fun all(): List<OriginalValueEntity>

    @Query("SELECT * FROM original_values WHERE `key` = :key")
    suspend fun get(key: String): OriginalValueEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(e: OriginalValueEntity)

    @Query("DELETE FROM original_values WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface OperationDao {
    @Query("SELECT * FROM operations ORDER BY id DESC LIMIT 500")
    fun observe(): Flow<List<OperationEntity>>

    @Query("SELECT * FROM operations WHERE batchId = :batchId ORDER BY id")
    suspend fun batch(batchId: String): List<OperationEntity>

    @Insert
    suspend fun insert(e: OperationEntity)

    @Query("SELECT COUNT(*) FROM original_values")
    suspend fun activeChangeCount(): Int

    @Query("DELETE FROM operations")
    suspend fun clear()
}

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY createdAt DESC")
    fun observe(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun get(id: Long): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: ProfileEntity): Long

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface BenchmarkDao {
    @Query("SELECT * FROM benchmarks ORDER BY timestamp DESC LIMIT 50")
    fun observe(): Flow<List<BenchmarkEntity>>

    @Insert
    suspend fun insert(e: BenchmarkEntity)
}

@Dao
interface BatteryDao {
    @Query("SELECT * FROM battery_samples WHERE timestamp >= :since ORDER BY timestamp")
    fun observeSince(since: Long): Flow<List<BatterySampleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(e: BatterySampleEntity)

    @Query("DELETE FROM battery_samples WHERE timestamp < :before")
    suspend fun prune(before: Long)
}

@Database(
    entities = [OriginalValueEntity::class, OperationEntity::class, ProfileEntity::class, BenchmarkEntity::class, BatterySampleEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class SysoraDatabase : RoomDatabase() {
    abstract fun originals(): OriginalDao
    abstract fun operations(): OperationDao
    abstract fun profiles(): ProfileDao
    abstract fun benchmarks(): BenchmarkDao
    abstract fun battery(): BatteryDao

    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, SysoraDatabase::class.java, "sysora.db").build()
    }
}
