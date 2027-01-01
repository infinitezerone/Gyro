package dev.gyro.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Strongly typed identity of a media folder (e.g. `ms:Movies/Anime` or an SAF tree document id).
 *
 * Completely separated at compile time from the display leaf name `folderName: String`, preventing the display name from being passed
 * to folder detail, search preselect or hidden filtering routes and query parameters.
 * Uses `data class` instead of `@JvmInline value class` so Hilt `@AssistedFactory` and JavaPoet generate factory code without issues;
 * also keeps DataStore JSON string format backward compatible via [FolderIdSerializer].
 */
@Serializable(with = FolderIdSerializer::class)
data class FolderId(val value: String)

object FolderIdSerializer : KSerializer<FolderId> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.gyro.core.model.FolderId", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: FolderId) {
        encoder.encodeString(value.value)
    }

    override fun deserialize(decoder: Decoder): FolderId = FolderId(decoder.decodeString())
}
