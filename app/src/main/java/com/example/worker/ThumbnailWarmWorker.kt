package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.ZipSlideApp

class ThumbnailWarmWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ZipSlideApp ?: return Result.failure()
        return try {
            app.container.zips.warmMissingThumbnails { done, total ->
                setProgressAsync(workDataOf("done" to done, "total" to total))
            }
            Result.success()
        } catch (_: Throwable) {
            Result.failure()
        }
    }
}
