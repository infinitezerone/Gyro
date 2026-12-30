package dev.gyro.core.model

import kotlinx.serialization.Serializable

@Serializable
data class LocalM3uFile(
    val uriString: String,
    val displayName: String,
    val folderName: String,
    val sizeBytes: Long,
    val dateModified: Long,
    val itemCount: Int = 0,
) {
    val title: String
        get() = displayName.substringBeforeLast('.').ifBlank { displayName }

    val formatLabel: String
        get() = displayName.substringAfterLast('.', "").uppercase().ifBlank { "M3U" }
}

fun isSupportedPlaylistFilename(name: String): Boolean {
    val lower = name.trim().lowercase()
    return lower.endsWith(".m3u") || lower.endsWith(".m3u8") || lower.endsWith(".pls")
}

const val LOCAL_M3U_FOLDER_PREFIX = "local_m3u:"

fun localM3uFolderId(uriString: String): String = "$LOCAL_M3U_FOLDER_PREFIX$uriString"

fun extractLocalM3uUri(folderId: String): String? =
    folderId.removePrefix(LOCAL_M3U_FOLDER_PREFIX)
        .takeIf { folderId.startsWith(LOCAL_M3U_FOLDER_PREFIX) && it.isNotBlank() }

fun isLocalM3uFolderId(folderId: String): Boolean =
    folderId.startsWith(LOCAL_M3U_FOLDER_PREFIX)
