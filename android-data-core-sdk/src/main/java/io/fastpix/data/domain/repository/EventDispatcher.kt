package io.fastpix.data.domain.repository

import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.Metadata
import io.fastpix.data.domain.model.events.BaseEvent
import io.fastpix.data.storage.EventStore
import io.fastpix.data.pipeline.EventQueue
import io.fastpix.data.storage.SessionEntity
import io.fastpix.data.storage.SessionStatus
import io.fastpix.data.utils.Logger
import io.fastpix.data.utils.NetworkTracker
import io.fastpix.data.work.EventUploadScheduler
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated analytics worker and event pipeline. All analytics operations run on a single
 * [analyticsScope] (SupervisorJob + Dispatchers.IO) for ordered processing and thread safety.
 *
 * Pipeline: Player Event → Event Queue (memory) → Room persistence → WorkManager upload.
 *
 * Events are only accepted via [enqueue] (exposed as [dispatchEvent] for API compatibility).
 * Player adapters must not send to the network directly; they push to this dispatcher only.
 */
class EventDispatcher(
    private val eventApiService: EventApiService,
    private val networkTracker: NetworkTracker,
    private val context: android.content.Context
) {
    companion object {
        private const val TAG = "EventDispatcher"
        private const val DRAIN_CHUNK_SIZE = 100
        private const val UPLOAD_INTERVAL_MS = 10_000L
        private const val UPLOAD_BATCH_SIZE = 50
    }

    private val analyticsJob = SupervisorJob()
    private val analyticsScope = CoroutineScope(analyticsJob + Dispatchers.IO)
    private val eventQueue = EventQueue(EventQueue.DEFAULT_CAPACITY)

    private val isNetworkAvailable = AtomicBoolean(false)
    private val isShuttingDown = AtomicBoolean(false)

    private var pipelineJob: Job? = null
    private var uploadJob: Job? = null

    init {
        startNetworkMonitoring()
        startPipeline()
        startPeriodicUpload()
    }

    /**
     * Enqueue an event. All events (including viewBegin/playerReady) go through this path.
     * Does nothing if dispatcher is shutting down.
     */
    fun enqueue(event: BaseEvent): Boolean {
        if (isShuttingDown.get()) {
            Logger.logWarning(TAG, "EVENT_ENQUEUE_SKIPPED: dispatcher shutting down")
            return false
        }
        if (!eventQueue.enqueue(event)) {
            Logger.logWarning(TAG, "EVENT_ENQUEUE_SKIPPED: queue closed event=${event.eventName}")
            return false
        }
        Logger.log(
            TAG,
            "${Logger.EVENT_ENQUEUED}: ${event.eventName} queueSize=${eventQueue.size}"
        )
        return true
    }

    /** Callbacks that run once an event has been written to the Room event store, by event identity */
    private val persistCallbacks = java.util.IdentityHashMap<BaseEvent, () -> Unit>()

    /**
     * Same as [enqueue]. [onPersisted] runs after the event is written to Room, on the pipeline's
     * thread; it never runs for an event that is rejected or whose write fails.
     */
    fun dispatchEvent(eventData: BaseEvent, onPersisted: (() -> Unit)? = null): Boolean {
        if (onPersisted != null) synchronized(persistCallbacks) { persistCallbacks[eventData] = onPersisted }
        val accepted = enqueue(eventData)
        if (!accepted && onPersisted != null) synchronized(persistCallbacks) { persistCallbacks.remove(eventData) }
        return accepted
    }

    private suspend fun persist(eventStore: EventStore, event: BaseEvent) {
        val persisted = eventStore.onNewEvent(event)
        val callback = synchronized(persistCallbacks) { persistCallbacks.remove(event) }
        if (persisted) callback?.invoke()
    }

    private fun startNetworkMonitoring() {
        analyticsScope.launch {
            networkTracker.isNetworkAvailable.collect { available ->
                val was = isNetworkAvailable.get()
                isNetworkAvailable.set(available)
                if (!was && available) {
                    Logger.log(TAG, "Network restored, scheduling upload worker")
                    EventUploadScheduler.schedule(context)
                } else if (was && !available) {
                    Logger.logWarning(TAG, "Network lost, events will stay in Room")
                }
            }
        }
    }

    private fun startPipeline() {
        pipelineJob = analyticsScope.launch {
            while (isActive && !isShuttingDown.get()) {
                try {
                    val eventStore = DependencyContainer.getEventStore()

                    // Not cancellable: events taken off the queue are always written, or a shutdown
                    // landing mid-write would lose them (they are no longer in the queue to drain)
                    val drained = withContext(NonCancellable) {
                        mutableListOf<BaseEvent>().also { drained ->
                            eventQueue.drainTo(drained, DRAIN_CHUNK_SIZE)
                            drained.forEach { persist(eventStore, it) }
                        }
                    }
                    if (drained.isNotEmpty()) {
                        Logger.log(TAG, "${Logger.EVENT_BATCHED}: ${drained.size} events")
                        EventUploadScheduler.schedule(context)
                    }

                    delay(500)
                } catch (e: CancellationException) {
                    break
                } catch (e: Exception) {
                    Logger.logError(TAG, "Pipeline error", e)
                    delay(1000)
                }
            }
        }
    }

    private fun startPeriodicUpload() {
        uploadJob = analyticsScope.launch {
            while (isActive && !isShuttingDown.get()) {
                delay(UPLOAD_INTERVAL_MS)
                if (!isNetworkAvailable.get()) continue
                try {
                    uploadPendingEvents()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.logError(TAG, "Periodic upload failed", e)
                }
            }
        }
    }

    private suspend fun uploadPendingEvents() {
        val eventStore = DependencyContainer.getEventStore()
        for (session in eventStore.getAllSessions()) {
            if (isShuttingDown.get()) return
            // A failed batch stops this round; its events stay stored for the next one
            if (!uploadSession(eventStore, session)) return
        }
    }

    /**
     * Uploads every stored event of one view, in batches that each hold that view only, and
     * deletes each batch once accepted. Returns false at the first batch the backend rejects
     */
    private suspend fun uploadSession(eventStore: EventStore, session: SessionEntity): Boolean {
        while (true) {
            val events = eventStore.loadSessionEvents(session.sessionId, UPLOAD_BATCH_SIZE)
            if (events.isEmpty()) {
                if (session.status == SessionStatus.COMPLETED) {
                    eventStore.deleteSessionIfEmpty(session.sessionId)
                }
                return true
            }

            val request = EventRequest(
                metadata = Metadata(transmissionTimestamp = System.currentTimeMillis()),
                events = events.map { it.second }
            )
            Logger.log(
                TAG,
                "PERIODIC_UPLOAD: sessionId=${session.sessionId} batchSize=${events.size}"
            )

            val response = eventApiService.sendEvents(request)
            if (!response.isSuccessful) {
                Logger.logWarning(
                    TAG,
                    "PERIODIC_UPLOAD_FAILED: sessionId=${session.sessionId} code=${response.code()}"
                )
                return false
            }

            eventStore.deleteUploadedEvents(events.map { it.first })
            Logger.log(
                TAG,
                "PERIODIC_UPLOAD_SUCCESS: sessionId=${session.sessionId} uploaded=${events.size}"
            )
        }
    }

    /**
     * Flush in-memory queue, persist remaining events, then shut down; the upload worker sends them.
     * Blocks until shutdown is complete. Must not be called concurrently with [enqueue].
     */
    fun flushAndShutdown() {
        if (isShuttingDown.getAndSet(true)) return
        Logger.log(TAG, "${Logger.SDK_RELEASE_STARTED}: flushing and shutting down")
        runBlocking(Dispatchers.IO) {
            uploadJob?.cancel()
            // Waits for a write in progress, so nothing the pipeline already took is lost
            pipelineJob?.cancelAndJoin()

            eventQueue.close()
            val remaining = mutableListOf<BaseEvent>()
            eventQueue.drainAllTo(remaining)
            val eventStore = DependencyContainer.getEventStore()
            remaining.forEach { persist(eventStore, it) }

            // No upload here: the worker scheduled below uploads every stored view, one viewId
            // per request, and survives the process being killed during release
            eventStore.markActiveSessionsCompleted()
            EventUploadScheduler.schedule(context)
            analyticsJob.cancel()
        }
        Logger.log(TAG, "${Logger.SDK_RELEASE_COMPLETED}")
    }

    /**
     * Send persisted events (used by CleanupWorker after process restart).
     */
    suspend fun sendPersistedEvents(events: List<BaseEvent>): Pair<Boolean, List<BaseEvent>> {
        return Pair(true, events)
    }

    fun cleanThroughWorkManager(onCleanUpDone: (() -> Unit)? = null) {
        try {
            EventUploadScheduler.schedule(context)
            Logger.log(TAG, "Event upload worker scheduled")
        } catch (e: Exception) {
            Logger.logError(TAG, "Failed to schedule upload via WorkManager", e)
        }
        onCleanUpDone?.invoke()
    }

    suspend fun onSdkInitialized() {
        DependencyContainer.getEventStore().onSdkInitialized()
        EventUploadScheduler.schedule(context)
    }
}
