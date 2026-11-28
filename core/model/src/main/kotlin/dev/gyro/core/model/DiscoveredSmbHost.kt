package dev.gyro.core.model

/** 局域网自动发现的远程服务器信息（SMB / WebDAV）。 */
data class DiscoveredSmbHost(
    val name: String,
    val host: String,
    val port: Int = 445,
    val type: RemoteSourceType = RemoteSourceType.SMB,
    val useTls: Boolean = false,
)
