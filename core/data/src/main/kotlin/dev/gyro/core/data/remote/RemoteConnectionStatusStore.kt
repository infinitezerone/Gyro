package dev.gyro.core.data.remote

import dev.gyro.core.model.RemoteError
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 进程内各远程服务器的最近一次连通性状态（由测试连接与目录浏览顺带记录，不额外轮询）。 */
sealed interface RemoteConnectionStatus {
    data object Connected : RemoteConnectionStatus
    data class Failed(val error: RemoteError) : RemoteConnectionStatus
}

@Singleton
class RemoteConnectionStatusStore @Inject constructor() {

    private val _statuses = MutableStateFlow<Map<String, RemoteConnectionStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, RemoteConnectionStatus>> = _statuses.asStateFlow()

    fun markConnected(sourceId: String) {
        if (sourceId.isBlank()) return
        _statuses.update { it + (sourceId to RemoteConnectionStatus.Connected) }
    }

    fun markFailed(sourceId: String, error: RemoteError) {
        if (sourceId.isBlank()) return
        _statuses.update { it + (sourceId to RemoteConnectionStatus.Failed(error)) }
    }

    fun clear(sourceId: String) {
        if (sourceId.isBlank()) return
        _statuses.update { it - sourceId }
    }
}
