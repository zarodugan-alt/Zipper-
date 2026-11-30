package com.example.worker

import android.content.Context
import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.UUID

object WorkScheduler {
    const val UNIQUE_SCAN_WORK = "scan"
    const val UNIQUE_WARM_WORK = "warm-thumbs"

    fun enqueueScan(context: Context, replace: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_SCAN_WORK,
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueWarmThumbs(context: Context) {
        val request = OneTimeWorkRequestBuilder<ThumbnailWarmWorker>()
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_WARM_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun enqueueTransfer(
        context: Context,
        mode: String,
        zipPath: String,
        destDirUri: Uri?
    ): UUID {
        val request = OneTimeWorkRequestBuilder<ExtractWorker>()
            .setInputData(
                workDataOf(
                    ExtractWorker.KEY_MODE to mode,
                    ExtractWorker.KEY_ZIP_PATH to zipPath,
                    ExtractWorker.KEY_DEST_URI to destDirUri?.toString()
                )
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueue(request)
        return request.id
    }
}
