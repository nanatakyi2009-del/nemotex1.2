package com.nemotex.app.feature.calls

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.call.CallState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.webrtc.SurfaceViewRenderer

class CallViewModel(private val repository: CallRepository) : ViewModel() {
    val callState: StateFlow<CallState> = repository.state
    val muted: StateFlow<Boolean> = repository.muted
    val errorRes: StateFlow<Int?> = repository.errorRes
    val autoAcceptCallId: StateFlow<String?> = repository.autoAcceptCallId
    val isReconnecting: StateFlow<Boolean> = repository.isReconnecting

    fun accept(permissionsGranted: Boolean = true) {
        viewModelScope.launch { runCatching { repository.accept(permissionsGranted) } }
    }

    fun decline() {
        viewModelScope.launch { runCatching { repository.decline() } }
    }

    fun hangUp() {
        viewModelScope.launch { runCatching { repository.hangUp() } }
    }

    fun consumeAutoAccept(callId: String) = repository.consumeAutoAccept(callId)

    fun ensureForegroundService() = repository.startForegroundServiceIfPossible()

    fun toggleMute() = repository.toggleMute()

    fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) =
        repository.attachRenderers(local, remote)

    companion object {
        fun factory(repository: CallRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { CallViewModel(repository) }
        }
    }
}
