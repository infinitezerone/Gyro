package dev.gyro.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 各协议特有参数。通用字段（host/port/凭据等）留在 [RemoteSource] 平铺，协议独有字段全部收进本 sealed 层级：
 * 新增协议或协议字段时只需在此扩展带默认值的子类/属性，编译器在所有 `when` 处强制补齐，存储层 JSON 缺字段走默认值、零迁移。
 *
 * 注意：敏感值（如 WebDAV 自定义请求头可能含 token）不在此直接落明文——存储层单独加密（见 RemoteSourceEntity.customHeaders），
 * 本层级仅作为内存中的统一形态。
 */
@Serializable
sealed interface RemoteSourceParams {

    /** 协议类型回读，保证 kind 与 [RemoteSource.type] 一致。 */
    val kind: RemoteSourceType

    /** SMB2/3 共享参数。 */
    @Serializable
    @SerialName("smb")
    data class Smb(
        /** 共享名（如 `media`），空串表示浏览整个服务器列出共享。 */
        val share: String = "",
        /** 域 / 工作组。 */
        val domain: String = "",
    ) : RemoteSourceParams {
        override val kind: RemoteSourceType get() = RemoteSourceType.SMB
    }

    /** WebDAV（HTTP/HTTPS）参数。 */
    @Serializable
    @SerialName("webdav")
    data class WebDav(
        /** 起始路径（如 `/dav`）。 */
        val basePath: String = "",
        /** 走 HTTPS。 */
        val useTls: Boolean = false,
        /** HTTPS 自签名证书时跳过证书校验。 */
        val allowSelfSignedTls: Boolean = false,
        /** 自定义请求头原文（每行 `Name: value`）；持久化时由存储层剥离并单独加密。 */
        val customHeaders: String = "",
    ) : RemoteSourceParams {
        override val kind: RemoteSourceType get() = RemoteSourceType.WEBDAV
    }

    /** OpenList / Alist v3（HTTP/HTTPS）参数。 */
    @Serializable
    @SerialName("openlist")
    data class OpenList(
        /** 起始目录路径（如 `/Movies`），空串表示根目录。 */
        val basePath: String = "",
        /** 走 HTTPS。 */
        val useTls: Boolean = false,
        /** HTTPS 自签名证书时跳过证书校验。 */
        val allowSelfSignedTls: Boolean = false,
    ) : RemoteSourceParams {
        override val kind: RemoteSourceType get() = RemoteSourceType.OPENLIST
    }

    companion object {
        /** 新建表单/切换协议时的默认参数。 */
        fun defaultFor(type: RemoteSourceType): RemoteSourceParams = when (type) {
            RemoteSourceType.SMB -> Smb()
            RemoteSourceType.WEBDAV -> WebDav()
            RemoteSourceType.OPENLIST -> OpenList()
        }
    }
}

/** [RemoteSourceParams] 与 JSON 字符串的互转。供存储层实体编解码与数据库迁移共用同一配置。 */
object RemoteSourceParamsCodec {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(params: RemoteSourceParams): String = json.encodeToString(RemoteSourceParams.serializer(), params)

    /** 解析失败（损坏/历史遗留内容）返回 null，由调用方兜底默认值。 */
    fun decode(raw: String): RemoteSourceParams? =
        runCatching { json.decodeFromString(RemoteSourceParams.serializer(), raw) }.getOrNull()
}
