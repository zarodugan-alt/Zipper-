package com.example

import android.app.Application
import com.example.data.db.AppDatabase
import com.example.data.db.ScanCacheDao
import com.example.data.db.ZipMetaDao
import com.example.data.settings.SettingsRepository
import com.example.data.volume.VolumeRepository
import com.example.data.zip.ZipRepository
import com.example.worker.WorkCoordinator

class AppContainer(app: Application) {
    private val database: AppDatabase by lazy { AppDatabase.get(app) }
    val settings: SettingsRepository by lazy { SettingsRepository(app) }
    val metaDao: ZipMetaDao by lazy { database.zipMetaDao() }
    val scanCache: ScanCacheDao by lazy { database.scanCacheDao() }
    val volumes: VolumeRepository by lazy { VolumeRepository(app) }
    val zips: ZipRepository by lazy { ZipRepository(app, settings, metaDao, volumes, scanCache) }
    val works: WorkCoordinator by lazy { WorkCoordinator(app) { force -> zips.requestScan(force) } }
}
