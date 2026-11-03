package io.fastpix.data.domain.repository

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import io.fastpix.data.domain.model.EventRequest
import io.fastpix.data.domain.model.Metadata
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.utils.JsonSerializer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit

/** Retrofit builds EventApiService (a fun interface) and posts the batch as DependencyContainer configures it */
class EventApiServiceTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `retrofit posts the batch to the beacon endpoint`() {
        server.enqueue(MockResponse().setResponseCode(200))
        val api = Retrofit.Builder()
            .baseUrl(server.url("/beacon/"))
            .addConverterFactory(JsonSerializer.json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(EventApiService::class.java)

        val event = PlayEvent(viewId = "view-1", eventName = "play", videoId = "video-1")
        val response = runBlocking { api.sendEvents(EventRequest(Metadata(transmissionTimestamp = 1L), listOf(event))) }

        assertTrue(response.isSuccessful)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/beacon/", request.path)
        val body = JsonSerializer.json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("view-1", body["events"]!!.jsonArray.single().jsonObject["veid"]!!.jsonPrimitive.content)
        // The property is transmissionTimestamp; the backend still receives transmission_timestamp
        assertEquals("1", body["metadata"]!!.jsonObject["transmission_timestamp"]!!.jsonPrimitive.content)
    }
}
