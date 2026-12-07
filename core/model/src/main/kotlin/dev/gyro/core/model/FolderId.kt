package dev.gyro.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * 媒体文件夹的强类型身份（如 `ms:Movies/Anime` 或 SAF tree document id）。
 *
 * 与用于展示的叶子目录名 `folderName: String` 在编译期彻底隔离，防止误把展示名传给
 * 目录详情、搜索预选或隐藏过滤等路由与查询参数。
 * 使用 `data class` 而非 `@JvmInline value class`，以便 Hilt `@AssistedFactory` 与 JavaPoet 无障碍生成工厂代码；
 * 同时通过 [FolderIdSerializer] 保持 DataStore JSON 原始字符串格式向后兼容。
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
