package com.nemotex.app.feature.calls

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.call.CallSession
import com.nemotex.app.data.call.CallState
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoSecondaryButton
import org.webrtc.SurfaceViewRenderer

@Composable
fun CallScreen(
    callRepository: CallRepository,
    modifier: Modifier = Modifier,
    viewModel: CallViewModel = viewModel(factory = CallViewModel.factory(callRepository)),
) {
    val state by viewModel.callState.collectAsStateWithLifecycle()
    val muted by viewModel.muted.collectAsStateWithLifecycle()
    val errorRes by viewModel.errorRes.collectAsStateWithLifecycle()
    val autoAcceptCallId by viewModel.autoAcceptCallId.collectAsStateWithLifecycle()
    val isReconnecting by viewModel.isReconnecting.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var asked by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    val session = when (val current = state) {
        CallState.Idle -> null
        is CallState.Outgoing -> current.session
        is CallState.Incoming -> current.session
        is CallState.Active -> current.session
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        asked = true
        permissionDenied = !granted.values.all { it }
        if (permissionDenied) return@rememberLauncherForActivityResult
        val incoming = state as? CallState.Incoming
        val target = autoAcceptCallId
        if (incoming != null && target != null && incoming.session.callId == target && permissionsNowGranted(context, incoming.session.kind)) {
            viewModel.consumeAutoAccept(target)
            viewModel.accept(true)
        }
    }

    // Ask for the microphone and camera before the WebRTC engine starts.
    LaunchedEffect(session?.kind) {
        if (asked || session == null) return@LaunchedEffect
        val needed = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (session.kind == "VIDEO") add(Manifest.permission.CAMERA)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) asked = true else permissionLauncher.launch(missing.toTypedArray())
    }

    // A notification Accept action opens this screen. Accept automatically
    // once the call screen is visible and its capture permissions are granted.
    LaunchedEffect(state, autoAcceptCallId) {
        val incoming = state as? CallState.Incoming ?: return@LaunchedEffect
        val target = autoAcceptCallId ?: return@LaunchedEffect
        if (incoming.session.callId != target) return@LaunchedEffect
        if (permissionsNowGranted(context, incoming.session.kind)) {
            viewModel.consumeAutoAccept(target)
            viewModel.accept(true)
        } else {
            val needed = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (incoming.session.kind == "VIDEO") add(Manifest.permission.CAMERA)
            }.filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
        }
    }

    // Retry the foreground service start while the call screen is visible.
    LaunchedEffect(state is CallState.Active) {
        if (state is CallState.Active) viewModel.ensureForegroundService()
    }

    NemoScreen(
        title = stringResource(R.string.call_title),
        onBack = viewModel::hangUp,
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when (val current = state) {
                CallState.Idle -> Text(
                    text = stringResource(R.string.call_ended),
                    style = MaterialTheme.typography.bodyMedium,
                )
                is CallState.Outgoing -> CallStatus(
                    session = current.session,
                    statusText = stringResource(callingRes(current.session.kind)),
                )
                is CallState.Incoming -> {
                    CallStatus(
                        session = current.session,
                        statusText = stringResource(incomingRes(current.session.kind)),
                    )
                    Spacer(Modifier.height(24.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        NemoSecondaryButton(
                            text = stringResource(R.string.call_decline),
                            onClick = viewModel::decline,
                            modifier = Modifier.weight(1f),
                        )
                        NemoPrimaryButton(
                            text = stringResource(R.string.call_accept),
                            onClick = {
                                val needed = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (current.session.kind == "VIDEO") add(Manifest.permission.CAMERA)
                                }
                                val missing = needed.filter {
                                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                                }
                                if (missing.isEmpty()) viewModel.accept(true)
                                else {
                                    permissionDenied = true
                                    permissionLauncher.launch(missing.toTypedArray())
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is CallState.Active -> {
                    if (current.session.kind == "VIDEO") {
                        VideoCallView(
                            viewModel = viewModel,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(bottom = 16.dp),
                        )
                    }
                    CallStatus(
                        session = current.session,
                        statusText = if (isReconnecting) stringResource(R.string.call_reconnecting)
                        else stringResource(inCallRes(current.session.kind)),
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        NemoSecondaryButton(
                            text = stringResource(if (muted) R.string.call_unmute else R.string.call_mute),
                            onClick = viewModel::toggleMute,
                            modifier = Modifier.weight(1f),
                        )
                        NemoPrimaryButton(
                            text = stringResource(R.string.call_end),
                            onClick = viewModel::hangUp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (state is CallState.Outgoing) {
                Spacer(Modifier.height(24.dp))
                NemoSecondaryButton(
                    text = stringResource(R.string.call_cancel),
                    onClick = viewModel::hangUp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val error = errorRes
            if (error != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (permissionDenied) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.error_call_permissions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                NemoSecondaryButton(
                    text = stringResource(R.string.action_try_again),
                    onClick = {
                        val needed = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            val active = session
                            if (active?.kind == "VIDEO") add(Manifest.permission.CAMERA)
                        }
                        permissionLauncher.launch(needed.toTypedArray())
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun CallStatus(session: CallSession, statusText: String) {
    Text(
        text = session.peerName,
        style = MaterialTheme.typography.headlineSmall,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = statusText,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun VideoCallView(viewModel: CallViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val remoteRenderer = remember { SurfaceViewRenderer(context) }
    val localRenderer = remember { SurfaceViewRenderer(context) }
    Box(modifier = modifier) {
        AndroidView(
            factory = { remoteRenderer },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(width = 96.dp, height = 136.dp),
        ) {
            AndroidView(
                factory = { localRenderer },
                modifier = Modifier.fillMaxSize(),
            )
        }
        DisposableEffect(remoteRenderer, localRenderer) {
            viewModel.attachRenderers(localRenderer, remoteRenderer)
            onDispose {
                viewModel.attachRenderers(null, null)
                runCatching { remoteRenderer.release() }
                runCatching { localRenderer.release() }
            }
        }
    }
}

private fun permissionsNowGranted(context: android.content.Context, kind: String): Boolean {
    val needed = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (kind == "VIDEO") add(Manifest.permission.CAMERA)
    }
    return needed.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}

private fun callingRes(kind: String): Int =
    if (kind == "VIDEO") R.string.call_calling_video else R.string.call_calling_voice

private fun incomingRes(kind: String): Int =
    if (kind == "VIDEO") R.string.call_incoming_video else R.string.call_incoming_voice

private fun inCallRes(kind: String): Int =
    if (kind == "VIDEO") R.string.call_in_video else R.string.call_in_voice
