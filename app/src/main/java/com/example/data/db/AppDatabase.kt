package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ZipMeta::class, ScanCacheEntry::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun zipMetaDao(): ZipMetaDao
    abstract fun scanCacheDao(): ScanCacheDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** v2: two-phase scanning (inspected flag) + cached cover entry name. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE scan_cache ADD COLUMN inspected INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE scan_cache ADD COLUMN coverEntry TEXT")
                // Force re-inspection so every row gets a cover entry recorded.
                db.execSQL("UPDATE scan_cache SET lastModified = -1")
            }
        }

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "zipslide.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
