package dev.gyro.core.model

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
}
