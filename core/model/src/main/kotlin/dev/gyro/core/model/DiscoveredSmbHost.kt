package dev.gyro.core.model

/** Locally discovered LAN server information (SMB / WebDAV). */
data class DiscoveredSmbHost(
    val name: String,
    val host: String,
    val port: Int = 445,
    val type: RemoteSourceType = RemoteSourceType.SMB,
    val useTls: Boolean = false,
)
