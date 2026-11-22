package dev.gyro.core.model

/** 局域网 mDNS (`_smb._tcp.`) 发现的 SMB 主机信息。 */
data class DiscoveredSmbHost(
    val name: String,
    val host: String,
    val port: Int = 445,
)
