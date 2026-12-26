package com.nemotex.app.feature.nearby

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.nearby.NearbyChatRepository
import com.nemotex.app.data.nearby.NearbyPeer
import com.nemotex.app.data.nearby.NearbyUiState
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoSecondaryButton

class NearbyViewModel(private val repository: NearbyChatRepository) : ViewModel() {
    val uiState = repository.state

    fun start() = repository.start()

    fun stop() = repository.stop()

    fun connect(endpointId: String) = repository.connect(endpointId)

    fun approvePairing(endpointId: String) = repository.approvePairing(endpointId)

    fun rejectPairing(endpointId: String) = repository.rejectPairing(endpointId)

    fun consumeOpened() = repository.consumeOpenedConversation()

    companion object {
        fun factory(repository: NearbyChatRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { NearbyViewModel(repository) }
        }
    }
}

@Composable
fun NearbyScreen(
    nearbyRepository: NearbyChatRepository,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NearbyViewModel = viewModel(factory = NearbyViewModel.factory(nearbyRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionsGranted by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        permissionsGranted = granted.values.all { it }
    }

    LaunchedEffect(Unit) {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
            )
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) permissionsGranted = true else permissionLauncher.launch(missing.toTypedArray())
    }

    LaunchedEffect(state.openedConversationId) {
        val id = state.openedConversationId
        if (id != null) {
            viewModel.consumeOpened()
            onOpenConversation(id)
        }
    }

    NemoScreen(
        title = stringResource(R.string.nearby_title),
        onBack = {
            viewModel.stop()
            onBack()
        },
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.nearby_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!permissionsGranted) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.nearby_permissions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(16.dp))
            if (!state.active) {
                NemoPrimaryButton(
                    text = stringResource(R.string.nearby_start),
                    onClick = viewModel::start,
                    enabled = permissionsGranted,
                )
            } else {
                Text(
                    text = stringResource(R.string.nearby_searching),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(8.dp))
                if (state.peers.isEmpty() && state.connected.isEmpty()) {
                    Text(
                        text = stringResource(R.string.nearby_no_peers),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.pairingRequests.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.nearby_pairing_required)) }
                        items(state.pairingRequests, key = { "request-${it.endpointId}" }) { peer ->
                            NemoCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = peer.name,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    NemoSecondaryButton(
                                        text = stringResource(R.string.nearby_reject),
                                        onClick = { viewModel.rejectPairing(peer.endpointId) },
                                        modifier = Modifier.weight(1f),
                                    )
                                    NemoPrimaryButton(
                                        text = stringResource(R.string.nearby_approve),
                                        onClick = { viewModel.approvePairing(peer.endpointId) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                    if (state.connected.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.nearby_connected_title)) }
                        items(state.connected, key = { "connected-${it.endpointId}" }) { peer ->
                            PeerRow(peer = peer, buttonText = stringResource(R.string.nearby_connected))
                        }
                    }
                    if (state.peers.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.nearby_found_title)) }
                        items(state.peers, key = { "peer-${it.endpointId}" }) { peer ->
                            PeerRow(
                                peer = peer,
                                buttonText = stringResource(R.string.nearby_connect),
                                onClick = { viewModel.connect(peer.endpointId) },
                            )
                        }
                    }
                }
                val errorRes = state.errorRes
                if (errorRes != null) {
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                NemoSecondaryButton(
                    text = stringResource(R.string.nearby_stop),
                    onClick = viewModel::stop,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun PeerRow(
    peer: NearbyPeer,
    buttonText: String,
    onClick: (() -> Unit)? = null,
) {
    NemoCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = peer.name,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (onClick != null) {
                NemoSecondaryButton(
                    text = buttonText,
                    onClick = onClick,
                    modifier = Modifier.weight(0.5f),
                )
            } else {
                Text(
                    text = buttonText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
