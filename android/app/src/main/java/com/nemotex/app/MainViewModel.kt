package com.nemotex.app

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.push.IncomingCallNotifications
import kotlinx.coroutines.launch

/**
 * Handles Activity intents that need the call repository. The notification
 * Accept action goes straight to MainActivity, so the Activity no longer
 * starts itself from a receiver (Android 12+ blocks that trampoline).
 */
class MainViewModel(private val callRepository: CallRepository) : ViewModel() {
    /** Cold-start delivery. A recreated Activity does not replay its old intent. */
    fun handleCreateIntent(intent: Intent?, savedInstanceState: Bundle?) {
        if (savedInstanceState != null) return
        handleIncomingCallAccept(intent)
    }

    /** Delivery to an Activity that is already running. */
    fun handleNewIntent(intent: Intent?) {
        handleIncomingCallAccept(intent)
    }

    private fun handleIncomingCallAccept(intent: Intent?) {
        val callId = IncomingCallNotifications.acceptCallId(intent) ?: return
        viewModelScope.launch {
            runCatching { callRepository.acceptFromNotification(callId) }
        }
    }

    companion object {
        fun factory(repository: CallRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { MainViewModel(repository) }
        }
    }
}
