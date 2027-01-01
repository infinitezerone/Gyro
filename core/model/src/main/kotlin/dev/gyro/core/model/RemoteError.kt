package dev.gyro.core.model

/** Semantic error classification for remote access (SMB / WebDAV / relay), used by Domain and UI for localized hints and guidance. */
sealed interface RemoteError {
    data object AuthFailed : RemoteError
    data object NotFound : RemoteError
    data object Timeout : RemoteError
    data object TlsError : RemoteError
    data object NetworkUnreachable : RemoteError
    data class InvalidConfig(val detail: String? = null) : RemoteError
    data class Unknown(val detail: String? = null) : RemoteError
}

/** Exception carrying a structured [RemoteError], keeping the original cause for logging while exposing mappable semantics to the UI. */
class RemoteOperationException(
    val error: RemoteError,
    message: String? = null,
    cause: Throwable? = null,
) : RuntimeException(message ?: cause?.message ?: error.toString(), cause)
