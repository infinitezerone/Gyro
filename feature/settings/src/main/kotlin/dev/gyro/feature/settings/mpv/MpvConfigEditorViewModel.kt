package dev.gyro.feature.settings.mpv

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.DefaultEngineCoreInfoProvider
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.designsystem.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MpvConfigEditorViewModel @Inject constructor(
    private val repository: MpvConfigRepository,
    engineCoreInfoProvider: EngineCoreInfoProvider,
) : ViewModel() {

    constructor(repository: MpvConfigRepository) : this(repository, DefaultEngineCoreInfoProvider)

    /** Single mutable source of truth bound directly to the editor `BasicTextField`. */
    val contentState: TextFieldState = TextFieldState()

    private val _uiState = MutableStateFlow(MpvConfigEditorUiState(isLoading = true))
    val uiState: StateFlow<MpvConfigEditorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            engineCoreInfoProvider.engineCoreInfo
                .map { it.rejectedMpvOptions }
                .distinctUntilChanged()
                .collect { rejected ->
                    _uiState.update { it.copy(runtimeRejectedOptions = rejected) }
                }
        }
        viewModelScope.launch {
            snapshotFlow { contentState.text.toString() }
                .distinctUntilChanged()
                .collect { currentText ->
                    _uiState.update { current ->
                        if (current.isLoading || current.content == currentText) {
                            current
                        } else {
                            current.copy(
                                content = currentText,
                                isModified = currentText != current.originalContent,
                            )
                        }
                    }
                }
        }
        // Reading the conf file touches the disk, so it happens on the repository's IO dispatcher
        // instead of the constructor. The editor stays disabled until the first read lands, which
        // is what keeps a fast typist from being overwritten by the initial content.
        viewModelScope.launch {
            val initialContent = repository.loadConfig()
            val shouldApply = !_uiState.value.isModified
            if (shouldApply) {
                syncContentState(initialContent)
            }
            _uiState.update { current ->
                // The editor is disabled while loading, so this can only fire for programmatic
                // edits; never let the disk read clobber text the user already typed.
                if (current.isModified) {
                    current.copy(isLoading = false)
                } else {
                    current.copy(
                        content = initialContent,
                        originalContent = initialContent,
                        isModified = false,
                        isLoading = false
                    )
                }
            }
        }
    }

    private fun syncContentState(newContent: String) {
        if (contentState.text.toString() != newContent) {
            contentState.setTextAndPlaceCursorAtEnd(newContent)
        }
    }

    fun updateContent(newContent: String) {
        syncContentState(newContent)
        _uiState.update { current ->
            current.copy(
                content = newContent,
                isModified = newContent != current.originalContent
            )
        }
    }

    fun insertOption(snippet: String) {
        val currentText = contentState.text.toString()
        val newText = buildString {
            append(currentText)
            if (currentText.isNotEmpty() && !currentText.endsWith("\n")) {
                append("\n")
            }
            append(snippet)
            append("\n")
        }
        syncContentState(newText)
        _uiState.update { current ->
            current.copy(
                content = newText,
                isModified = newText != current.originalContent
            )
        }
    }

    fun saveConfig() {
        val textToSave = contentState.text.toString()
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                repository.saveConfig(textToSave)
                _uiState.update {
                    it.copy(
                        originalContent = textToSave,
                        isModified = contentState.text.toString() != textToSave,
                        isSaving = false,
                        userMessageRes = R.string.mpv_config_saved_toast,
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = e.localizedMessage ?: "Failed to save configuration"
                    )
                }
            }
        }
    }

    fun resetToDefault() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, showResetDialog = false) }
            try {
                val resetText = repository.resetToDefault()
                syncContentState(resetText)
                _uiState.update {
                    it.copy(
                        content = resetText,
                        originalContent = resetText,
                        isModified = false,
                        isSaving = false,
                        userMessageRes = R.string.mpv_config_reset_success
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = e.localizedMessage ?: "Failed to reset configuration"
                    )
                }
            }
        }
    }

    fun showResetConfirmation(show: Boolean) {
        _uiState.update { it.copy(showResetDialog = show) }
    }

    fun showDiscardConfirmation(show: Boolean) {
        _uiState.update { it.copy(showDiscardDialog = show) }
    }

    fun showHelp(show: Boolean) {
        _uiState.update { it.copy(showHelpDialog = show) }
    }

    fun dismissMessage() {
        _uiState.update { it.copy(userMessageRes = null, errorMessage = null) }
    }
}
