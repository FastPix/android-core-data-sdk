package io.fastpix.data.domain.registry

import io.fastpix.data.domain.registry.Availability.EXCLUDED
import io.fastpix.data.domain.registry.Availability.SUPPORTED
import io.fastpix.data.domain.registry.EventPolicy.AD_ROW
import io.fastpix.data.domain.registry.EventPolicy.AD_STATE
import io.fastpix.data.domain.registry.EventPolicy.CHANGE_TRACKED
import io.fastpix.data.domain.registry.EventPolicy.FIXED_EVENTS
import io.fastpix.data.domain.registry.EventPolicy.REQUEST_EVENTS
import io.fastpix.data.domain.registry.EventPolicy.VIEW_BEGIN_AND_COMPLETED
import io.fastpix.data.domain.registry.EventPolicy.VIEW_BEGIN_ONLY
import io.fastpix.data.domain.registry.Omission.OMIT_IF_BLANK
import io.fastpix.data.domain.registry.Omission.OMIT_IF_NULL
import io.fastpix.data.domain.registry.Omission.SEEDED_ZERO
import io.fastpix.data.domain.registry.Provenance.HOST
import io.fastpix.data.domain.registry.Provenance.MEASURED
import io.fastpix.data.domain.registry.Transport.TRACKED_FIELDS
import io.fastpix.data.domain.registry.Transport.TYPED_FIELD
import io.fastpix.data.domain.registry.ValueType.BOOLEAN
import io.fastpix.data.domain.registry.ValueType.DECIMAL
import io.fastpix.data.domain.registry.ValueType.DURATION_MS
import io.fastpix.data.domain.registry.ValueType.EPOCH_MS
import io.fastpix.data.domain.registry.ValueType.INTEGER
import io.fastpix.data.domain.registry.ValueType.STRING

enum class ValueType { STRING, INTEGER, DECIMAL, BOOLEAN, EPOCH_MS, DURATION_MS }

/** HOST: pass-through, sent only when the integrating app supplies it. MEASURED: produced by the SDK or player */
enum class Provenance { HOST, MEASURED }

enum class EventPolicy {
    /** Every field on viewBegin and viewCompleted */
    VIEW_BEGIN_AND_COMPLETED,

    /** viewBegin in full, then only when changed since the last accepted event */
    CHANGE_TRACKED,

    /** Captured at viewBegin and sent only there */
    VIEW_BEGIN_ONLY,

    /** Sent on specific events named by the parameter's section */
    FIXED_EVENTS,

    /** Sent in full on requestCompleted, requestFailed and requestCanceled */
    REQUEST_EVENTS,

    /**
     * Ad state, as Web sends it: every set field on viewBegin and viewCompleted, otherwise each
     * field rides the next event after it changes. Absent until the view has ad activity
     */
    AD_STATE,

    /** Attempt detail: on ad event beacons and, once those are enabled, viewCompleted */
    AD_ROW,
}

/** Which empty values are dropped. SEEDED_ZERO: 0 is meaningful and sent */
enum class Omission { OMIT_IF_NULL, OMIT_IF_BLANK, SEEDED_ZERO }

enum class Availability { SUPPORTED, EXCLUDED, DEFERRED }

/** TYPED_FIELD: a property on an event class. TRACKED_FIELDS: travels in BaseEvent.trackedFields */
enum class Transport { TYPED_FIELD, TRACKED_FIELDS }

/**
 * The single source of truth for every parameter in the shared FastPix inventory.
 * Nothing else in the SDK may define a new parameter's wire key: trackers read keys from here,
 * the serializer's regroup set and the viewCompleted strip set are derived from here, and the
 * golden test checks this list against the checked-in shared inventory.
 */
enum class FastPixParameterKey(
    val canonicalName: String,
    val wireKey: String,
    val valueType: ValueType,
    val provenance: Provenance,
    val eventPolicy: EventPolicy,
    val transport: Transport,
    val stripOnCompleted: Boolean = false,
    val omission: Omission = OMIT_IF_NULL,
    val availability: Availability = SUPPORTED,
    /** The exact events that carry the key. Derived from the policy, except for FIXED_EVENTS keys */
    val events: Set<String> = EventNames.defaultFor(eventPolicy),
    /** Minimum Android API level or Media3 version the value needs; null when there is none */
    val minimumPlatform: String? = null,
) {
    // 1. Application and page context
    APPLICATION_NAME("application_name", "apna", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    APPLICATION_VERSION("application_version", "apvn", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    PAGE_TYPE("page_type", "paty", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    CONTENT_ID("content_id", "ctid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    DEVICE_ID("device_id", "deid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    // Web page context: a native app has no page, so these are never sent on mobile
    PAGE_TITLE("page_title", "patt", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK, availability = EXCLUDED),
    PAGE_REFERRER_URL("page_referrer_url", "parfur", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK, availability = EXCLUDED),
    PAGE_SITE_DOMAIN("page_site_domain", "pasidn", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK, availability = EXCLUDED),

    // 2. Viewer
    VIEWER_PLAN("viewer_plan", "vipk", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIEWER_PLAN_CATEGORY("viewer_plan_category", "vipkcg", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIEWER_PLAN_STATUS("viewer_plan_status", "vipkss", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIEWER_TIMEZONE_NAME("viewer_timezone_name", "vitzna", STRING, MEASURED, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD),
    VIEWER_CONNECTION_SPEED("viewer_connection_speed", "vicisf", STRING, MEASURED, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD),
    // Also on pulse, so a rotation during the view is reported within one pulse interval
    VIEWER_DEVICE_ORIENTATION("viewer_device_orientation", "videor", STRING, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.VIEW_BEGIN, EventNames.PULSE, EventNames.VIEW_COMPLETED)),
    VIEWER_BROWSER_WIDTH("viewer_browser_width", "vibrwt", INTEGER, MEASURED, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, availability = EXCLUDED),
    VIEWER_BROWSER_HEIGHT("viewer_browser_height", "vibrht", INTEGER, MEASURED, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, availability = EXCLUDED),
    VIEWER_COOKIES_ENABLED("viewer_cookies_enabled", "vicjen", BOOLEAN, MEASURED, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, availability = EXCLUDED),
    // Do Not Track is a browser setting; there is none on mobile
    VIEWER_DNT_ON("viewer_dnt_on", "vidton", BOOLEAN, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, availability = EXCLUDED),

    // 3. Content metadata and delivery
    VIDEO_BRAND("video_brand", "vdbd", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_AFFILIATE("video_affiliate", "vdaf", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_CREATOR_ID("video_creator_id", "vdcwid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_DESCRIPTION("video_description", "vddc", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_MEDIA_TAGS("video_media_tags", "vdmets", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_CODEC("video_codec", "vdcc", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_AUDIO_CODEC("video_audio_codec", "vdaocc", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIDEO_DYNAMIC_RANGE_TYPE("video_dynamic_range_type", "vddyrgty", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    // The registrable domain of the source URL's host, as the Web SDK reports it
    VIDEO_SOURCE_DOMAIN("video_source_domain", "vdsodn", STRING, MEASURED, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD),
    VIEW_DRM_LEVEL("view_drm_level", "vedmle", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    VIEW_CDN_EDGE_POP("view_cdn_edge_pop", "vecnegpf", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK),
    // Not knowable on the device: nothing a response carries names the origin. Filled server-side
    VIEW_CDN_ORIGIN("view_cdn_origin", "vecnog", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TYPED_FIELD, omission = OMIT_IF_BLANK, availability = EXCLUDED),

    // 4. Player state: all stripped from viewCompleted
    PLAYER_MUTED("player_muted", "plmu", BOOLEAN, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_DEFAULT_MUTED_ON("player_default_muted_on", "pldfmuon", BOOLEAN, MEASURED, VIEW_BEGIN_ONLY, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_VOLUME_LEVEL("player_volume_level", "plvole", DECIMAL, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_PLAYBACK_RATE("player_playback_rate", "plpbre", DECIMAL, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_DEFAULT_PLAYBACK_RATE("player_default_playback_rate", "pldfpbre", DECIMAL, MEASURED, VIEW_BEGIN_ONLY, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_LOOP_ON("player_loop_on", "pllpon", BOOLEAN, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_CONTROLS_ON("player_controls_on", "plcvon", BOOLEAN, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_IS_PIP("player_is_pip", "plispx", BOOLEAN, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_SUBTITLES_ON("player_subtitles_on", "plsbon", BOOLEAN, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_SUBTITLES_LANGUAGE_CODE("player_subtitles_language_code", "plsblncd", STRING, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true, omission = OMIT_IF_BLANK),
    PLAYER_AUDIO_LANGUAGE_CODE("player_audio_language_code", "plaolncd", STRING, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true, omission = OMIT_IF_BLANK),
    // Web viewport overlap: not sent on mobile
    PLAYER_VIEWABLE_ON("player_viewable_on", "plvbon", BOOLEAN, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true, availability = EXCLUDED),
    PLAYER_VIEWABLE_PERCENTAGE("player_viewable_percentage", "plvbpg", INTEGER, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true, availability = EXCLUDED),
    VIDEO_SOURCE_BUFFER_LENGTH("video_source_buffer_length", "vdsobflg", DURATION_MS, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    VIDEO_SOURCE_STREAM_PROTOCOL("video_source_stream_protocol", "vdsosmpc", STRING, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_PROGRAM_DATE_TIME("player_program_date_time", "plpmdati", EPOCH_MS, MEASURED, CHANGE_TRACKED, TRACKED_FIELDS, stripOnCompleted = true),
    PLAYER_POSTER("player_poster", "plpo", STRING, HOST, FIXED_EVENTS, TYPED_FIELD, omission = OMIT_IF_BLANK, events = setOf(EventNames.VIEW_BEGIN, EventNames.ERROR, EventNames.VIEW_COMPLETED)),

    // 5. Rendition and quality
    VIEW_INITIAL_BITRATE("view_initial_bitrate", "veiabi", INTEGER, MEASURED, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_INITIAL_FPS("view_initial_fps", "veiafs", DECIMAL, MEASURED, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_INITIAL_SOURCE_HEIGHT("view_initial_source_height", "veiasoht", INTEGER, MEASURED, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_INITIAL_SOURCE_WIDTH("view_initial_source_width", "veiasowt", INTEGER, MEASURED, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    // Also on pulse, so a view that is still playing reports them before viewCompleted
    VIEW_INITIAL_SOURCE_CODEC("view_initial_source_codec", "veiasocc", STRING, MEASURED, FIXED_EVENTS, TRACKED_FIELDS, events = setOf(EventNames.VIEW_BEGIN, EventNames.PULSE, EventNames.VIEW_COMPLETED)),
    VIEW_INITIAL_AUDIO_CODEC("view_initial_audio_codec", "veiaaocc", STRING, MEASURED, FIXED_EVENTS, TRACKED_FIELDS, events = setOf(EventNames.VIEW_BEGIN, EventNames.PULSE, EventNames.VIEW_COMPLETED)),
    VIEW_INITIAL_DYNAMIC_RANGE_TYPE("view_initial_dynamic_range_type", "veiadyrgty", STRING, MEASURED, FIXED_EVENTS, TRACKED_FIELDS, events = setOf(EventNames.VIEW_BEGIN, EventNames.PULSE, EventNames.VIEW_COMPLETED)),
    VIDEO_SOURCE_RENDITION_NAME("video_source_rendition_name", "vdsornna", STRING, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = OMIT_IF_BLANK, events = setOf(EventNames.VARIANT_CHANGED)),
    VIDEO_SOURCE_AUDIO_CODEC("video_source_audio_codec", "vdsoaocc", STRING, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.VARIANT_CHANGED)),
    VIDEO_SOURCE_AUDIO_BITRATE("video_source_audio_bitrate", "vdsoaobi", INTEGER, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.VARIANT_CHANGED, EventNames.REQUEST_COMPLETED)),
    VIDEO_SOURCE_DYNAMIC_RANGE_TYPE("video_source_dynamic_range_type", "vdsodyrgty", STRING, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.VARIANT_CHANGED)),
    VIDEO_SOURCE_BITRATE_SHIFT("video_source_bitrate_shift", "vdsobish", INTEGER, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.VARIANT_CHANGED)),
    VIEW_RENDITION_UPSHIFT_COUNT("view_rendition_upshift_count", "vernufco", INTEGER, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = SEEDED_ZERO, events = setOf(EventNames.VARIANT_CHANGED, EventNames.VIEW_COMPLETED)),
    VIEW_RENDITION_DOWNSHIFT_COUNT("view_rendition_downshift_count", "verndsco", INTEGER, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = SEEDED_ZERO, events = setOf(EventNames.VARIANT_CHANGED, EventNames.VIEW_COMPLETED)),
    VIDEO_SOURCE_PLAYING_TIME("video_source_playing_time", "vdsopnti", DURATION_MS, MEASURED, FIXED_EVENTS, TRACKED_FIELDS, events = setOf(EventNames.VARIANT_CHANGED, EventNames.VIEW_COMPLETED)),
    VIEW_LAST_RENDITION_CHANGED_TIME("view_last_rendition_changed_time", "velarnchti", EPOCH_MS, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.VARIANT_CHANGED, EventNames.VIEW_COMPLETED)),

    // 6. Playback timing and errors
    VIEW_PAUSED_DURATION("view_paused_duration", "vepudu", DURATION_MS, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = SEEDED_ZERO, events = setOf(EventNames.VIEW_COMPLETED)),
    VIEW_CONTENT_PAUSED_DURATION("view_content_paused_duration", "vectpudu", DURATION_MS, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = SEEDED_ZERO, events = setOf(EventNames.VIEW_COMPLETED)),
    VIEW_PLAYED_COUNT("view_played_count", "vepyco", INTEGER, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = SEEDED_ZERO, events = setOf(EventNames.PLAY, EventNames.VIEW_COMPLETED)),
    VIEW_EVENT_COUNT("view_event_count", "veevco", INTEGER, MEASURED, FIXED_EVENTS, TYPED_FIELD, omission = SEEDED_ZERO, events = setOf(EventNames.VIEW_COMPLETED)),
    VIEW_MAX_PLAYHEAD_POSITION("view_max_playhead_position", "vemaphps", INTEGER, MEASURED, FIXED_EVENTS, TRACKED_FIELDS, events = setOf(EventNames.PULSE, EventNames.PAUSE, EventNames.ENDED, EventNames.VIEW_COMPLETED)),
    VIEW_LAST_REBUFFER_START_TIME("view_last_rebuffer_start_time", "velarbstti", EPOCH_MS, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.BUFFERING, EventNames.VIEW_COMPLETED)),
    VIEW_PLAYBACK_FAILED("view_playback_failed", "vepbfa", BOOLEAN, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.ERROR, EventNames.VIEW_COMPLETED)),
    VIEW_PLAYBACK_BUSINESS_EXCEPTION("view_playback_business_exception", "vepbbuxc", BOOLEAN, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.ERROR, EventNames.VIEW_COMPLETED)),
    VIEW_STARTUP_BUSINESS_EXCEPTION("view_startup_business_exception", "vespbuxc", BOOLEAN, MEASURED, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.ERROR, EventNames.VIEW_COMPLETED)),
    PLAYER_ERROR_SEVERITY("player_error_severity", "plersy", STRING, HOST, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.ERROR)),
    PLAYER_ERROR_BUSINESS_EXCEPTION("player_error_business_exception", "plerbuxc", BOOLEAN, HOST, FIXED_EVENTS, TYPED_FIELD, events = setOf(EventNames.ERROR)),
    PLAYER_ERROR_CONTEXT("player_error_context", "plercx", STRING, HOST, FIXED_EVENTS, TYPED_FIELD, omission = OMIT_IF_BLANK, events = setOf(EventNames.ERROR)),

    // 7. CMCD
    REQUEST_CMCD_BITRATE("request_cmcd_bitrate", "rqmcbi", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_MAX_BITRATE("request_cmcd_max_bitrate", "rqmcmabi", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_BUFFER_LENGTH("request_cmcd_buffer_length", "rqmcbflg", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_BUFFER_STARVATION("request_cmcd_buffer_starvation", "rqmcbftr", BOOLEAN, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_THROUGHPUT("request_cmcd_throughput", "rqmcth", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_REQUESTED_THROUGHPUT("request_cmcd_requested_throughput", "rqmcrdth", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_DEADLINE("request_cmcd_deadline", "rqmcdd", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_OBJECT_TYPE("request_cmcd_object_type", "rqmcobty", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_OBJECT_DURATION("request_cmcd_object_duration", "rqmcobdu", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_NEXT_OBJECT("request_cmcd_next_object", "rqmcnxob", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_NEXT_RANGE("request_cmcd_next_range", "rqmcnxrg", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_CONTENT_ID("request_cmcd_content_id", "rqmcctid", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_SESSION_ID("request_cmcd_session_id", "rqmcsnid", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_STREAM_FORMAT("request_cmcd_stream_format", "rqmcsmfm", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_STREAM_TYPE("request_cmcd_stream_type", "rqmcsmty", STRING, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_STARTUP("request_cmcd_startup", "rqmcsp", BOOLEAN, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_PLAYBACK_RATE("request_cmcd_playback_rate", "rqmcpbre", DECIMAL, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),
    REQUEST_CMCD_VERSION("request_cmcd_version", "rqmcvn", INTEGER, MEASURED, REQUEST_EVENTS, TRACKED_FIELDS),

    // 8. Ads: deferred to the ad analytics release
    // The view's ad details, passed in by the app (AdDataDetails) and sent on viewBegin and viewCompleted
    VIEW_AD_ID("view_ad_id", "veadid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_CREATIVE_ID("view_ad_creative_id", "veadcrid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_ADVERTISER_NAME("view_ad_advertiser_name", "veaddvna", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_PARTNER("view_ad_partner", "veadrt", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_DEAL_ID("view_ad_deal_id", "veaddlid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_CLICK_URL("view_ad_click_url", "veadlkur", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_SKIP_TIME_OFFSET("view_ad_skip_time_offset", "veadkptiof", DECIMAL, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_WRAPPER_ID("view_ad_wrapper_id", "veadwrid", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_WRAPPER_CREATIVE_IDS("view_ad_wrapper_creative_ids", "veadwrcrdi", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_WRAPPER_SYSTEMS("view_ad_wrapper_systems", "veadwrym", STRING, HOST, VIEW_BEGIN_AND_COMPLETED, TRACKED_FIELDS),
    VIEW_AD_BREAK_ID("view_ad_break_id", "veadbkid", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_BREAK_POSITION("view_ad_break_position", "veadbkps", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_TIME_OFFSET("view_ad_time_offset", "veadtiof", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_TAG_URL("view_ad_tag_url", "veadtaur", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_SYSTEM("view_ad_system", "veadys", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ASSET_ID("view_ad_asset_id", "veadasid", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ASSET_URL("view_ad_asset_url", "veadasur", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ASSET_HOSTNAME("view_ad_asset_hostname", "veadashn", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ASSET_INDEX("view_ad_asset_index", "veadasix", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ASSET_DURATION("view_ad_asset_duration", "veadasdu", DURATION_MS, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_DURATION("view_ad_duration", "veaddu", DURATION_MS, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ATTEMPT_COUNT("view_ad_attempt_count", "veadatco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_IMPRESSION_COUNT("view_ad_impression_count", "veadimco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_BREAK_COUNT("view_ad_break_count", "veadbkco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ERROR_COUNT("view_ad_error_count", "veaderco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_BREAK_ERROR_COUNT("view_ad_break_error_count", "veadbkerco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_STARTUP_ERROR_COUNT("view_ad_startup_error_count", "veadsperco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_EXIT_BEFORE_START_COUNT("view_ad_exit_before_start_count", "veadxtbostco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_REBUFFER_COUNT("view_ad_rebuffer_count", "veadrbco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_REBUFFER_DURATION("view_ad_rebuffer_duration", "veadrbdu", DURATION_MS, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_PLAYING_TIME("view_ad_playing_time", "veadpnti", DURATION_MS, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ERROR_CODE("view_ad_error_code", "veadercd", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ERROR_MESSAGE("view_ad_error_message", "veaderms", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ERROR_SOURCE("view_ad_error_source", "veaderso", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_HAS_AD("view_has_ad", "vehaad", BOOLEAN, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_IS_AD_PLAYING("view_is_ad_playing", "veisadpn", BOOLEAN, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_REQUESTED("view_preroll_requested", "veperd", BOOLEAN, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_PLAYED("view_preroll_played", "vepepy", BOOLEAN, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_REQUEST_TIME("view_preroll_request_time", "veperqti", EPOCH_MS, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_LOAD_TIME("view_preroll_load_time", "vepeloti", DURATION_MS, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_ASSET_HOSTNAME("view_preroll_asset_hostname", "vepeashn", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_TAG_HOSTNAME("view_preroll_tag_hostname", "vepetahn", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),

    // Ad parameters Web sends beyond the shared guide
    VIEW_AD_REQUEST_COUNT("view_ad_request_count", "veadrqco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_REQUEST_ID("view_ad_request_id", "veadrqid", STRING, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_RESPONSE_COUNT("view_ad_response_count", "veadrpco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_COMPLETE_COUNT("view_ad_complete_count", "veadcpco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_AD_ERROR_FATAL("view_ad_error_fatal", "veaderft", BOOLEAN, MEASURED, AD_STATE, TRACKED_FIELDS),
    VIEW_PREROLL_REQUEST_COUNT("view_preroll_request_count", "veperqco", INTEGER, MEASURED, AD_STATE, TRACKED_FIELDS),

    // Attempt detail from the shared ad events specification
    VIEW_AD_ATTEMPT_ID("view_ad_attempt_id", "veadatid", STRING, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_RESUMED("view_ad_resumed", "veadrz", BOOLEAN, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_OUTCOME("view_ad_outcome", "veadoc", STRING, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_BREAK_END_REASON("view_ad_break_end_reason", "veadbkedrr", STRING, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_SKIP_COUNT("view_ad_skip_count", "veadkpco", INTEGER, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_PAUSE_COUNT("view_ad_pause_count", "veadpzco", INTEGER, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_CANCELED_COUNT("view_ad_canceled_count", "veadclco", INTEGER, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_ABANDONED_COUNT("view_ad_abandoned_count", "veadabco", INTEGER, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_TIMED_OUT_COUNT("view_ad_timed_out_count", "veadtmouco", INTEGER, MEASURED, AD_ROW, TRACKED_FIELDS),
    VIEW_AD_UNKNOWN_COUNT("view_ad_unknown_count", "veadukco", INTEGER, MEASURED, AD_ROW, TRACKED_FIELDS);

    companion object {
        private val byWireKey: Map<String, FastPixParameterKey> = entries.associateBy { it.wireKey }

        fun fromWireKey(wireKey: String): FastPixParameterKey? = byWireKey[wireKey]

        /** Keys that travel in BaseEvent.trackedFields; the serializer regroups exactly these */
        val TRACKED_WIRE_KEYS: Set<String> =
            entries.filter { it.transport == TRACKED_FIELDS }.map { it.wireKey }.toSet()

        /** Keys stripped from viewCompleted */
        val STRIPPED_ON_COMPLETED: Set<String> =
            entries.filter { it.stripOnCompleted }.map { it.wireKey }.toSet()

        fun wireKeys(policy: EventPolicy): Set<String> =
            entries.filter { it.eventPolicy == policy }.map { it.wireKey }.toSet()
    }
}

/** Event names as they appear on the wire (evna) */
object EventNames {
    const val VIEW_BEGIN = "viewBegin"
    const val VIEW_COMPLETED = "viewCompleted"
    const val PLAYER_READY = "playerReady"
    const val PLAY = "play"
    const val PLAYING = "playing"
    const val PAUSE = "pause"
    const val ENDED = "ended"
    const val PULSE = "pulse"
    const val SEEKING = "seeking"
    const val SEEKED = "seeked"
    const val BUFFERING = "buffering"
    const val BUFFERED = "buffered"
    const val ERROR = "error"
    const val VARIANT_CHANGED = "variantChanged"
    const val REQUEST_COMPLETED = "requestCompleted"
    const val REQUEST_FAILED = "requestFailed"
    const val REQUEST_CANCELED = "requestCanceled"

    val REQUESTS: Set<String> = setOf(REQUEST_COMPLETED, REQUEST_FAILED, REQUEST_CANCELED)

    /** Every content event the SDK sends in this release */
    val CONTENT: Set<String> = setOf(
        VIEW_BEGIN, VIEW_COMPLETED, PLAYER_READY, PLAY, PLAYING, PAUSE, ENDED, PULSE, SEEKING,
        SEEKED, BUFFERING, BUFFERED, ERROR, VARIANT_CHANGED,
    ) + REQUESTS

    /**
     * Ad events, named in camelCase like the content events (viewBegin, variantChanged). Each is
     * sent as its own event, and its fields also ride the content events
     */
    val ADS: Set<String> = setOf(
        "adRequest", "adResponse", "adBreakStart", "adPlay", "adPlaying", "adImpression", "adPause",
        "adEnded", "adError", "adBreakEnd", "prerollScheduled", "prerollRequested",
        "adFirstQuartile", "adMidpoint", "adThirdQuartile", "adSkipped", "adClick", "adBuffering",
        "adBuffered",
    )

    fun defaultFor(policy: EventPolicy): Set<String> = when (policy) {
        EventPolicy.VIEW_BEGIN_AND_COMPLETED -> setOf(VIEW_BEGIN, VIEW_COMPLETED)
        EventPolicy.CHANGE_TRACKED -> CONTENT - VIEW_COMPLETED
        EventPolicy.VIEW_BEGIN_ONLY -> setOf(VIEW_BEGIN)
        EventPolicy.REQUEST_EVENTS -> REQUESTS
        EventPolicy.AD_STATE -> CONTENT + ADS
        EventPolicy.AD_ROW -> ADS + VIEW_COMPLETED
        EventPolicy.FIXED_EVENTS -> emptySet()
    }
}

/**
 * Wire keys the SDK sent before the new parameters, or sent again since (the request timing keys,
 * which the first SDK sent); no registry key may collide with these
 */
object CoreWireKeys {
    val ALL: Set<String> = setOf(
        "bedn", "br", "brvn", "cm1", "cm10", "cm2", "cm3", "cm4", "cm5", "cm6", "cm7", "cm8",
        "cm9", "decg", "demo", "demr", "dena", "evna", "fpaivn", "fpviid", "osna", "osvn",
        "plauon", "plercd", "plveco", "plerms", "plfpsdna", "plfpsdvn", "plht", "plinid", "plisfl", "plispu",
        "plitti", "plna", "plphti", "plpron", "plsqnu", "plswna", "plswvn", "plvn", "plwt", "rqca",
        "rqbyld", "rqercd", "rqerte", "rqhn", "rqid", "rqlbbi", "rqrped", "rqrphs", "rqrpst", "rqst",
        "rqty", "rqur", "rqvdht", "rqvdwt", "snepti",
        "snid", "snst", "vdcn", "vdctty", "vddmty", "vdid", "vdlncd", "vdpd", "vdpour", "vdsmty",
        "vdsobi", "vdsocc", "vdsodu", "vdsofs", "vdsohn", "vdsoht", "vdsomity", "vdsour", "vdsowt",
        "vdsr", "vdtt", "vdvana", "vectpbti", "veid", "vemadopg", "vemaseti", "vemauppg", "verbco",
        "verbdu", "verbfq", "verbpg", "veseco", "vesedu", "vesnid", "vesqnu", "vest", "vetitofifr",
        "vetlctpbti", "vetldg", "vetlug", "vewati", "vicity", "vitp", "wsid",
    )
}
