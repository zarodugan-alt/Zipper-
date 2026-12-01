package com.example.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.R
import com.example.ZipSlideApp

class ExtractWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ZipSlideApp ?: return Result.failure()
        val zipPath = inputData.getString(KEY_ZIP_PATH) ?: return Result.failure()
        val mode = inputData.getString(KEY_MODE) ?: MODE_EXTRACT
        val destUriStr = inputData.getString(KEY_DEST_URI)

        val zip = app.container.zips.getZipItem(zipPath) ?: return Result.failure()
        ensureChannel()
        setForeground(createForegroundInfo(title = zip.displayName, progress = 0, max = 100, indeterminate = true))

        return try {
            when (mode) {
                MODE_EXTRACT -> {
                    val destUri = Uri.parse(destUriStr ?: return Result.failure())
                    app.container.zips.extractAll(zip, destUri).collect { prog ->
                        setProgress(
                            workDataOf(
                                KEY_DONE to prog.done,
                                KEY_TOTAL to prog.total,
                                KEY_CURRENT_NAME to prog.currentName
                            )
                        )
                        setForeground(
                            createForegroundInfo(
                                title = "Extracting ${zip.displayName}",
                                progress = prog.done,
                                max = prog.total.coerceAtLeast(1),
                                indeterminate = false
                            )
                        )
                    }
                }

                MODE_GALLERY -> {
                    app.container.zips.extractToGallery(zip).collect { prog ->
                        setProgress(
                            workDataOf(
                                KEY_DONE to prog.done,
                                KEY_TOTAL to prog.total,
                                KEY_CURRENT_NAME to prog.currentName
                            )
                        )
                        setForeground(
                            createForegroundInfo(
                                title = "Saving ${zip.displayName} to Gallery",
                                progress = prog.done,
                                max = prog.total.coerceAtLeast(1),
                                indeterminate = false
                            )
                        )
                    }
                }

                MODE_COPY -> {
                    val destUri = Uri.parse(destUriStr ?: return Result.failure())
                    setProgress(workDataOf(KEY_DONE to 0, KEY_TOTAL to 1, KEY_CURRENT_NAME to zip.displayName))
                    val res = app.container.zips.copyTo(zip, destUri)
                    if (res.isFailure) return Result.failure(workDataOf(KEY_ERROR to (res.exceptionOrNull()?.message ?: "Copy failed")))
                    setProgress(workDataOf(KEY_DONE to 1, KEY_TOTAL to 1, KEY_CURRENT_NAME to "Done"))
                }

                MODE_MOVE -> {
                    val destUri = Uri.parse(destUriStr ?: return Result.failure())
                    setProgress(workDataOf(KEY_DONE to 0, KEY_TOTAL to 1, KEY_CURRENT_NAME to zip.displayName))
                    val res = app.container.zips.moveTo(zip, destUri)
                    if (res.isFailure) return Result.failure(workDataOf(KEY_ERROR to (res.exceptionOrNull()?.message ?: "Move failed")))
                    setProgress(workDataOf(KEY_DONE to 1, KEY_TOTAL to 1, KEY_CURRENT_NAME to "Done"))
                }
            }
            Result.success()
        } catch (t: Throwable) {
            Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Operation failed")))
        }
    }

    /** Required for expedited work on Android 11 and below, otherwise WorkManager throws. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        ensureChannel()
        return createForegroundInfo(title = "Preparing…", progress = 0, max = 100, indeterminate = true)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Archive Operations",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun createForegroundInfo(
        title: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean
    ): ForegroundInfo {
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(if (indeterminate) "Preparing..." else "$progress / $max")
            .setOngoing(true)
            .setProgress(max, progress, indeterminate)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "zipslide_transfers"
        const val NOTIFICATION_ID = 4102
        const val KEY_ZIP_PATH = "zip_path"
        const val KEY_DEST_URI = "dest_uri"
        const val KEY_MODE = "mode"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_CURRENT_NAME = "current_name"
        const val KEY_ERROR = "error"

        const val MODE_EXTRACT = "extract"
        const val MODE_GALLERY = "gallery"
        const val MODE_COPY = "copy"
        const val MODE_MOVE = "move"
    }
}
