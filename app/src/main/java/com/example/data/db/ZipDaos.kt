package com.example.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ZipMetaDao {
    @Query("SELECT * FROM zip_meta WHERE path = :path")
    suspend fun get(path: String): ZipMeta?

    @Query("SELECT * FROM zip_meta")
    fun observeAll(): Flow<List<ZipMeta>>

    @Upsert
    suspend fun upsert(meta: ZipMeta)

    @Query("DELETE FROM zip_meta WHERE path = :path")
    suspend fun delete(path: String)

    @Query("SELECT path FROM zip_meta")
    suspend fun allPaths(): List<String>
}

@Dao
interface ScanCacheDao {
    @Query("SELECT * FROM scan_cache ORDER BY fileName COLLATE NOCASE")
    fun observeAll(): Flow<List<ScanCacheEntry>>

    @Query("SELECT * FROM scan_cache ORDER BY fileName COLLATE NOCASE")
    suspend fun getAll(): List<ScanCacheEntry>

    @Query("SELECT * FROM scan_cache WHERE path = :path")
    suspend fun getByPath(path: String): ScanCacheEntry?

    @Upsert
    suspend fun upsertAll(entries: List<ScanCacheEntry>)

    @Upsert
    suspend fun upsert(entry: ScanCacheEntry)

    @Query("DELETE FROM scan_cache WHERE path = :path")
    suspend fun deleteByPath(path: String)

    @Query("DELETE FROM scan_cache WHERE path IN (:paths)")
    suspend fun deleteByPathsChunk(paths: List<String>)

    @Transaction
    suspend fun deleteByPaths(paths: List<String>) {
        // SQLite caps bound variables (999 on older devices), so delete in chunks.
        paths.chunked(500).forEach { deleteByPathsChunk(it) }
    }

    @Query("DELETE FROM scan_cache WHERE path NOT IN (:live)")
    suspend fun pruneMissing(live: List<String>)

    @Query("DELETE FROM scan_cache WHERE volumeId = :volumeId")
    suspend fun clearVolume(volumeId: String)

    @Query("SELECT path FROM scan_cache WHERE volumeId = :volumeId")
    suspend fun pathsForVolume(volumeId: String): List<String>
}
