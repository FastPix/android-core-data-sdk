package io.fastpix.data.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import io.fastpix.data.utils.Logger
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps one upload waiting whenever there are stored events. A worker uploads everything stored when
 * it starts, so one that has not started yet covers every event stored before it: a second one is
 * needed only behind a worker already running, which may have read past the newest events.
 */
object EventUploadScheduler {
    private const val TAG = "EventUploadScheduler"
    private const val UNIQUE_UPLOAD_WORK_NAME = "fastpix_event_upload"

    /** One thread, so each check sees the work the one before it added */
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "fastpix-upload-scheduler").apply { isDaemon = true }
    }

    /** A check is queued and has not started; it will cover this call too */
    private val checkQueued = AtomicBoolean(false)

    /** Call after the events are stored. Returns at once: WorkManager's database is never read on the caller's thread */
    fun schedule(context: Context) {
        val appContext = context.applicationContext
        if (!checkQueued.compareAndSet(false, true)) return
        executor.execute {
            checkQueued.set(false)
            try {
                enqueueIfNeeded(WorkManager.getInstance(appContext))
            } catch (e: Exception) {
                // The events stay stored; the next event, or the next SDK start, schedules again
                Logger.logError(TAG, "WORK_SCHEDULE_FAILED: ${e.message}", e)
            }
        }
    }

    private fun enqueueIfNeeded(workManager: WorkManager) {
        val unfinished = workManager.getWorkInfos(
            WorkQuery.Builder.fromUniqueWorkNames(listOf(UNIQUE_UPLOAD_WORK_NAME))
                .addStates(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED, WorkInfo.State.RUNNING))
                .build()
        ).get()
        if (unfinished.any { it.state != WorkInfo.State.RUNNING }) return

        // KEEP with nothing unfinished starts over and deletes the finished uploads. Appending to them
        // kept every one, and thousands after a day of viewing made each new one take seconds to add
        val policy = if (unfinished.isEmpty()) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.APPEND_OR_REPLACE
        val request = OneTimeWorkRequestBuilder<EventUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        Logger.log(TAG, "WORK_ENQUEUE_REQUEST: newWorkId=${request.id} policy=$policy running=${unfinished.size}")
        workManager.enqueueUniqueWork(UNIQUE_UPLOAD_WORK_NAME, policy, request).result.get()
    }
}
