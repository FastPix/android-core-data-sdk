package io.fastpix.data.storage

import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.domain.model.events.BaseEvent
import io.fastpix.data.domain.tracking.AdTracker
import io.fastpix.data.domain.model.events.BufferedEvent
import io.fastpix.data.domain.model.events.BufferingEvent
import io.fastpix.data.domain.model.events.EndedEvent
import io.fastpix.data.domain.model.events.ErrorEvent
import io.fastpix.data.domain.model.events.PauseEvent
import io.fastpix.data.domain.model.events.PlayEvent
import io.fastpix.data.domain.model.events.PlayerReadyEvent
import io.fastpix.data.domain.model.events.PlayingEvent
import io.fastpix.data.domain.model.events.PulseEvent
import io.fastpix.data.domain.model.events.RequestCancelledEvent
import io.fastpix.data.domain.model.events.RequestCompletedEvent
import io.fastpix.data.domain.model.events.RequestFailedEvent
import io.fastpix.data.domain.model.events.SeekedEvent
import io.fastpix.data.domain.model.events.SeekingEvent
import io.fastpix.data.domain.model.events.VariantChangedEvent
import io.fastpix.data.domain.model.events.ViewBeginEvent
import io.fastpix.data.domain.model.events.ViewCompletedEvent
import io.fastpix.data.utils.FlattenedEventSerializer
import io.fastpix.data.utils.JsonSerializer
import io.fastpix.data.utils.Logger
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.reflect.KClass

object EventJsonCodec {
    private const val TAG = "EventJsonCodec"

    private data class Binding(
        val eventName: String,
        val klass: KClass<out BaseEvent>,
        val serializer: KSerializer<out BaseEvent>
    )

    private val coreBindings: List<Binding> = listOf(
        Binding("play", PlayEvent::class, FlattenedEventSerializer(PlayEvent.serializer())),
        Binding("playing", PlayingEvent::class, FlattenedEventSerializer(PlayingEvent.serializer())),
        Binding("pause", PauseEvent::class, FlattenedEventSerializer(PauseEvent.serializer())),
        Binding("ended", EndedEvent::class, FlattenedEventSerializer(EndedEvent.serializer())),
        Binding("pulse", PulseEvent::class, FlattenedEventSerializer(PulseEvent.serializer())),
        Binding("seeked", SeekedEvent::class, FlattenedEventSerializer(SeekedEvent.serializer())),
        Binding("seeking", SeekingEvent::class, FlattenedEventSerializer(SeekingEvent.serializer())),
        Binding("buffered", BufferedEvent::class, FlattenedEventSerializer(BufferedEvent.serializer())),
        Binding("buffering", BufferingEvent::class, FlattenedEventSerializer(BufferingEvent.serializer())),
        Binding("error", ErrorEvent::class, FlattenedEventSerializer(ErrorEvent.serializer())),
        Binding("playerReady", PlayerReadyEvent::class, FlattenedEventSerializer(PlayerReadyEvent.serializer())),
        Binding("viewBegin", ViewBeginEvent::class, FlattenedEventSerializer(ViewBeginEvent.serializer())),
        Binding("viewCompleted", ViewCompletedEvent::class, FlattenedEventSerializer(ViewCompletedEvent.serializer())),
        Binding("variantChanged", VariantChangedEvent::class, FlattenedEventSerializer(VariantChangedEvent.serializer())),
        Binding("requestCompleted", RequestCompletedEvent::class, FlattenedEventSerializer(RequestCompletedEvent.serializer())),
        Binding("requestFailed", RequestFailedEvent::class, FlattenedEventSerializer(RequestFailedEvent.serializer())),
        Binding("requestCanceled", RequestCancelledEvent::class, FlattenedEventSerializer(RequestCancelledEvent.serializer())),
    )

    private val bindings: List<Binding> = coreBindings +
        AdTracker.AdEventType.entries.map {
            Binding(it.wireName, AdEvent::class, FlattenedEventSerializer(AdEvent.serializer()))
        }

    private val byClass: Map<KClass<out BaseEvent>, KSerializer<out BaseEvent>> =
        bindings.associate { it.klass to it.serializer }

    private val byName: Map<String, KSerializer<out BaseEvent>> =
        bindings.associate { it.eventName to it.serializer }

    /**
     * Version of the stored event format, written into each stored event as [FORMAT_VERSION_KEY].
     * The key is unknown to every event class, so it is dropped on decode and never uploaded.
     * Bump it when the stored form changes so old rows can be migrated explicitly.
     */
    const val FORMAT_VERSION = 1
    const val FORMAT_VERSION_KEY = "_sv"

    /**
     * A stored row as it is uploaded: its event class when this version knows the type, otherwise
     * the stored wire JSON unchanged ([StoredRawEvent]). Null only for a row that is not an event
     * at all (corrupt), which can never be sent.
     */
    fun deserializeForUpload(jsonString: String): BaseEvent? {
        deserialize(jsonString)?.let { return it }
        return try {
            StoredRawEvent.from(JsonSerializer.json.parseToJsonElement(jsonString).jsonObject)
        } catch (_: Exception) {
            null
        }
    }

    fun serialize(event: BaseEvent): String? {
        if (event is StoredRawEvent) {
            return JsonObject(event.payload + (FORMAT_VERSION_KEY to JsonPrimitive(FORMAT_VERSION))).toString()
        }
        return try {
            @Suppress("UNCHECKED_CAST")
            val serializer = byClass[event::class] as? KSerializer<BaseEvent> ?: return null
            val encoded = JsonSerializer.json.encodeToJsonElement(serializer, event).jsonObject
            JsonObject(encoded + (FORMAT_VERSION_KEY to JsonPrimitive(FORMAT_VERSION))).toString()
        } catch (e: Exception) {
            Logger.logError(TAG, "Failed to serialize event", e)
            null
        }
    }

    fun deserialize(jsonString: String): BaseEvent? {
        return try {
            val jsonObject = JsonSerializer.json.parseToJsonElement(jsonString).jsonObject
            val eventName = jsonObject["eventName"]?.jsonPrimitive?.content
                ?: jsonObject["evna"]?.jsonPrimitive?.content
            val serializer = eventName?.let { byName[it] }
            if (serializer == null) {
                Logger.logWarning(TAG, "Unknown event type: $eventName")
                null
            } else {
                JsonSerializer.json.decodeFromString(serializer, jsonString)
            }
        } catch (e: Exception) {
            Logger.logError(TAG, "Failed to deserialize event", e)
            null
        }
    }
}
