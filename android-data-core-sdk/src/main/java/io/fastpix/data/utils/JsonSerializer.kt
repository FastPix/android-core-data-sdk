package io.fastpix.data.utils

import io.fastpix.data.domain.model.events.AdEvent
import io.fastpix.data.domain.model.events.BaseEvent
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
import io.fastpix.data.storage.StoredRawEvent
import io.fastpix.data.storage.StoredRawEventSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

/**
 * Shared Json instance for serialization/deserialization
 * Configured with encodeDefaults = false and explicitNulls = false
 * to match backend contract requirements
 * Includes polymorphic serialization configuration for all BaseEvent subtypes
 */
object JsonSerializer {
    private val eventSerializersModule = SerializersModule {
        polymorphic(BaseEvent::class) {
            subclass(PlayEvent::class, FlattenedEventSerializer(PlayEvent.serializer()))
            subclass(PlayingEvent::class, FlattenedEventSerializer(PlayingEvent.serializer()))
            subclass(PauseEvent::class, FlattenedEventSerializer(PauseEvent.serializer()))
            subclass(EndedEvent::class, FlattenedEventSerializer(EndedEvent.serializer()))
            subclass(PulseEvent::class, FlattenedEventSerializer(PulseEvent.serializer()))
            subclass(SeekedEvent::class, FlattenedEventSerializer(SeekedEvent.serializer()))
            subclass(SeekingEvent::class, FlattenedEventSerializer(SeekingEvent.serializer()))
            subclass(BufferedEvent::class, FlattenedEventSerializer(BufferedEvent.serializer()))
            subclass(BufferingEvent::class, FlattenedEventSerializer(BufferingEvent.serializer()))
            subclass(ErrorEvent::class, FlattenedEventSerializer(ErrorEvent.serializer()))
            subclass(PlayerReadyEvent::class, FlattenedEventSerializer(PlayerReadyEvent.serializer()))
            subclass(ViewBeginEvent::class, FlattenedEventSerializer(ViewBeginEvent.serializer()))
            subclass(ViewCompletedEvent::class, FlattenedEventSerializer(ViewCompletedEvent.serializer()))
            subclass(VariantChangedEvent::class, FlattenedEventSerializer(VariantChangedEvent.serializer()))
            subclass(RequestCompletedEvent::class, FlattenedEventSerializer(RequestCompletedEvent.serializer()))
            subclass(RequestFailedEvent::class, FlattenedEventSerializer(RequestFailedEvent.serializer()))
            subclass(RequestCancelledEvent::class, FlattenedEventSerializer(RequestCancelledEvent.serializer()))
            subclass(AdEvent::class, FlattenedEventSerializer(AdEvent.serializer()))
            subclass(StoredRawEvent::class, StoredRawEventSerializer)
        }
    }

    val json: Json = Json {
        encodeDefaults = false
        explicitNulls = false
        ignoreUnknownKeys = true
        serializersModule = eventSerializersModule
    }
}
