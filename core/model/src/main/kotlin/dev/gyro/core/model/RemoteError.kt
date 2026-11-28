package dev.gyro.core.model

/** 远程访问（SMB / WebDAV / 中继）的语义化错误分类，供 Domain 与 UI 层做本地化提示及操作引导。 */
sealed interface RemoteError {
    data object AuthFailed : RemoteError
    data object NotFound : RemoteError
    data object Timeout : RemoteError
    data object TlsError : RemoteError
    data object NetworkUnreachable : RemoteError
    data class InvalidConfig(val detail: String? = null) : RemoteError
    data class Unknown(val detail: String? = null) : RemoteError
}

/** 携带结构化 [RemoteError] 的异常，保留原始 cause 便于日志排查，同时向 UI 暴露可映射语义。 */
class RemoteOperationException(
    val error: RemoteError,
    message: String? = null,
    cause: Throwable? = null,
) : RuntimeException(message ?: cause?.message ?: error.toString(), cause)
