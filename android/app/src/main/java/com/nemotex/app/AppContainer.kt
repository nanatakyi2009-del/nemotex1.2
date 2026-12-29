package com.nemotex.app

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.assistant.MlKitOnDeviceAssistant
import com.nemotex.app.data.assistant.OnDeviceAssistant
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.EncryptedTokenStore
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.call.NetworkMonitor
import com.nemotex.app.data.call.WebRtcCallEngine
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.feature.chats.cleanupMediaCache
import com.nemotex.app.data.local.NemotexDatabase
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.data.theme.ThemePreferencesStore
import com.nemotex.app.data.theme.WallpaperManager
import com.nemotex.app.data.nearby.NearbyChatRepository
import com.nemotex.app.data.nearby.NearbyConnectionsTransport
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.OkHttpChatSocket
import com.nemotex.app.data.remote.ApiClient
import com.nemotex.app.data.remote.ApiConfiguration
import com.nemotex.app.data.safety.SafetyRepository
import com.nemotex.app.data.remote.AssistantApi
import com.nemotex.app.data.remote.AuthApi
import com.nemotex.app.data.remote.CallApi
import com.nemotex.app.data.remote.ChatApi
import com.nemotex.app.data.remote.HttpAssistantApi
import com.nemotex.app.data.remote.HttpAuthApi
import com.nemotex.app.data.remote.HttpCallApi
import com.nemotex.app.data.remote.HttpChatApi
import com.nemotex.app.data.remote.HttpPushApi
import com.nemotex.app.data.remote.HttpSafetyApi
import com.nemotex.app.data.remote.PushApi
import com.nemotex.app.data.remote.SafetyApi
import com.nemotex.app.push.ConversationVisibility
import com.nemotex.app.push.FirebasePush
import com.nemotex.app.push.PushRegistrar
import com.nemotex.app.push.SharedPreferencesPushTokenStore
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Manual dependency graph for the app. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appContext = context.applicationContext
    private val foregroundGate = ForegroundSyncGate()

    private val database = NemotexDatabase.getInstance(context)
    private val apiClient = ApiClient(BuildConfig.API_BASE_URL)
    private val authApi: AuthApi = HttpAuthApi(apiClient)
    val authRepository = AuthRepository(
        api = authApi,
        tokenStore = EncryptedTokenStore(context),
        deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "Android device" },
    )
    private val chatApi: ChatApi = HttpChatApi(apiClient)
    private val callApi: CallApi = HttpCallApi(apiClient)
    private val assistantApi: AssistantApi = HttpAssistantApi(apiClient)
    val assistantRepository = AssistantRepository(api = assistantApi, tokens = authRepository)
    val onDeviceAssistant: OnDeviceAssistant = MlKitOnDeviceAssistant()
    private val safetyApi: SafetyApi = HttpSafetyApi(apiClient)
    val safetyRepository = SafetyRepository(api = safetyApi, tokens = authRepository)
    val themePreferencesStore = ThemePreferencesStore(appContext)
    val wallpaperManager = WallpaperManager(appContext)
    val themeController = ThemeController(themePreferencesStore, wallpaperManager, appContext)
    private val pushApi: PushApi = HttpPushApi(apiClient)
    private val pushRegistrar = PushRegistrar(
        pushApi,
        authRepository,
        SharedPreferencesPushTokenStore(appContext),
    )
    private val chatSocket: ChatSocket = OkHttpChatSocket(
        url = realtimeUrl(BuildConfig.API_BASE_URL),
        http = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .build(),
        tokens = authRepository,
        scope = appScope,
    )
    private val chatNetworkMonitor = NetworkMonitor(
        context = appContext,
        onAvailableChanged = { available ->
            chatSocket.onNetworkChanged(available, networkChanged = false)
        },
        onDefaultNetworkChanged = {
            chatSocket.onNetworkChanged(true, networkChanged = true)
        },
    )
    val nearbyChatRepository = NearbyChatRepository(
        transport = NearbyConnectionsTransport(appContext),
        conversations = database.conversationDao(),
        messages = database.messageDao(),
        scope = appScope,
        identity = {
            (authRepository.state.value as? AuthState.SignedIn)?.user?.profile?.displayName
                ?.takeIf { it.isNotBlank() } ?: "NEMOTEX user"
        },
    )
    val chatRepository = ChatRepository(
        api = chatApi,
        conversations = database.conversationDao(),
        messages = database.messageDao(),
        tokens = authRepository,
        socket = chatSocket,
        scope = appScope,
        nearby = nearbyChatRepository,
        runInTransaction = { block -> database.withTransaction { block() } },
    )
    val callRepository = CallRepository(
        api = callApi,
        tokens = authRepository,
        socket = chatSocket,
        scope = appScope,
        engineFactory = { WebRtcCallEngine(appContext) },
        appContext = appContext,
    )

    init {
        // Suspend directly to the repository so the decline notification
        // receiver waits for the server response before it finishes. Accept
        // comes from MainActivity and calls the repository directly.
        com.nemotex.app.calls.CallServiceBridge.declineCall = { callId ->
            callRepository.declineFromNotification(callId)
        }
        com.nemotex.app.calls.CallServiceBridge.endCall = {
            appScope.launch { runCatching { callRepository.hangUp() } }
        }
        val endpoint = ApiConfiguration.safeEndpoint(BuildConfig.API_BASE_URL)
        Log.i(
            "NEMOTEX-NET",
            "NEMOTEX build ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) API base URL: $endpoint",
        )
        if (ApiConfiguration.isEmulatorOnly(BuildConfig.API_BASE_URL)) {
            Log.w("NEMOTEX-NET", "Emulator-only API URL in use. A physical device cannot reach it.")
        }
        ApiConfiguration.deviceProblem(BuildConfig.API_BASE_URL)?.let { problem ->
            Log.w("NEMOTEX-NET", "API configuration warning: $problem")
        }
        callRepository.start()
        chatNetworkMonitor.start()
        // Remove the push token before the session ends, while the token is still valid.
        authRepository.setBeforeLogout {
            pushRegistrar.onSignOut()
            FirebasePush.cancelAllNotifications(appContext)
            ConversationVisibility.clear()
            cleanupMediaCache(appContext)
        }
        if (FirebasePush.isConfigured()) {
            appScope.launch {
                authRepository.state.collect { state ->
                    when (state) {
                        is AuthState.SignedIn -> {
                            val token = FirebasePush.currentToken(appContext) ?: return@collect
                            pushRegistrar.reconcile(token)
                        }
                        AuthState.SignedOut -> {
                            FirebasePush.cancelAllNotifications(appContext)
                            ConversationVisibility.clear()
                            cleanupMediaCache(appContext)
                        }
                        AuthState.Loading -> Unit
                    }
                }
            }
        } else {
            appScope.launch {
                authRepository.state.collect { state ->
                    if (state is AuthState.SignedOut) {
                        FirebasePush.cancelAllNotifications(appContext)
                        ConversationVisibility.clear()
                        cleanupMediaCache(appContext)
                    }
                }
            }
        }
    }

    /** Records an Activity start and returns true when the app returned to the foreground. */
    fun onActivityStarted(): Boolean = foregroundGate.onActivityStarted()

    /** Records that no Activity is visible. */
    fun onActivityStopped() = foregroundGate.onActivityStopped()

    /** Called when FCM issues a new token for this device. */
    fun onPushTokenRefreshed(token: String) {
        appScope.launch {
            pushRegistrar.register(token)
        }
    }
}

/** Turns the HTTP base URL (`…/v1/`) into the WebSocket endpoint (`…/v1/ws`). */
internal fun realtimeUrl(apiBaseUrl: String): String {
    val withSlash = if (apiBaseUrl.endsWith("/")) apiBaseUrl else "$apiBaseUrl/"
    val wsBase = when {
        withSlash.startsWith("https://") -> "wss://" + withSlash.removePrefix("https://")
        withSlash.startsWith("http://") -> "ws://" + withSlash.removePrefix("http://")
        else -> withSlash
    }
    return wsBase + "ws"
}

class NemotexApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        FirebasePush.init(this)
        container = AppContainer(this)
        container.appScope.launch {
            container.authRepository.restoreSession()
        }
    }
}
