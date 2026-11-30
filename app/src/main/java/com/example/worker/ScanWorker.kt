package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.ZipSlideApp

class ScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ZipSlideApp ?: return Result.failure()
        return try {
            app.container.volumes.refreshVolumes()
            app.container.zips.rescanNow()
            WorkScheduler.enqueueWarmThumbs(app)
            Result.success()
        } catch (t: Throwable) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
