package dev.gyro.feature.settings.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.AppCacheRepository
import dev.gyro.core.model.AppStorageReport
import dev.gyro.core.model.StorageBucketId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class StorageManagementViewModel @Inject constructor(
    private val appCacheRepository: AppCacheRepository,
) : ViewModel() {

    private val _report = MutableStateFlow<AppStorageReport?>(null)
    val report: StateFlow<AppStorageReport?> = _report.asStateFlow()

    private val _isClearing = MutableStateFlow(false)
    val isClearing: StateFlow<Boolean> = _isClearing.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _report.value = appCacheRepository.measureStorageReport()
        }
    }

    fun clearAllCache(onCleared: (Long) -> Unit = {}) {
        if (_isClearing.value) return
        viewModelScope.launch {
            _isClearing.value = true
            try {
                val freed = appCacheRepository.clearCache()
                _report.value = appCacheRepository.measureStorageReport()
                onCleared(freed)
            } finally {
                _isClearing.value = false
            }
        }
    }

    fun clearBucket(id: StorageBucketId, onCleared: (Long) -> Unit = {}) {
        if (_isClearing.value) return
        viewModelScope.launch {
            _isClearing.value = true
            try {
                val freed = appCacheRepository.clearBucket(id)
                _report.value = appCacheRepository.measureStorageReport()
                onCleared(freed)
            } finally {
                _isClearing.value = false
            }
        }
    }
}
