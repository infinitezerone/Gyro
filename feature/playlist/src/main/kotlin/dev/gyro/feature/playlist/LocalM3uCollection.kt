package dev.gyro.feature.playlist

internal const val LOCAL_M3U_FOLDER_PREFIX = "local_m3u:"

internal fun localM3uFolderId(uriString: String): String = "$LOCAL_M3U_FOLDER_PREFIX$uriString"

internal fun extractLocalM3uUri(folderId: String): String? =
    folderId.removePrefix(LOCAL_M3U_FOLDER_PREFIX)
        .takeIf { folderId.startsWith(LOCAL_M3U_FOLDER_PREFIX) && it.isNotBlank() }

internal fun isLocalM3uFolderId(folderId: String): Boolean =
    folderId.startsWith(LOCAL_M3U_FOLDER_PREFIX)
