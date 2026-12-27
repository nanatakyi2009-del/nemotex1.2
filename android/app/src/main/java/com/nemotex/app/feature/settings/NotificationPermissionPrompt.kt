package com.nemotex.app.feature.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nemotex.app.R
import com.nemotex.app.push.NotificationPermission
import com.nemotex.app.push.NotificationPermissionPromptStore

/**
 * Explains why NEMOTEX needs notification permission, then asks Android once.
 * If the user says no, the Notifications screen shows how to turn it on.
 */
@Composable
fun NotificationPermissionPrompt(visible: Boolean) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        NotificationPermissionPromptStore.markAsked(context)
        show = false
    }

    LaunchedEffect(visible) {
        if (!visible) {
            show = false
            return@LaunchedEffect
        }
        val needsRequest = NotificationPermission.needsRequest(
            Build.VERSION.SDK_INT,
            NotificationPermission.isGranted(context),
        )
        if (needsRequest && !NotificationPermissionPromptStore.wasAsked(context)) {
            show = true
        }
    }

    if (show) {
        AlertDialog(
            onDismissRequest = {
                NotificationPermissionPromptStore.markAsked(context)
                show = false
            },
            title = { Text(stringResource(R.string.notification_permission_title)) },
            text = { Text(stringResource(R.string.notification_permission_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        show = false
                        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                ) {
                    Text(stringResource(R.string.notification_permission_allow))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        NotificationPermissionPromptStore.markAsked(context)
                        show = false
                    },
                ) {
                    Text(stringResource(R.string.notification_permission_not_now))
                }
            },
        )
    }
}
