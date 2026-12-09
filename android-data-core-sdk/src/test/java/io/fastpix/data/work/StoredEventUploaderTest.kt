package io.fastpix.data.work

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.repository.EventApiService
import io.fastpix.data.domain.repository.EventDispatcher
import io.fastpix.data.pref.EventPersistenceManager
import io.fastpix.data.storage.AnalyticsDatabase
import io.fastpix.data.storage.EventStore
import io.fastpix.data.utils.NetworkTracker
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.io.IOException

/** The live sender and the upload worker, both real, against a server that accepts events before it answers */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoredEventUploaderTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.IO)
    private lateinit var database: AnalyticsDatabase
    private lateinit var store: EventStore

    private val accepted = mutableListOf<String?>()
    private val firstAccepted = CompletableDeferred<Unit>()
    /** The first answer waits for this; completed exceptionally, the first request fails */
    private val answer = CompletableDeferred<Unit>()

    private val api = object : EventApiService {
        override suspend fun sendEvents(eventRequest: EventRequest): Response<Unit> {
            val first = synchronized(accepted) {
                eventRequest.events.forEach { accepted += (it as PlayEvent).viewSequenceNumber }
                firstAccepted.complete(Unit)
            }
            if (first) answer.await()
            return Response.success(Unit)
        }
    }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AnalyticsDatabase::class.java).build()
        store = EventStore(database, EventPersistenceManager(context))
        mockkObject(DependencyContainer)
        every { DependencyContainer.getContext() } returns context
        every { DependencyContainer.getEventStore() } returns store
        every { DependencyContainer.getEventApiService() } returns api
        mockkObject(EventUploadScheduler)
        every { EventUploadScheduler.schedule(any()) } just runs
    }

    @After
    fun tearDown() {
        answer.complete(Unit)
        scope.cancel()
        Thread.sleep(200)
        database.close()
        unmockkAll()
    }

    private fun accepted() = synchronized(accepted) { accepted.toList() }
    private fun event(number: Int) = PlayEvent(viewId = "view-1", viewSequenceNumber = "$number", eventName = "play")
    private fun worker() = scope.async { TestListenableWorkerBuilder<EventUploadWorker>(context).build().doWork() }

    /** A player with three events, whose live sender (every 10 s) has just sent them and waits for the answer */
    private suspend fun liveSendInProgress(): EventDispatcher {
        val network = mockk<NetworkTracker>(relaxed = true)
        every { network.isNetworkAvailable } returns MutableStateFlow(true)
        val dispatcher = EventDispatcher(api, network, context)
        (1..3).forEach { dispatcher.dispatchEvent(event(it)) }
        withTimeout(20_000) { firstAccepted.await() }
        return dispatcher
    }

    @Test
    fun `a worker starting during a live send does not send the same events`() = runBlocking {
        val dispatcher = liveSendInProgress()
        store.onNewEvent(event(4))
        val worker = worker()
        delay(500)
        answer.complete(Unit)
        assertEquals(ListenableWorker.Result.success(), withTimeout(10_000) { worker.await() })
        assertEquals(listOf("1", "2", "3", "4"), accepted())
        dispatcher.flushAndShutdown()
    }

    @Test
    fun `closing the video during a live send neither waits for it nor sends its events again`() = runBlocking {
        val dispatcher = liveSendInProgress()
        dispatcher.dispatchEvent(event(4))
        val start = System.nanoTime()
        dispatcher.flushAndShutdown()
        assertTrue("closing waited for the network", System.nanoTime() - start < 2_000_000_000)
        val worker = worker()
        delay(500)
        answer.complete(Unit)
        assertEquals(ListenableWorker.Result.success(), withTimeout(10_000) { worker.await() })
        assertEquals(listOf("1", "2", "3", "4"), accepted())
        assertTrue(store.getAllSessions().isEmpty())
    }

    @Test
    fun `a worker stopped during its send does not make the next one send the events again`() = runBlocking {
        (1..3).forEach { store.onNewEvent(event(it)) }
        val stopped = worker()
        withTimeout(10_000) { firstAccepted.await() }
        stopped.cancel()
        val next = worker()
        delay(500)
        answer.complete(Unit)
        assertEquals(ListenableWorker.Result.success(), withTimeout(10_000) { next.await() })
        assertEquals(listOf("1", "2", "3"), accepted())
    }

    @Test
    fun `a send that fails lets the next sender in, with the events kept`() = runBlocking {
        (1..3).forEach { store.onNewEvent(event(it)) }
        val failing = worker()
        withTimeout(10_000) { firstAccepted.await() }
        val next = worker()
        answer.completeExceptionally(IOException("connection lost"))
        assertEquals(ListenableWorker.Result.retry(), withTimeout(10_000) { failing.await() })
        assertEquals(ListenableWorker.Result.success(), withTimeout(10_000) { next.await() })
        assertEquals(listOf("1", "2", "3", "1", "2", "3"), accepted())
        assertTrue(store.getAllSessions().all { store.loadSessionEvents(it.sessionId, 10).isEmpty() })
    }
}
