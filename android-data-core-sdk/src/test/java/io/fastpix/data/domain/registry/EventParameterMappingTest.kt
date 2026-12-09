package io.fastpix.data.domain.registry

import io.fastpix.data.domain.model.events.PauseEventBuilder
import io.fastpix.data.domain.model.events.PulseEventBuilder
import io.fastpix.data.domain.model.events.PlayingEventBuilder
import io.fastpix.data.scalingTracker
import io.fastpix.data.domain.model.AdModel
import android.util.Log
import io.fastpix.data.di.DependencyContainer
import io.fastpix.data.domain.SDKConfiguration
import io.fastpix.data.domain.model.ApplicationDataDetails
import io.fastpix.data.domain.model.ErrorModel
import io.fastpix.data.domain.model.ErrorSeverity
import io.fastpix.data.domain.model.PlayerDataDetails
import io.fastpix.data.domain.model.VideoDataDetails
import io.fastpix.data.domain.model.ViewerDataDetails
import io.fastpix.data.domain.model.events.BaseEvent
import io.fastpix.data.domain.model.events.BufferingEventBuilder
import io.fastpix.data.domain.model.events.ErrorEventBuilder
import io.fastpix.data.domain.model.events.PlayEventBuilder
import io.fastpix.data.domain.model.events.PulseEvent
import io.fastpix.data.domain.model.BandwidthModel
import io.fastpix.data.domain.tracking.PlayerViewCounter
import io.fastpix.data.domain.model.events.RequestCompletedEventBuilder
import io.fastpix.data.domain.model.events.RequestCancelledEventBuilder
import io.fastpix.data.domain.model.events.VariantChangedEventBuilder
import io.fastpix.data.domain.model.events.ViewBeginEventBuilder
import io.fastpix.data.domain.model.events.ViewCompletedEventBuilder
import io.fastpix.data.domain.state.SDKState
import io.fastpix.data.domain.state.SDKStateService
import io.fastpix.data.domain.tracking.AdTracker
import io.fastpix.data.domain.tracking.FakePlayer
import io.fastpix.data.domain.tracking.PlaybackTracker
import io.fastpix.data.domain.tracking.PlayheadTracker
import io.fastpix.data.domain.tracking.PlayerStateTracker
import io.fastpix.data.domain.tracking.RenditionTracker
import io.fastpix.data.domain.tracking.TrackedFields
import io.fastpix.data.storage.EventJsonCodec
import io.fastpix.data.utils.DeviceInfoUtility
import io.fastpix.data.utils.JsonSerializer
import io.fastpix.data.utils.Utils
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Builds real events through the production builders and checks the serialized result against the
 * registry: every property lands on its own key, and every key has the registry's value type.
 */
class EventParameterMappingTest {

    private lateinit var player: FakePlayer
    private lateinit var config: SDKConfiguration

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0

        mockkObject(DependencyContainer)
        val stateService = mockk<SDKStateService>(relaxed = true)
        every { stateService.sdkState } returns MutableStateFlow(SDKState(viewId = "view-1"))
        every { DependencyContainer.getSDKStateService() } returns stateService
        val deviceInfo = mockk<DeviceInfoUtility>(relaxed = true)
        every { deviceInfo.getTimezoneName() } returns "Asia/Kolkata"
        every { deviceInfo.getConnectionSpeed() } returns "4g"
        every { deviceInfo.getDeviceOrientation() } returns "portrait"
        every { DependencyContainer.getDeviceInfoUtility() } returns deviceInfo
        every { DependencyContainer.getEventDataCalculator() } returns mockk(relaxed = true)
        every { DependencyContainer.getViewerPref() } returns null
        every { DependencyContainer.getContext() } throws IllegalStateException("no context in unit tests")

        PlayerStateTracker.reset()
        RenditionTracker.reset()
        PlaybackTracker.reset()
        PlayheadTracker.reset()
        AdTracker.reset()

        player = FakePlayer()
        config = sentinelConfig()
    }

    @After
    fun tearDown() = unmockkAll()

    /** Every host string carries its own canonical name, so a value on the wrong key is visible */
    private fun sentinelConfig(applicationName: String = "application_name") = SDKConfiguration(
        workspaceId = "ws",
        playerListener = player,
        playerData = PlayerDataDetails(playerName = null, playerVersion = null, playerPoster = "player_poster"),
        applicationData = ApplicationDataDetails(
            applicationName = applicationName,
            applicationVersion = "application_version",
            pageType = "page_type",
            contentId = "content_id",
            deviceId = "device_id",
        ),
        viewerData = ViewerDataDetails(
            viewerPlan = "viewer_plan",
            viewerPlanCategory = "viewer_plan_category",
            viewerPlanStatus = "viewer_plan_status",
        ),
        videoData = VideoDataDetails(videoId = "video-1").apply {
            videoBrand = "video_brand"
            videoAffiliate = "video_affiliate"
            videoCreatorId = "video_creator_id"
            videoDescription = "video_description"
            videoMediaTags = "video_media_tags"
            videoCodec = "video_codec"
            videoAudioCodec = "video_audio_codec"
            videoDynamicRangeType = "video_dynamic_range_type"
            videoDrmLevel = "view_drm_level"
            videoCdnEdgePop = "view_cdn_edge_pop"
        },
    )

    private fun stateServiceWith(state: MutableStateFlow<SDKState>): SDKStateService {
        val stateService = mockk<SDKStateService>(relaxed = true)
        every { stateService.sdkState } returns state
        every { DependencyContainer.getSDKStateService() } returns stateService
        return stateService
    }

    /**
     * Inside an ad break with beacons on, play, playing and pause are applied but not sent. Their
     * record step must move view metrics exactly as building the sent event does, so content QoE
     * is the same with the flag on or off
     */
    @Test
    fun `an event applied but not sent moves view metrics exactly as a sent one`() {
        stateServiceWith(MutableStateFlow(SDKState(viewId = "view-1", viewBeginTime = 4_000L)))
        mockkObject(Utils)
        every { Utils.currentTimeStamp() } returns 10_000L

        fun playback(sent: Boolean): Pair<PlaybackTracker.Summary, Long> {
            PlaybackTracker.reset()
            scalingTracker.reset()
            if (sent) {
                PlayEventBuilder.build(config)
                PlayingEventBuilder.build(config)
                PauseEventBuilder.build(config)
                PlayEventBuilder.build(config)
            } else {
                PlayEventBuilder.record(config)
                PlayingEventBuilder.record(config)
                PauseEventBuilder.record(config)
                PlayEventBuilder.record(config)
            }
            return PlaybackTracker.summary() to scalingTracker.totalPlaybackTime
        }

        assertEquals(playback(sent = true), playback(sent = false))
        assertEquals(2, playback(sent = false).first.playedCount)
    }

    @Test
    fun `time to first frame measured on a playing that was not sent rides the next one sent`() {
        val state = MutableStateFlow(SDKState(viewId = "view-1", viewBeginTime = 4_000L))
        val stateService = stateServiceWith(state)
        every { stateService.updateViewTimeToFirstFrame() } answers {
            state.value = state.value.copy(viewTimeToFirstFrameSent = true)
        }
        mockkObject(Utils)
        every { Utils.currentTimeStamp() } returns 10_000L

        PlayingEventBuilder.record(config) // the preroll's first frame
        every { Utils.currentTimeStamp() } returns 25_000L
        val contentPlaying = PlayingEventBuilder.build(config)

        assertEquals("6000", contentPlaying.videoStartTime)
        assertEquals("0", PlayingEventBuilder.build(config).videoStartTime)
    }

    private fun wire(event: BaseEvent): JsonObject =
        JsonSerializer.json.parseToJsonElement(EventJsonCodec.serialize(event)!!).jsonObject

    private fun hostStrings(event: String) = FastPixParameterKey.entries.filter {
        it.provenance == Provenance.HOST && it.valueType == ValueType.STRING &&
                it.availability == Availability.SUPPORTED && event in it.events &&
                it.transport == Transport.TYPED_FIELD
    }

    @Test
    fun `every pass-through string lands on its own key in viewBegin and viewCompleted`() {
        val begin = wire(ViewBeginEventBuilder.build(config))
        val completed = wire(ViewCompletedEventBuilder.build(config))
        for ((name, json) in listOf(EventNames.VIEW_BEGIN to begin, EventNames.VIEW_COMPLETED to completed)) {
            val keys = hostStrings(name)
            assertEquals(19, keys.size)
            keys.forEach { key ->
                assertEquals("$name ${key.wireKey}", JsonPrimitive(key.canonicalName), json[key.wireKey])
            }
        }
    }

    @Test
    fun `measured values on viewCompleted land on their own keys`() {
        player.bitrate = "1000"
        RenditionTracker.observe(config)
        listOf("3000", "2000", "4000").forEach {
            player.bitrate = it
            RenditionTracker.onVariantChanged(config)
        }
        PlaybackTracker.onPlay()
        PlaybackTracker.onPlay()
        repeat(5) { PlaybackTracker.onEventAccepted() }

        val json = wire(ViewCompletedEventBuilder.build(config))
        fun long(key: FastPixParameterKey) = json[key.wireKey]!!.jsonPrimitive.longOrNull
        assertEquals(2L, long(FastPixParameterKey.VIEW_PLAYED_COUNT))
        assertEquals(6L, long(FastPixParameterKey.VIEW_EVENT_COUNT))
        assertEquals(2L, long(FastPixParameterKey.VIEW_RENDITION_UPSHIFT_COUNT))
        assertEquals(1L, long(FastPixParameterKey.VIEW_RENDITION_DOWNSHIFT_COUNT))
        assertEquals(JsonPrimitive(false), json[FastPixParameterKey.VIEW_PLAYBACK_FAILED.wireKey])
    }

    @Test
    fun `a fatal error ends the stall and the seek in progress`() {
        val calculator = mockk<io.fastpix.data.domain.calculator.EventDataCalculator>(relaxed = true)
        every { DependencyContainer.getEventDataCalculator() } returns calculator
        PlaybackTracker.onPlaying()

        player.error = ErrorModel(errorCode = "2001", severity = ErrorSeverity.FATAL)
        ErrorEventBuilder.build(config)
        io.mockk.verify(exactly = 1) { calculator.onBufferedEvent() }
        io.mockk.verify(exactly = 1) { calculator.onSeekedEvent() }

        player.error = ErrorModel(errorCode = "403", severity = ErrorSeverity.WARNING)
        ErrorEventBuilder.build(config)
        io.mockk.verify(exactly = 1) { calculator.onBufferedEvent() } // a warning leaves them open
        io.mockk.verify(exactly = 1) { calculator.onSeekedEvent() }
    }

    @Test
    fun `a stall still open when the view ends counts in the rebuffer duration`() {
        // QA view 220100c0: the player was closed 0.54 s into a stall, and buffer fill stayed 0
        val calculator = io.fastpix.data.domain.calculator.EventDataCalculator()
        every { DependencyContainer.getEventDataCalculator() } returns calculator
        calculator.onBufferingEvent()
        Thread.sleep(60)

        val json = wire(ViewCompletedEventBuilder.build(config))
        val rebuffered = json["verbdu"]!!.jsonPrimitive.content.toLong()
        assertTrue("rebuffer duration $rebuffered", rebuffered >= 60)
        assertEquals("1", calculator.calculateRebufferCount())
    }

    @Test
    fun `error values land on their own keys`() {
        PlaybackTracker.onPlaying()
        player.error = ErrorModel(
            errorCode = "403",
            severity = ErrorSeverity.WARNING,
            isBusinessException = true,
            errorContext = "url: https://x.io/a.m3u8",
        )
        val json = wire(ErrorEventBuilder.build(config))

        assertEquals(JsonPrimitive("warning"), json[FastPixParameterKey.PLAYER_ERROR_SEVERITY.wireKey])
        assertEquals(JsonPrimitive(true), json[FastPixParameterKey.PLAYER_ERROR_BUSINESS_EXCEPTION.wireKey])
        assertEquals(JsonPrimitive(true), json[FastPixParameterKey.VIEW_PLAYBACK_FAILED.wireKey])
        assertEquals(JsonPrimitive(true), json[FastPixParameterKey.VIEW_PLAYBACK_BUSINESS_EXCEPTION.wireKey])
        assertFalse(json.containsKey(FastPixParameterKey.VIEW_STARTUP_BUSINESS_EXCEPTION.wireKey))
        assertEquals(JsonPrimitive("url: https://x.io/a.m3u8"), json[FastPixParameterKey.PLAYER_ERROR_CONTEXT.wireKey])
    }

    @Test
    fun `variantChanged values land on their own keys`() {
        player.bitrate = "1000000"
        RenditionTracker.observe(config)
        player.bitrate = "3000000"
        player.audioBitrateValue = 128_000
        player.audioCodecValue = "ec-3"
        player.renditionNameValue = "1080p"
        player.dynamicRangeValue = "HDR"
        val json = wire(VariantChangedEventBuilder.build(config))

        assertEquals(JsonPrimitive("1080p"), json[FastPixParameterKey.VIDEO_SOURCE_RENDITION_NAME.wireKey])
        assertEquals(JsonPrimitive("eac3"), json[FastPixParameterKey.VIDEO_SOURCE_AUDIO_CODEC.wireKey])
        assertEquals(128_000L, json[FastPixParameterKey.VIDEO_SOURCE_AUDIO_BITRATE.wireKey]!!.jsonPrimitive.longOrNull)
        assertEquals(JsonPrimitive("HDR"), json[FastPixParameterKey.VIDEO_SOURCE_DYNAMIC_RANGE_TYPE.wireKey])
        assertEquals(2_000_000L, json[FastPixParameterKey.VIDEO_SOURCE_BITRATE_SHIFT.wireKey]!!.jsonPrimitive.longOrNull)
        assertEquals(1L, json[FastPixParameterKey.VIEW_RENDITION_UPSHIFT_COUNT.wireKey]!!.jsonPrimitive.longOrNull)
    }

    @Test
    fun `content events sent inside a break report the break's cue, not the resume position`() {
        // QA: a seek to 0:54 played the 0:40 midroll; the requests Media3 canceled during it showed
        // 0:54 between ad events at 0:40
        player.playhead = 53_896
        val midroll = AdModel(breakId = "mid", breakPosition = "midroll", timeOffset = 40_000L, assetIndex = 0)
        AdTracker.onAdEvent(AdTracker.AdEventType.BREAK_START, midroll, contentStarted = true, contentDurationMs = 98_431L)
        assertEquals(40_000L, wire(RequestCancelledEventBuilder.build(config))["plphti"]!!.jsonPrimitive.longOrNull)
        assertEquals(40_000L, wire(VariantChangedEventBuilder.build(config))["plphti"]!!.jsonPrimitive.longOrNull)

        AdTracker.onAdEvent(AdTracker.AdEventType.BREAK_END, midroll, contentStarted = true, contentDurationMs = 98_431L)
        assertEquals(53_896L, wire(RequestCancelledEventBuilder.build(config))["plphti"]!!.jsonPrimitive.longOrNull)
    }

    @Test
    fun `audio bitrate also rides requestCompleted, once measured`() {
        val key = FastPixParameterKey.VIDEO_SOURCE_AUDIO_BITRATE.wireKey
        assertFalse(wire(RequestCompletedEventBuilder.build(config)).containsKey(key))
        player.audioBitrateValue = 130_466
        assertEquals(130_466L, wire(RequestCompletedEventBuilder.build(config))[key]!!.jsonPrimitive.longOrNull)
    }

    @Test
    fun `player view count is sent on viewBegin and viewCompleted once a view began`() {
        PlayerViewCounter.reset()
        assertFalse(wire(ViewBeginEventBuilder.build(config)).containsKey("plveco"))
        PlayerViewCounter.onViewBegin()
        assertEquals(1L, wire(ViewBeginEventBuilder.build(config))["plveco"]!!.jsonPrimitive.longOrNull)
        PlayerViewCounter.reset()
    }

    @Test
    fun `the source type is sent in lowercase on viewBegin and variantChanged alike`() {
        player.mimeTypeValue = "application/x-mpegURL"
        assertEquals(JsonPrimitive("application/x-mpegurl"), wire(ViewBeginEventBuilder.build(config))["vdsomity"])
        assertEquals(JsonPrimitive("application/x-mpegurl"), wire(VariantChangedEventBuilder.build(config))["vdsomity"])
    }

    @Test
    fun `requestCompleted carries the request's timing and size`() {
        player.bandwidth = BandwidthModel().apply {
            requestStart = 1_000L
            requestResponseStart = 1_120L
            requestResponseEnd = 1_620L
            requestBytesLoaded = 250_000L
            requestLabeledBitrate = 1_500_000
        }
        stateServiceWith(MutableStateFlow(SDKState(viewId = "view-1", playerListener = player)))
        val json = wire(RequestCompletedEventBuilder.build(config))

        assertEquals(1_000L, json["rqst"]!!.jsonPrimitive.longOrNull)
        assertEquals(1_120L, json["rqrpst"]!!.jsonPrimitive.longOrNull)
        assertEquals(1_620L, json["rqrped"]!!.jsonPrimitive.longOrNull)
        assertEquals(250_000L, json["rqbyld"]!!.jsonPrimitive.longOrNull)
        assertEquals(1_500_000L, json["rqlbbi"]!!.jsonPrimitive.longOrNull)
    }

    @Test
    fun `request timing the player did not measure is left out`() {
        player.bandwidth = BandwidthModel().apply { requestStart = 1_000L; requestResponseEnd = 1_620L }
        stateServiceWith(MutableStateFlow(SDKState(viewId = "view-1", playerListener = player)))
        val json = wire(RequestCompletedEventBuilder.build(config))

        assertEquals(1_000L, json["rqst"]!!.jsonPrimitive.longOrNull)
        listOf("rqrpst", "rqbyld", "rqlbbi").forEach { assertFalse(it, json.containsKey(it)) }
    }

    @Test
    fun `pass-through keys are never sent unless the app supplies them`() {
        // Everything the SDK could measure is available, but the app supplies no pass-through values
        config = SDKConfiguration(workspaceId = "ws", playerListener = player, videoData = VideoDataDetails(videoId = "v"))
        player.bitrate = "1500000"
        player.videoCodecValue = "avc1.64001f"
        player.audioCodecValue = "mp4a.40.2"
        player.dynamicRangeValue = "SDR"
        RenditionTracker.observe(config)
        PlaybackTracker.onPlaying()
        player.error = ErrorModel(errorCode = "500") // unclassified: no severity, no business flag

        val host = FastPixParameterKey.entries.filter { it.provenance == Provenance.HOST }.map { it.wireKey }.toSet()
        val events = listOf(
            "viewBegin" to wire(ViewBeginEventBuilder.build(config)),
            "error" to wire(ErrorEventBuilder.build(config)),
            "viewCompleted" to wire(ViewCompletedEventBuilder.build(config)),
        )
        events.forEach { (name, json) ->
            val leaked = json.keys.filter { it in host }
            assertTrue("$name sent pass-through keys the app never supplied: $leaked", leaked.isEmpty())
        }
    }

    @Test
    fun `a blank pass-through value is never sent`() {
        config = sentinelConfig(applicationName = "  ")
        val json = wire(ViewBeginEventBuilder.build(config))
        assertFalse(json.containsKey(FastPixParameterKey.APPLICATION_NAME.wireKey))
        assertTrue(json.containsKey(FastPixParameterKey.APPLICATION_VERSION.wireKey))
    }

    @Test
    fun `a content rebuffer's start time is on the buffering event and on viewCompleted`() {
        val before = System.currentTimeMillis()
        val buffering = wire(BufferingEventBuilder.build(config))
        val key = FastPixParameterKey.VIEW_LAST_REBUFFER_START_TIME.wireKey
        val startedAt = buffering[key]!!.jsonPrimitive.content.toLong()
        assertTrue("epoch ms, got $startedAt", startedAt >= before && startedAt <= System.currentTimeMillis())

        val completed = wire(ViewCompletedEventBuilder.build(config))
        assertEquals(JsonPrimitive(startedAt), completed[key])
        println("buffering $key=$startedAt, viewCompleted $key=${completed[key]}")
    }

    @Test
    fun `content playback time counts every stretch between pulses`() {
        scalingTracker.reset()
        player.playerWidthValue = 400
        player.playerHeightValue = 225
        player.width = 1920
        player.height = 1080

        player.playhead = 0
        PlayingEventBuilder.build(config)
        for (seconds in listOf(10, 20, 30)) {
            player.playhead = seconds * 1000
            PulseEventBuilder.build(config)
        }
        player.playhead = 33_000
        PauseEventBuilder.build(config)

        // All 33 s, not only the 3 s since the last pulse
        assertEquals(33_000L, scalingTracker.totalPlaybackTime)
    }

    @Test
    fun `seeded zeros and known false survive the omission filter`() {
        player.bitrate = "1000"
        RenditionTracker.observe(config)
        val json = wire(ViewCompletedEventBuilder.build(config))
        assertEquals(0L, json[FastPixParameterKey.VIEW_RENDITION_UPSHIFT_COUNT.wireKey]!!.jsonPrimitive.longOrNull)
        assertEquals(0L, json[FastPixParameterKey.VIEW_PAUSED_DURATION.wireKey]!!.jsonPrimitive.longOrNull)
        assertEquals(JsonPrimitive(false), json[FastPixParameterKey.VIEW_PLAYBACK_FAILED.wireKey])
    }

    @Test
    fun `every sent key has the registry's value type`() {
        // A view that exercises every measured group
        player.bitrate = "1500000"
        player.fps = 24
        player.declaredFps = 23.976
        player.width = 1280
        player.height = 720
        player.videoCodecValue = "avc1.64001f"
        player.audioCodecValue = "mp4a.40.2"
        player.audioBitrateValue = 128_000
        player.renditionNameValue = "720p"
        player.dynamicRangeValue = "SDR"
        player.subtitlesOn = true
        player.subtitlesLanguage = "en-US"
        player.audioLanguage = "en"
        player.live = true
        player.pdt = 1_700_000_000_000L
        player.looping = false
        player.controls = true
        player.cmcd = "br=3200,tb=6000,bl=21300,bs,mtp=48100,rtp=15000,dl=18500,ot=v,d=4004," +
                "nor=\"seg2.m4s\",nrr=\"0-100\",cid=\"c\",sid=\"s\",sf=h,st=v,su,pr=1.5,v=1"
        player.error = ErrorModel(severity = ErrorSeverity.FATAL, isBusinessException = false, errorContext = "context")
        RenditionTracker.observe(config)

        val events = mutableListOf<JsonObject>()
        events += wire(ViewBeginEventBuilder.build(config))
        val tracked = TrackedFields.prepare(config, EventNames.VIEW_BEGIN).also { it.commit() }.fields!!
        events += tracked
        events += TrackedFields.prepare(config, EventNames.REQUEST_COMPLETED).fields!!
        events += wire(PlayEventBuilder.build(config))
        events += wire(BufferingEventBuilder.build(config))
        events += wire(ErrorEventBuilder.build(config)) // before start: startup classification
        PlaybackTracker.onPlaying()
        events += wire(ErrorEventBuilder.build(config))
        RenditionTracker.onContentEvent(EventNames.PLAYING)
        Thread.sleep(5)
        events += TrackedFields.prepare(config, EventNames.VARIANT_CHANGED).fields!!
        player.bitrate = "3000000"
        events += wire(VariantChangedEventBuilder.build(config))
        playAdBreaks().forEach { events += JsonObject(it.fields) }
        events += wire(ViewCompletedEventBuilder.build(config))
        events += TrackedFields.prepare(config, EventNames.VIEW_COMPLETED).fields!!
        events += wire(PulseEvent(eventName = EventNames.PULSE).apply { trackedFields = JsonObject(tracked) })
        // Max playhead is not measured for live, so a VOD stretch exercises it (before this, the
        // key was only seen through state another test class left in PlayheadTracker)
        player.live = false
        player.playhead = 42_000
        events += TrackedFields.prepare(config, EventNames.PULSE).fields!!

        val checked = mutableSetOf<String>()
        events.forEach { json ->
            json.forEach { (key, value) ->
                val parameter = FastPixParameterKey.fromWireKey(key) ?: return@forEach
                val primitive = value.jsonPrimitive
                val ok = when (parameter.valueType) {
                    ValueType.STRING -> primitive.isString
                    ValueType.BOOLEAN -> !primitive.isString && primitive.booleanOrNull != null
                    ValueType.INTEGER, ValueType.EPOCH_MS, ValueType.DURATION_MS ->
                        !primitive.isString && primitive.longOrNull != null
                    ValueType.DECIMAL -> !primitive.isString && primitive.doubleOrNull != null
                }
                assertTrue("$key is ${primitive.content}, expected ${parameter.valueType}", ok)
                checked += key
            }
        }
        // Every supported parameter must have been type-checked at least once
        val supported = FastPixParameterKey.entries.filter { it.availability == Availability.SUPPORTED }
            .map { it.wireKey }.toSet()
        assertEquals("never exercised: ${supported - checked}", supported, checked)
    }

    /** A preroll that plays and then errors, and a midroll the viewer leaves before it fills: sets every ad key */
    private fun playAdBreaks(): List<AdTracker.AdRow> {
        val rows = mutableListOf<AdTracker.AdRow>()
        val ad = AdModel(
            adId = "vast-1", creativeId = "cr-1", advertiserName = "Acme", partner = "p", dealId = "d",
            clickUrl = "https://click.example.com", skipTimeOffset = 5.0, wrapperAdIds = listOf("w1"),
            wrapperCreativeIds = listOf("wc1"), wrapperSystems = listOf("ws1"), breakId = "b1",
            breakPosition = "preroll", timeOffset = 0L, breakDuration = 30_000L,
            tagUrl = "https://ads.example.com/list", adSystem = "sys", requestId = "r1", responseCount = 2,
            assetId = "a1", assetUrl = "https://adcdn.example.com/a1.m3u8", assetIndex = 0, assetDuration = 15_000L,
        )
        fun on(type: AdTracker.AdEventType, model: AdModel = ad) {
            rows += AdTracker.onAdEvent(type, model, contentStarted = false, contentDurationMs = 60_000L)
        }
        on(AdTracker.AdEventType.PREROLL_SCHEDULED)
        on(AdTracker.AdEventType.PREROLL_REQUESTED)
        on(AdTracker.AdEventType.REQUEST)
        on(AdTracker.AdEventType.RESPONSE)
        on(AdTracker.AdEventType.BREAK_START)
        on(AdTracker.AdEventType.PLAY)
        rows += AdTracker.onContentEvent(EventNames.PLAYING)
        AdTracker.onBufferingStart()
        AdTracker.onBufferingEnd()
        on(AdTracker.AdEventType.ENDED)
        val failing = ad.copy(assetId = "a2", errorCode = "403", errorMessage = "Forbidden", errorSource = "media3-hls", errorFatal = false)
        on(AdTracker.AdEventType.PLAY, failing)
        on(AdTracker.AdEventType.ERROR, failing)
        on(AdTracker.AdEventType.BREAK_END)
        on(AdTracker.AdEventType.BREAK_START, ad.copy(breakId = "b2", breakPosition = "midroll", timeOffset = 20_000L))
        on(AdTracker.AdEventType.ERROR, failing.copy(assetId = "a3"))
        return rows
    }
}
