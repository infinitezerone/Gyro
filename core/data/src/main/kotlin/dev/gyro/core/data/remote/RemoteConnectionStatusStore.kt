package dev.gyro.core.data.remote

import dev.gyro.core.model.RemoteError
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Most recent connectivity status per remote server in this process (recorded by connection tests and directory browsing, no extra polling). */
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
