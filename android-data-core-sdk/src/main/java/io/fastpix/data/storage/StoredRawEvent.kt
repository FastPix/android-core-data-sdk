package io.fastpix.data.storage

import io.fastpix.data.domain.model.events.BaseEvent
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * A stored event whose type this SDK version does not know, such as one written by a newer SDK
 * before a downgrade. It is already wire JSON, so it is uploaded exactly as stored, minus the
 * storage-only format version, instead of being reinterpreted field by field.
 */
class StoredRawEvent(payload: JsonObject) : BaseEvent {
    val payload: JsonObject = JsonObject(payload - EventJsonCodec.FORMAT_VERSION_KEY)

    private fun text(key: String) = (payload[key] as? JsonPrimitive)?.contentOrNull

    override val workSpaceId: String? get() = text("wsid")
    override val viewId: String? get() = text("veid")
    override val viewSequenceNumber: String? get() = text("vesqnu")
    override val playerSequenceNumber: Int? get() = (payload["plsqnu"] as? JsonPrimitive)?.intOrNull
    override val beaconDomain: String? get() = text("bedn")
    override val playheadTime: Int? get() = (payload["plphti"] as? JsonPrimitive)?.intOrNull
    override val viewerTimeStamp: Long? get() = (payload["vitp"] as? JsonPrimitive)?.longOrNull
    override val playerInstanceId: String? get() = text("plinid")
    override val viewWatchTime: String? get() = text("vewati")
    override val connectionType: String? get() = text("vicity")
    override var eventName: String? = text("evna")
    override var isPlayerFullScreen: String? = text("plisfl")
    override var trackedFields: JsonObject? = null

    companion object {
        /** An object naming its event and view is wire JSON from some SDK version; anything else is corrupt */
        fun from(payload: JsonObject): StoredRawEvent? {
            val event = StoredRawEvent(payload)
            return event.takeIf { !it.eventName.isNullOrBlank() && !it.viewId.isNullOrBlank() }
        }
    }
}

/** Writes [StoredRawEvent.payload] as is */
object StoredRawEventSerializer : KSerializer<StoredRawEvent> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("io.fastpix.data.storage.StoredRawEvent")

    override fun serialize(encoder: Encoder, value: StoredRawEvent) {
        (encoder as JsonEncoder).encodeJsonElement(value.payload)
    }

    override fun deserialize(decoder: Decoder): StoredRawEvent =
        StoredRawEvent((decoder as JsonDecoder).decodeJsonElement().jsonObject)
}
