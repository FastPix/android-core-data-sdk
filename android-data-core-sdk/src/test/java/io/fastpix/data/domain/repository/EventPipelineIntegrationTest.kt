package io.fastpix.data.domain.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.tracking.FakePlayer
import io.fastpix.data.domain.tracking.PlayerStateTracker
import io.fastpix.data.domain.tracking.TrackedFields
import io.fastpix.data.pref.EventPersistenceManager
import io.fastpix.data.storage.AnalyticsDatabase
import io.fastpix.data.storage.EventEntity
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.storage.EventStore
import io.fastpix.data.storage.SessionEntity
import io.fastpix.data.storage.SessionStatus
import io.fastpix.data.utils.JsonSerializer
import io.fastpix.data.utils.NetworkTracker
import io.fastpix.data.work.EventUploadScheduler
import io.fastpix.data.work.EventUploadWorker
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The real event pipeline (dispatcher, queue, Room event store, upload worker) with an in-memory
 * database and a fake upload API. Proves when the change baseline moves, and that a failed upload
 * is retried by the worker with the stored events unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventPipelineIntegrationTest {

    /** Upload API that fails the first [failures] calls, then succeeds; records every request */
    private class FakeApi(private var failures: Int) : EventApiService {
        val requests = mutableListOf<EventRequest>()

        override suspend fun sendEvents(eventRequest: EventRequest): Response<Unit> {
            synchronized(requests) { requests += eventRequest }
            return if (failures-- > 0) Response.error(500, "".toResponseBody()) else Response.success(Unit)
        }
    }

    private lateinit var context: Context
    private lateinit var database: AnalyticsDatabase
    private lateinit var eventStore: EventStore
    private lateinit var networkTracker: NetworkTracker

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AnalyticsDatabase::class.java).build()
        eventStore = EventStore(database, EventPersistenceManager(context))

        mockkObject(DependencyContainer)
        every { DependencyContainer.getEventStore() } returns eventStore
        mockkObject(EventUploadScheduler)
        every { EventUploadScheduler.schedule(any()) } just runs
        networkTracker = mockk(relaxed = true)
        every { networkTracker.isNetworkAvailable } returns flowOf(false) // no periodic uploads

        PlayerStateTracker.reset()
    }

    @After
    fun tearDown() {
        database.close()
        unmockkAll()
    }

    private fun dispatcher(api: EventApiService) = EventDispatcher(api, networkTracker, context)

    private fun playEvent(viewId: String?) = PlayEvent(viewId = viewId, eventName = "play", videoId = "video-1")

    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private fun storedCount(viewId: String): Int = runBlocking {
        eventStore.getAllSessions().filter { it.viewId == viewId }
            .sumOf { eventStore.loadSessionEvents(it.sessionId, 100).size }
    }

    @Test
    fun `an event type from a newer SDK survives a downgrade and is uploaded exactly as stored`() {
        database.sessionDao().let { runBlocking { it.upsert(SessionEntity("session-1", "view-1", SessionStatus.COMPLETED, 0L)) } }
        // An ad event type from a newer SDK, as a downgrade would leave it in Room
        val future = """{"evna":"adfuture","veid":"view-1","vesqnu":"4","zzfuturekey":{"a":[1,2]},"_sv":2}"""
        runBlocking {
            database.eventDao().insert(EventEntity(sessionId = "session-1", eventData = future, createdAt = 0L))
            database.eventDao().insert(
                EventEntity(sessionId = "session-1", eventData = EventJsonCodec.serialize(playEvent("view-1"))!!, createdAt = 1L)
            )
        }

        val api = FakeApi(failures = 0)
        every { DependencyContainer.getEventApiService() } returns api
        val worker = TestListenableWorkerBuilder<EventUploadWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), runBlocking { worker.doWork() })

        val sent = JsonSerializer.json.encodeToJsonElement(EventRequest.serializer(), api.requests.single())
            .jsonObject["events"]!!.jsonArray
        val expected = JsonSerializer.json.parseToJsonElement(future).jsonObject - EventJsonCodec.FORMAT_VERSION_KEY
        // Every uploaded event carries its class name in "type"; the rest is the stored JSON, unchanged
        assertEquals(JsonObject(expected), JsonObject(sent[0].jsonObject - "type"))
        assertEquals(JsonPrimitive("io.fastpix.data.storage.StoredRawEvent"), sent[0].jsonObject["type"])
        assertEquals("play", sent[1].jsonObject["evna"]!!.let { (it as JsonPrimitive).content })
        assertEquals(0, runBlocking { database.eventDao().countBySessionId("session-1") })
    }

    @Test
    fun `a corrupt stored row is dropped and the rows after it still upload`() = runBlocking {
        database.sessionDao().upsert(SessionEntity("session-1", "view-1", SessionStatus.ACTIVE, 0L))
        database.eventDao().insert(EventEntity(sessionId = "session-1", eventData = "{\"evna\":\"pl", createdAt = 0L))
        database.eventDao().insert(EventEntity(sessionId = "session-1", eventData = "[1,2]", createdAt = 1L))
        database.eventDao().insert(
            EventEntity(sessionId = "session-1", eventData = EventJsonCodec.serialize(playEvent("view-1"))!!, createdAt = 2L)
        )

        val loaded = eventStore.loadSessionEvents("session-1", 100)

        assertEquals(listOf("play"), loaded.map { it.second.eventName })
        assertEquals(1, database.eventDao().countBySessionId("session-1"))
    }

    @Test
    fun `the commit runs only once the event is in Room`() {
        val dispatcher = dispatcher(FakeApi(failures = 0))
        val stored = AtomicBoolean(false)

        val accepted = dispatcher.dispatchEvent(playEvent("view-1")) {
            stored.set(storedCount("view-1") == 1) // already written when the callback runs
        }

        assertTrue(accepted)
        assertTrue("callback never ran", waitUntil { stored.get() })
        dispatcher.flushAndShutdown()
    }

    @Test
    fun `a failed Room write never commits`() {
        val dispatcher = dispatcher(FakeApi(failures = 0))
        val committed = AtomicBoolean(false)

        // No viewId: the event store refuses to write it
        assertTrue(dispatcher.dispatchEvent(playEvent(viewId = null)) { committed.set(true) })

        dispatcher.flushAndShutdown() // drains and attempts every queued write
        assertFalse(committed.get())
    }

    @Test
    fun `a rejected enqueue never commits`() {
        val dispatcher = dispatcher(FakeApi(failures = 0))
        dispatcher.flushAndShutdown()
        val committed = AtomicBoolean(false)

        assertFalse(dispatcher.dispatchEvent(playEvent("view-1")) { committed.set(true) })
        Thread.sleep(600) // longer than one pipeline cycle
        assertFalse(committed.get())
    }

    @Test
    fun `a change in an event whose write fails rides the next event`() {
        val player = FakePlayer()
        val config = SDKConfiguration(workspaceId = "ws", playerListener = player)
        val dispatcher = dispatcher(FakeApi(failures = 0))

        val begin = TrackedFields.prepare(config, "viewBegin")
        dispatcher.dispatchEvent(playEvent("view-1").apply { eventName = "viewBegin" }) { begin.commit() }
        assertTrue(waitUntil { storedCount("view-1") == 1 })

        player.rate = 2.0
        val lost = TrackedFields.prepare(config, "pause")
        assertEquals(JsonPrimitive(2.0), lost.fields!![PlayerStateTracker.PLAYBACK_RATE])
        dispatcher.dispatchEvent(playEvent(viewId = null)) { lost.commit() } // write fails
        Thread.sleep(1_200)

        val next = TrackedFields.prepare(config, "play")
        assertEquals(JsonPrimitive(2.0), next.fields!![PlayerStateTracker.PLAYBACK_RATE])
        dispatcher.flushAndShutdown()
    }

    @Test
    fun `a failed upload is retried by the worker with the stored events unchanged`() {
        val first = dispatcher(FakeApi(failures = 0))
        first.dispatchEvent(playEvent("view-1").apply { viewPlayedCount = 1 })
        first.dispatchEvent(playEvent("view-1").apply { viewPlayedCount = 2 })
        first.flushAndShutdown() // writes both rows to Room
        assertEquals(2, storedCount("view-1"))

        fun runWorker(api: FakeApi): ListenableWorker.Result {
            every { DependencyContainer.getEventApiService() } returns api
            val worker = TestListenableWorkerBuilder<EventUploadWorker>(context).build()
            return runBlocking { worker.doWork() }
        }
        fun events(request: EventRequest) =
            JsonSerializer.json.encodeToJsonElement(EventRequest.serializer(), request).jsonObject["events"]!!.jsonArray

        // Upload fails: the worker asks to be retried and the rows stay in Room
        val failing = FakeApi(failures = Int.MAX_VALUE)
        assertEquals(ListenableWorker.Result.retry(), runWorker(failing))
        assertEquals(2, storedCount("view-1"))

        // Retry succeeds: the same stored events are sent, then deleted
        val working = FakeApi(failures = 0)
        assertEquals(ListenableWorker.Result.success(), runWorker(working))
        assertEquals(events(failing.requests.single()), events(working.requests.single()))
        assertEquals(2, events(working.requests.single()).size)
        assertEquals(0, storedCount("view-1"))
    }
}
