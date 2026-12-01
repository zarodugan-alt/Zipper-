package com.example.worker

import android.app.Application
import android.net.Uri
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.model.ExtractProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

sealed interface TransferStatus {
    data class Running(val progress: ExtractProgress) : TransferStatus
    data object Succeeded : TransferStatus
    data class Failed(val message: String) : TransferStatus
    data object Cancelled : TransferStatus
}

class WorkCoordinator(
    private val app: Application,
    private val requestScan: (force: Boolean) -> Unit,
) {

    /**
     * Starts a library scan right away in the app process. (Scans used to go through
     * WorkManager, which can defer expedited work and left the library empty after a grant.)
     */
    fun enqueueScan(replace: Boolean = false) {
        runCatching { requestScan(replace) }
    }

    fun startTransfer(
        mode: String,
        zipPath: String,
        destDirUri: Uri?
    ): UUID {
        return WorkScheduler.enqueueTransfer(app, mode, zipPath, destDirUri)
    }

    fun observeTransfer(workId: UUID): Flow<TransferStatus> {
        return WorkManager.getInstance(app).getWorkInfoByIdFlow(workId).map { info ->
            if (info == null) {
                TransferStatus.Cancelled
            } else {
                when (info.state) {
                    WorkInfo.State.ENQUEUED,
                    WorkInfo.State.RUNNING,
                    WorkInfo.State.BLOCKED -> {
                        val done = info.progress.getInt(ExtractWorker.KEY_DONE, 0)
                        val total = info.progress.getInt(ExtractWorker.KEY_TOTAL, 1)
                        val name = info.progress.getString(ExtractWorker.KEY_CURRENT_NAME).orEmpty()
                        TransferStatus.Running(ExtractProgress(done, total, name))
                    }

                    WorkInfo.State.SUCCEEDED -> TransferStatus.Succeeded
                    WorkInfo.State.FAILED -> TransferStatus.Failed(
                        info.outputData.getString(ExtractWorker.KEY_ERROR) ?: "Operation failed."
                    )

                    WorkInfo.State.CANCELLED -> TransferStatus.Cancelled
                }
            }
        }
    }

    fun cancelWork(workId: UUID) {
        runCatching { WorkManager.getInstance(app).cancelWorkById(workId) }
    }
}
