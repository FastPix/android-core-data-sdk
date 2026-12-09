package io.fastpix.data.work

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.repository.EventApiService
import io.fastpix.data.pref.EventPersistenceManager
import io.fastpix.data.storage.AnalyticsDatabase
import io.fastpix.data.storage.EventStore
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real WorkManager, upload worker and event store; only the upload API is fake. Work runs once [online] */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventUploadSchedulerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: AnalyticsDatabase
    private lateinit var store: EventStore
    private val work get() = WorkManager.getInstance(context)

    private val uploaded = mutableListOf<String?>()
    /** When set, an upload waits here after the worker has read the events */
    @Volatile private var hold: CountDownLatch? = null
    private val uploading = CountDownLatch(1)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(Executors.newFixedThreadPool(2))
                .setTaskExecutor(Executors.newFixedThreadPool(2)).build(),
        )
        database = Room.inMemoryDatabaseBuilder(context, AnalyticsDatabase::class.java).build()
        store = EventStore(database, EventPersistenceManager(context))
        mockkObject(DependencyContainer)
        every { DependencyContainer.getContext() } returns context
        every { DependencyContainer.getEventStore() } returns store
        every { DependencyContainer.getEventApiService() } returns object : EventApiService {
            override suspend fun sendEvents(eventRequest: EventRequest): Response<Unit> {
                uploading.countDown()
                hold?.await(10, TimeUnit.SECONDS)
                synchronized(uploaded) { eventRequest.events.forEach { uploaded += (it as PlayEvent).viewSequenceNumber } }
                return Response.success(Unit)
            }
        }
    }

    @After
    fun tearDown() {
        hold?.countDown()
        settle()
        WorkManagerTestInitHelper.closeWorkDatabase()
        database.close()
        unmockkAll()
    }

    private fun infos() = work.getWorkInfosForUniqueWork(NAME).get()
    private fun count(state: WorkInfo.State) = infos().count { it.state == state }
    private fun sent() = synchronized(uploaded) { uploaded.toList() }

    private fun store(number: Int) = runBlocking {
        store.onNewEvent(PlayEvent(viewId = "view-1", viewSequenceNumber = "$number", eventName = "play"))
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("$what; work: ${infos().map { it.state }}, sent: ${sent()}", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }

    /** Lets the scheduler finish what it was given */
    private fun settle() = Thread.sleep(300)

    private fun online() {
        val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
        infos().filter { it.state == WorkInfo.State.ENQUEUED }.forEach { driver.setAllConstraintsMet(it.id) }
    }

    @Test
    fun `offline, any number of events leaves one upload waiting, and it sends them all`() {
        repeat(40) {
            store(it)
            EventUploadScheduler.schedule(context)
            Thread.sleep(5)
        }
        waitUntil("one waiting") { count(WorkInfo.State.ENQUEUED) == 1 }
        settle()
        assertEquals(1, infos().size)
        online()
        waitUntil("all sent") { sent().size == 40 }
        assertEquals((0 until 40).map { "$it" }, sent())
    }

    @Test
    fun `finished uploads do not pile up`() {
        repeat(15) { i ->
            store(i)
            EventUploadScheduler.schedule(context)
            waitUntil("waiting $i") { count(WorkInfo.State.ENQUEUED) == 1 }
            online()
            waitUntil("sent $i") { sent().size == i + 1 && count(WorkInfo.State.SUCCEEDED) == infos().size }
            assertEquals(1, infos().size)
        }
    }

    @Test
    fun `an event stored while an upload runs is sent by one more upload behind it`() {
        hold = CountDownLatch(1)
        store(0)
        EventUploadScheduler.schedule(context)
        waitUntil("waiting") { count(WorkInfo.State.ENQUEUED) == 1 }
        online()
        assertTrue(uploading.await(10, TimeUnit.SECONDS))
        (1..10).forEach {
            store(it)
            EventUploadScheduler.schedule(context)
            Thread.sleep(20)
        }
        settle()
        assertEquals(1, count(WorkInfo.State.RUNNING))
        assertEquals(1, count(WorkInfo.State.BLOCKED))
        hold!!.countDown()
        waitUntil("next one ready") { count(WorkInfo.State.RUNNING) + count(WorkInfo.State.BLOCKED) == 0 }
        online()
        waitUntil("all sent") { sent().size == 11 }
        assertEquals((0..10).map { "$it" }, sent())
    }

    @Test
    fun `the finished uploads an older SDK left behind are cleared`() {
        repeat(60) { work.enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND, OneTimeWorkRequestBuilder<EventUploadWorker>().build()).result.get() }
        waitUntil("old uploads done") { count(WorkInfo.State.SUCCEEDED) == 60 }
        store(1)
        EventUploadScheduler.schedule(context)
        waitUntil("only the new one left") { infos().size == 1 }
        online()
        waitUntil("sent") { sent() == listOf("1") }
    }

    @Test
    fun `uploads an older SDK left waiting still send, with nothing added`() {
        val waiting = OneTimeWorkRequestBuilder<EventUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        work.enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND, waiting.build()).result.get()
        store(1)
        EventUploadScheduler.schedule(context)
        settle()
        assertEquals(1, infos().size)
        online()
        waitUntil("sent") { sent() == listOf("1") }
    }

    @Test
    fun `an upload the app cancelled does not stop later ones`() {
        store(1)
        EventUploadScheduler.schedule(context)
        waitUntil("waiting") { count(WorkInfo.State.ENQUEUED) == 1 }
        work.cancelAllWork().result.get()
        EventUploadScheduler.schedule(context)
        waitUntil("waiting again") { count(WorkInfo.State.ENQUEUED) == 1 }
        online()
        waitUntil("sent") { sent() == listOf("1") }
    }

    @Test
    fun `the caller never waits for WorkManager`() {
        val busy = CountDownLatch(1)
        mockkObject(WorkManager.Companion)
        val real = work
        every { WorkManager.getInstance(any()) } answers { busy.await(10, TimeUnit.SECONDS); real }
        try {
            val start = System.nanoTime()
            repeat(5) { EventUploadScheduler.schedule(context) }
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1_000)
        } finally {
            busy.countDown()
        }
        waitUntilReal(real)
    }

    private fun waitUntilReal(real: WorkManager) {
        val deadline = System.currentTimeMillis() + 10_000
        while (real.getWorkInfosForUniqueWork(NAME).get().size != 1) {
            assertTrue("scheduled in the end", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }

    private companion object {
        const val NAME = "fastpix_event_upload"
    }
}
