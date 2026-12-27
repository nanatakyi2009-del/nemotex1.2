package com.nemotex.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.assistant.OnDeviceAssistant
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.call.CallState
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.nearby.NearbyChatRepository
import com.nemotex.app.data.safety.SafetyRepository
import com.nemotex.app.data.theme.ThemeController
import com.nemotex.app.feature.assistant.AssistantScreen
import com.nemotex.app.feature.auth.ForgotPasswordScreen
import com.nemotex.app.feature.auth.LoginScreen
import com.nemotex.app.feature.auth.RegisterScreen
import com.nemotex.app.feature.calls.CallScreen
import com.nemotex.app.feature.chats.ChatScreen
import com.nemotex.app.feature.chats.ChatsScreen
import com.nemotex.app.feature.contacts.ContactsScreen
import com.nemotex.app.feature.groups.ConversationInfoScreen
import com.nemotex.app.feature.nearby.NearbyScreen
import com.nemotex.app.feature.safety.ReportsAppealsScreen
import com.nemotex.app.feature.settings.DevicesScreen
import com.nemotex.app.feature.settings.NotificationPermissionPrompt
import com.nemotex.app.feature.settings.NotificationsScreen
import com.nemotex.app.feature.settings.ProfileEditScreen
import com.nemotex.app.feature.settings.SettingsScreen
import com.nemotex.app.feature.theme.ThemeScreen
import com.nemotex.app.feature.sos.SosScreen
import com.nemotex.app.feature.studio.StudioScreen
import com.nemotex.app.feature.welcome.WelcomeScreen
import kotlinx.coroutines.launch

object NemotexRoutes {
    const val WELCOME = "welcome"
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val FORGOT_PASSWORD = "forgot-password"
    const val CHATS = "chats"
    const val SETTINGS = "settings"
    const val PROFILE = "profile"
    const val DEVICES = "devices"
    const val CONTACTS = "contacts"
    const val NOTIFICATIONS = "notifications"
    const val CHAT = "chat/{conversationId}"
    const val CHAT_INFO = "chat/{conversationId}/info"
    const val CALL = "call"
    const val NEARBY = "nearby"
    const val ASSISTANT = "assistant"
    const val STUDIO = "studio"
    const val THEME = "theme"
    const val REPORTS = "reports"
    const val SOS = "sos"

    fun chat(conversationId: String): String = "chat/$conversationId"

    fun chatInfo(conversationId: String): String = "chat/$conversationId/info"
}

@Composable
fun NemotexNavHost(
    authRepository: AuthRepository,
    chatRepository: ChatRepository,
    callRepository: CallRepository,
    nearbyRepository: NearbyChatRepository,
    assistantRepository: AssistantRepository,
    onDeviceAssistant: OnDeviceAssistant,
    safetyRepository: SafetyRepository,
    themeController: ThemeController,
    pendingConversationId: String? = null,
    onPendingConversationHandled: () -> Unit = {},
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val authState by authRepository.state.collectAsStateWithLifecycle()
    val callState by callRepository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var signingOut by remember { mutableStateOf(false) }

    // An incoming or outgoing call opens the call screen; a finished call closes it.
    LaunchedEffect(callState, authState) {
        val route = navController.currentBackStackEntry?.destination?.route
        if (authState is AuthState.SignedIn) {
            if (callState !is CallState.Idle && route != NemotexRoutes.CALL) {
                navController.navigate(NemotexRoutes.CALL) { launchSingleTop = true }
            } else if (callState is CallState.Idle && route == NemotexRoutes.CALL) {
                navController.popBackStack()
            }
        }
    }

    LaunchedEffect(authState, pendingConversationId) {
        val pending = pendingConversationId
        if (authState is AuthState.SignedIn && pending != null) {
            val currentEntry = navController.currentBackStackEntry
            val route = currentEntry?.destination?.route
            val alreadyOpen = currentEntry != null &&
                route == NemotexRoutes.CHAT &&
                currentEntry.arguments?.getString("conversationId") == pending
            if (!alreadyOpen) {
                if (route != NemotexRoutes.CHATS) {
                    navController.navigate(NemotexRoutes.CHATS) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
                navController.navigate(NemotexRoutes.chat(pending)) {
                    launchSingleTop = true
                }
            }
            onPendingConversationHandled()
        }
    }

    LaunchedEffect(authState) {
        val route = navController.currentBackStackEntry?.destination?.route
        when (authState) {
            is AuthState.SignedIn -> if (
                route != NemotexRoutes.CHATS && pendingConversationId == null
            ) {
                navController.navigate(NemotexRoutes.CHATS) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
            AuthState.SignedOut -> if (
                route == NemotexRoutes.CHATS ||
                route == NemotexRoutes.SETTINGS ||
                route == NemotexRoutes.PROFILE ||
                route == NemotexRoutes.DEVICES ||
                route == NemotexRoutes.CONTACTS ||
                route == NemotexRoutes.NOTIFICATIONS ||
                route == NemotexRoutes.CHAT ||
                route == NemotexRoutes.CHAT_INFO ||
                route == NemotexRoutes.CALL ||
                route == NemotexRoutes.NEARBY ||
                route == NemotexRoutes.ASSISTANT ||
                route == NemotexRoutes.STUDIO ||
                route == NemotexRoutes.REPORTS ||
                route == NemotexRoutes.SOS
            ) {
                navController.navigate(NemotexRoutes.WELCOME) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
            AuthState.Loading -> Unit
        }
    }

    NotificationPermissionPrompt(visible = authState is AuthState.SignedIn)

    NavHost(
        navController = navController,
        startDestination = NemotexRoutes.WELCOME,
        modifier = modifier,
    ) {
        composable(NemotexRoutes.WELCOME) {
            WelcomeScreen(
                onGetStarted = { navController.navigate(NemotexRoutes.REGISTER) },
                onSignIn = { navController.navigate(NemotexRoutes.LOGIN) },
            )
        }
        composable(NemotexRoutes.LOGIN) {
            LoginScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
                onCreateAccount = {
                    navController.navigate(NemotexRoutes.REGISTER) {
                        popUpTo(NemotexRoutes.LOGIN) { inclusive = true }
                    }
                },
                onForgotPassword = { navController.navigate(NemotexRoutes.FORGOT_PASSWORD) },
            )
        }
        composable(NemotexRoutes.FORGOT_PASSWORD) {
            ForgotPasswordScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
                onSignIn = {
                    navController.navigate(NemotexRoutes.LOGIN) {
                        popUpTo(NemotexRoutes.FORGOT_PASSWORD) { inclusive = true }
                    }
                },
            )
        }
        composable(NemotexRoutes.REGISTER) {
            RegisterScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
                onSignIn = {
                    navController.navigate(NemotexRoutes.LOGIN) {
                        popUpTo(NemotexRoutes.REGISTER) { inclusive = true }
                    }
                },
            )
        }
        composable(NemotexRoutes.CHATS) {
            ChatsScreen(
                chatRepository = chatRepository,
                onOpenNearby = { navController.navigate(NemotexRoutes.NEARBY) },
                onOpenSettings = { navController.navigate(NemotexRoutes.SETTINGS) },
                onOpenConversation = { id -> navController.navigate(NemotexRoutes.chat(id)) },
            )
        }
        composable(
            route = NemotexRoutes.CHAT,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
        ) { entry ->
            val conversationId = entry.arguments?.getString("conversationId").orEmpty()
            val myUserId = (authState as? AuthState.SignedIn)?.user?.id
            ChatScreen(
                chatRepository = chatRepository,
                callRepository = callRepository,
                conversationId = conversationId,
                myUserId = myUserId,
                onBack = { navController.popBackStack() },
                onOpenInfo = { navController.navigate(NemotexRoutes.chatInfo(conversationId)) },
                assistantRepository = assistantRepository,
                safetyRepository = safetyRepository,
            )
        }
        composable(
            route = NemotexRoutes.CHAT_INFO,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
        ) { entry ->
            val conversationId = entry.arguments?.getString("conversationId").orEmpty()
            ConversationInfoScreen(
                chatRepository = chatRepository,
                conversationId = conversationId,
                onBack = { navController.popBackStack() },
                onLeft = {
                    navController.navigate(NemotexRoutes.CHATS) {
                        popUpTo(NemotexRoutes.CHATS) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(NemotexRoutes.CALL) {
            CallScreen(callRepository = callRepository)
        }
        composable(NemotexRoutes.ASSISTANT) {
            AssistantScreen(
                assistantRepository = assistantRepository,
                onDeviceAssistant = onDeviceAssistant,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.STUDIO) {
            StudioScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.THEME) {
            ThemeScreen(
                themeController = themeController,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.REPORTS) {
            ReportsAppealsScreen(
                safetyRepository = safetyRepository,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.SOS) {
            SosScreen(
                safetyRepository = safetyRepository,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.NEARBY) {
            NearbyScreen(
                nearbyRepository = nearbyRepository,
                onBack = { navController.popBackStack() },
                onOpenConversation = { id ->
                    navController.navigate(NemotexRoutes.chat(id)) {
                        popUpTo(NemotexRoutes.CHATS)
                    }
                },
            )
        }
        composable(NemotexRoutes.PROFILE) {
            ProfileEditScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.DEVICES) {
            DevicesScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.CONTACTS) {
            ContactsScreen(
                authRepository = authRepository,
                chatRepository = chatRepository,
                onBack = { navController.popBackStack() },
                onOpenConversation = { id -> navController.navigate(NemotexRoutes.chat(id)) },
            )
        }
        composable(NemotexRoutes.NOTIFICATIONS) {
            NotificationsScreen(
                authRepository = authRepository,
                onBack = { navController.popBackStack() },
            )
        }
        composable(NemotexRoutes.SETTINGS) {
            val user = (authState as? AuthState.SignedIn)?.user
            SettingsScreen(
                authRepository = authRepository,
                user = user,
                signingOut = signingOut,
                onBack = { navController.popBackStack() },
                onEditProfile = { navController.navigate(NemotexRoutes.PROFILE) },
                onOpenStudio = { navController.navigate(NemotexRoutes.STUDIO) },
                onOpenTheme = { navController.navigate(NemotexRoutes.THEME) },
                onOpenDevices = { navController.navigate(NemotexRoutes.DEVICES) },
                onOpenContacts = { navController.navigate(NemotexRoutes.CONTACTS) },
                onOpenAssistant = { navController.navigate(NemotexRoutes.ASSISTANT) },
                onOpenNotifications = { navController.navigate(NemotexRoutes.NOTIFICATIONS) },
                onOpenReports = { navController.navigate(NemotexRoutes.REPORTS) },
                onOpenSos = { navController.navigate(NemotexRoutes.SOS) },
                onSignOut = {
                    if (!signingOut) {
                        signingOut = true
                        scope.launch {
                            authRepository.logout()
                            signingOut = false
                        }
                    }
                },
            )
        }
    }
}
