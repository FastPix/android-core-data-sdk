package io.fastpix.data.work

import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.Metadata
import io.fastpix.data.domain.repository.EventApiService
import io.fastpix.data.storage.EventStore
import io.fastpix.data.storage.SessionEntity
import io.fastpix.data.storage.SessionStatus
import io.fastpix.data.utils.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Sends stored events for both the live sender, which runs while a player is open, and the upload
 * worker. They can run at the same time, so one batch is read, sent and deleted before the next is read.
 */
internal object StoredEventUploader {
    private const val MAX_BATCH_SIZE = 50

    private enum class Batch { SENT, REJECTED, NONE_LEFT }

    private val oneBatchAtATime = Mutex()

    /**
     * Uploads every stored event of one view, in batches that each hold that view only, and
     * deletes each batch once accepted. Returns false at the first batch the backend rejects
     */
    suspend fun uploadSession(tag: String, session: SessionEntity, store: EventStore, api: EventApiService): Boolean {
        while (true) {
            val batch = oneBatchAtATime.withLock {
                currentCoroutineContext().ensureActive()
                // A batch on its way is finished even if its sender is stopped (the video closed): the
                // backend may have accepted it already, and left in the store it would be sent again
                withContext(NonCancellable) { uploadBatch(tag, session, store, api) }
            }
            if (batch != Batch.SENT) return batch == Batch.NONE_LEFT
        }
    }

    private suspend fun uploadBatch(tag: String, session: SessionEntity, store: EventStore, api: EventApiService): Batch {
        val events = store.loadSessionEvents(session.sessionId, MAX_BATCH_SIZE)
        if (events.isEmpty()) {
            if (session.status == SessionStatus.COMPLETED) store.deleteSessionIfEmpty(session.sessionId)
            return Batch.NONE_LEFT
        }
        Logger.log(tag, "NETWORK_REQUEST_START: sessionId=${session.sessionId} batchSize=${events.size}")
        val response = api.sendEvents(
            EventRequest(
                metadata = Metadata(transmissionTimestamp = System.currentTimeMillis()),
                events = events.map { it.second }
            )
        )
        Logger.log(
            tag,
            "NETWORK_REQUEST_COMPLETE: sessionId=${session.sessionId} code=${response.code()} success=${response.isSuccessful}"
        )
        if (!response.isSuccessful) {
            Logger.logWarning(tag, "Upload failed for session=${session.sessionId}, viewId=${session.viewId}, code=${response.code()}")
            return Batch.REJECTED
        }
        store.deleteUploadedEvents(events.map { it.first })
        return Batch.SENT
    }
}
