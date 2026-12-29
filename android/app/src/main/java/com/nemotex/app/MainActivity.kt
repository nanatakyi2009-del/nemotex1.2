package com.nemotex.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.nemotex.app.navigation.NemotexNavHost
import com.nemotex.app.push.NotificationTap
import com.nemotex.app.push.PendingNotificationTarget
import com.nemotex.app.ui.theme.NemotexTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val notificationTarget = PendingNotificationTarget()
    private val mainViewModel: MainViewModel by viewModels {
        MainViewModel.factory((application as NemotexApplication).container.callRepository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationTarget.onNotificationOpened(NotificationTap.conversationId(intent))
        mainViewModel.handleCreateIntent(intent, savedInstanceState)
        val container = (application as NemotexApplication).container
        setContent {
            val pendingConversation by notificationTarget.id.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val preferences by container.themeController.preferences.collectAsState()
            val wallpapers by container.themeController.wallpapers.collectAsState()
            val resolved = container.themeController.resolve(preferences, systemDark)
            NemotexTheme(resolvedTheme = resolved) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = androidx.compose.ui.graphics.Color.Transparent,
                ) {
                    NemotexNavHost(
                        authRepository = container.authRepository,
                        chatRepository = container.chatRepository,
                        callRepository = container.callRepository,
                        nearbyRepository = container.nearbyChatRepository,
                        assistantRepository = container.assistantRepository,
                        onDeviceAssistant = container.onDeviceAssistant,
                        safetyRepository = container.safetyRepository,
                        themeController = container.themeController,
                        pendingConversationId = pendingConversation,
                        onPendingConversationHandled = notificationTarget::consume,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val container = (application as NemotexApplication).container
        if (container.onActivityStarted()) {
            // First start or return from the background (also after Activity
            // recreation): pull messages missed while the socket may have
            // looked open but was not receiving.
            lifecycleScope.launch {
                container.chatRepository.syncOnForeground()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        (application as NemotexApplication).container.onActivityStopped()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationTarget.onNotificationOpened(NotificationTap.conversationId(intent))
        mainViewModel.handleNewIntent(intent)
    }
}
