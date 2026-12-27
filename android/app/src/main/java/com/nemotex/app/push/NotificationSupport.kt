package com.nemotex.app.push

import android.Manifest
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Runtime notification permission rules (Android 13+ needs POST_NOTIFICATIONS). */
object NotificationPermission {
    const val MIN_RUNTIME_SDK = Build.VERSION_CODES.TIRAMISU

    fun requiresRuntimePermission(sdk: Int): Boolean = sdk >= MIN_RUNTIME_SDK

    fun needsRequest(sdk: Int, granted: Boolean): Boolean =
        requiresRuntimePermission(sdk) && !granted

    fun isGranted(context: Context): Boolean =
        !requiresRuntimePermission(Build.VERSION.SDK_INT) ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** True when the permission is granted and the user allows app notifications. */
    fun notificationsEnabled(context: Context): Boolean =
        isGranted(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Opens the Android notification settings page for this app. */
    fun openSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isFailure) {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${context.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(fallback) }
        }
    }
}

/** Remembers that the in-app permission explanation was shown on this device. */
object NotificationPermissionPromptStore {
    private const val PREFS = "nemotex_notification_prompt"
    private const val KEY_ASKED = "asked"

    fun wasAsked(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ASKED, false)

    fun markAsked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ASKED, true)
            .apply()
    }
}

/** Parses and validates the conversation id carried by a notification tap. */
object NotificationTap {
    const val EXTRA_CONVERSATION_ID = "conversationId"

    private val UUID_PATTERN =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun validConversationId(raw: String?): String? {
        val value = raw?.trim() ?: return null
        if (value.length != 36) return null
        return if (UUID_PATTERN.matches(value)) value.lowercase() else null
    }

    fun conversationId(intent: Intent?): String? =
        validConversationId(intent?.getStringExtra(EXTRA_CONVERSATION_ID))
}

/**
 * Holds the conversation requested by a notification tap until the app is
 * signed in and the navigation host can open it.
 */
class PendingNotificationTarget {
    private val _id = MutableStateFlow<String?>(null)
    val id: StateFlow<String?> = _id.asStateFlow()

    fun onNotificationOpened(raw: String?) {
        val valid = NotificationTap.validConversationId(raw) ?: return
        _id.value = valid
    }

    fun consume() {
        _id.value = null
    }
}

/** Tracks which chat is visible, so a notification is not shown for that open chat. */
object ConversationVisibility {
    @Volatile
    private var visibleConversationId: String? = null

    fun onConversationVisible(conversationId: String) {
        visibleConversationId = conversationId
    }

    fun onConversationHidden(conversationId: String) {
        if (visibleConversationId == conversationId) visibleConversationId = null
    }

    fun isVisible(conversationId: String?): Boolean =
        conversationId != null && visibleConversationId == conversationId

    fun clear() {
        visibleConversationId = null
    }
}
