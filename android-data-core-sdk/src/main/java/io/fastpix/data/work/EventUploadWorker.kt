package io.fastpix.data.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.sdkBuild.SDKBuildConfig
import io.fastpix.data.utils.Logger
import kotlinx.coroutines.CancellationException

class EventUploadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "EventUploadWorker"
    }

    override suspend fun doWork(): Result {
        return try {
            Logger.log(
                TAG,
                "WORK_START: workId=$id attempt=$runAttemptCount"
            )
            ensureContainerReady()
            val eventStore = DependencyContainer.getEventStore()
            val apiService = DependencyContainer.getEventApiService()

            val allSessions = eventStore.getAllSessions()
            if (allSessions.isEmpty()) {
                Logger.log(TAG, "No sessions to upload")
                return Result.success()
            }
            Logger.log(TAG, "UPLOAD_SCAN: sessions=${allSessions.size}")

            for (session in allSessions) {
                // A failed batch stops the run; the stored events stay and the retry sends them again
                if (!StoredEventUploader.uploadSession(TAG, session, eventStore, apiService)) return Result.retry()
            }

            Logger.log(TAG, "WORK_COMPLETE: workId=$id result=success")
            Result.success()
        } catch (ce: CancellationException) {
            Logger.logWarning(TAG, "WORK_CANCELLED: workId=$id reason=${ce.message}")
            throw ce
        } catch (e: Exception) {
            Logger.logError(TAG, "Upload worker failed: ${e.message}", e)
            Result.retry()
        }
    }

    private fun ensureContainerReady() {
        try {
            DependencyContainer.getContext()
        } catch (_: IllegalStateException) {
            DependencyContainer.initialize(applicationContext)
        }

        if (SDKBuildConfig.SDK_URL.isBlank()) {
            val savedSdkUrl = DependencyContainer.getViewerPref()?.getSdkUrl()
            if (!savedSdkUrl.isNullOrBlank()) {
                SDKBuildConfig.SDK_URL = savedSdkUrl
            }
        }
    }

}
