package com.nemotex.app.feature.assistant

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.assistant.OnDeviceAssistant
import com.nemotex.app.data.assistant.OnDeviceStatus
import com.nemotex.app.data.assistant.assistantErrorRes
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AssistantMessageDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** Where the assistant gets its answer: the server provider or the phone. */
enum class AssistantMode { SERVER, DEVICE }

data class AssistantChatMessage(val role: String, val content: String)

data class AssistantUiState(
    val checking: Boolean = true,
    val serverEnabled: Boolean? = null,
    val deviceStatus: OnDeviceStatus? = null,
    val mode: AssistantMode = AssistantMode.SERVER,
    val messages: List<AssistantChatMessage> = emptyList(),
    val input: String = "",
    val sending: Boolean = false,
    val downloading: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
) {
    val serverReady: Boolean get() = serverEnabled == true
    val deviceReady: Boolean get() = deviceStatus == OnDeviceStatus.AVAILABLE

    /** The on-device model is known but must be downloaded first. */
    val deviceNeedsDownload: Boolean get() = deviceStatus == OnDeviceStatus.DOWNLOADABLE

    /** True when the selected mode can answer now. */
    val canChat: Boolean
        get() = !checking && (mode == AssistantMode.SERVER && serverReady || mode == AssistantMode.DEVICE && deviceReady)

    /** True when the server or the on-device model can answer. */
    val available: Boolean get() = serverReady || deviceReady
}

class AssistantViewModel(
    private val repository: AssistantRepository,
    private val onDevice: OnDeviceAssistant,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    init {
        loadConfig()
    }

    /** Checks the server setting and the on-device model in parallel. */
    fun loadConfig() {
        _uiState.update { it.copy(checking = true, errorRes = null) }
        viewModelScope.launch {
            val deviceStatus = try {
                onDevice.status()
            } catch (_: Exception) {
                OnDeviceStatus.UNAVAILABLE
            }
            var serverEnabled: Boolean? = null
            var errorRes: Int? = null
            try {
                serverEnabled = repository.isEnabled()
            } catch (error: ApiException) {
                errorRes = assistantErrorRes(error)
            } catch (_: IOException) {
                errorRes = R.string.error_network
            }
            val mode = when {
                serverEnabled == true -> AssistantMode.SERVER
                deviceStatus == OnDeviceStatus.AVAILABLE -> AssistantMode.DEVICE
                else -> AssistantMode.SERVER
            }
            _uiState.update {
                it.copy(
                    checking = false,
                    serverEnabled = serverEnabled,
                    deviceStatus = deviceStatus,
                    mode = mode,
                    // The on-device model still works when the server cannot be reached.
                    errorRes = if (deviceStatus == OnDeviceStatus.AVAILABLE) null else errorRes,
                )
            }
        }
    }

    fun switchMode(mode: AssistantMode) {
        val state = _uiState.value
        if (mode == AssistantMode.SERVER && !state.serverReady) return
        if (mode == AssistantMode.DEVICE && !state.deviceReady) return
        _uiState.update { it.copy(mode = mode, errorRes = null) }
    }

    /** Downloads the on-device model and selects it when it becomes ready. */
    fun downloadModel() {
        if (_uiState.value.downloading) return
        _uiState.update { it.copy(downloading = true, errorRes = null) }
        viewModelScope.launch {
            val ok = try {
                onDevice.download()
            } catch (_: Exception) {
                false
            }
            val status = try {
                onDevice.status()
            } catch (_: Exception) {
                OnDeviceStatus.UNAVAILABLE
            }
            val ready = ok && status == OnDeviceStatus.AVAILABLE
            _uiState.update {
                it.copy(
                    downloading = false,
                    deviceStatus = status,
                    mode = if (ready) AssistantMode.DEVICE else it.mode,
                    errorRes = if (ready) null else R.string.error_on_device_download,
                )
            }
        }
    }

    fun onInputChange(value: String) {
        _uiState.update { it.copy(input = value, errorRes = null) }
    }

    fun send() {
        val current = _uiState.value
        if (current.sending || current.input.isBlank() || !current.canChat) return
        val history = current.messages + AssistantChatMessage(ROLE_USER, current.input.trim())
        _uiState.update {
            it.copy(messages = history, input = "", sending = true, errorRes = null)
        }
        val useDevice = current.mode == AssistantMode.DEVICE
        viewModelScope.launch {
            try {
                val payload = history.takeLast(MAX_HISTORY).map { AssistantMessageDto(it.role, it.content) }
                val reply = if (useDevice) onDevice.reply(payload).trim() else repository.chat(payload)
                if (reply.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            sending = false,
                            errorRes = if (useDevice) R.string.error_on_device_failed else R.string.error_assistant_failed,
                        )
                    }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        messages = it.messages + AssistantChatMessage(ROLE_ASSISTANT, reply),
                        sending = false,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(sending = false, errorRes = assistantErrorRes(error))
                }
            } catch (_: IOException) {
                _uiState.update {
                    it.copy(
                        sending = false,
                        errorRes = if (useDevice) R.string.error_on_device_failed else R.string.error_network,
                    )
                }
            } catch (_: Exception) {
                // GenAiException and other on-device errors.
                _uiState.update {
                    it.copy(
                        sending = false,
                        errorRes = if (useDevice) R.string.error_on_device_failed else R.string.error_assistant_failed,
                    )
                }
            }
        }
    }

    companion object {
        private const val ROLE_USER = "user"
        private const val ROLE_ASSISTANT = "assistant"
        private const val MAX_HISTORY = 20

        fun factory(
            repository: AssistantRepository,
            onDevice: OnDeviceAssistant,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AssistantViewModel(repository, onDevice) }
        }
    }
}
