package com.nemotex.app.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.DeviceViewDto
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoErrorState
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class DevicesUiState(
    val devices: List<DeviceViewDto> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val confirmId: String? = null,
    @param:StringRes val errorRes: Int? = null,
)

class DevicesViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(DevicesUiState())
    val uiState: StateFlow<DevicesUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val devices = repository.listDevices()
                _uiState.update { it.copy(devices = devices, loading = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = settingsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun askRevoke(deviceId: String) {
        _uiState.update { it.copy(confirmId = deviceId) }
    }

    fun dismissRevoke() {
        _uiState.update { it.copy(confirmId = null) }
    }

    fun confirmRevoke() {
        val deviceId = _uiState.value.confirmId ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, confirmId = null, errorRes = null) }
        viewModelScope.launch {
            try {
                repository.revokeDevice(deviceId)
                val devices = repository.listDevices()
                _uiState.update { it.copy(devices = devices, busy = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = settingsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { DevicesViewModel(repository) }
        }
    }
}

@Composable
fun DevicesScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DevicesViewModel = viewModel(factory = DevicesViewModel.factory(authRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    NemoScreen(
        title = stringResource(R.string.devices_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            val errorRes = state.errorRes
            when {
                state.loading -> NemoLoadingState(text = stringResource(R.string.devices_loading))
                errorRes != null && state.devices.isEmpty() -> NemoErrorState(
                    message = stringResource(errorRes),
                    retryText = stringResource(R.string.action_try_again),
                    onRetry = viewModel::load,
                )
                state.devices.isEmpty() -> Text(
                    text = stringResource(R.string.devices_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.devices, key = { it.id }) { device ->
                        val isCurrent = device.current
                        NemoCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = device.platform +
                                            if (isCurrent) " · ${stringResource(R.string.devices_current)}" else "",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "Last seen ${device.lastSeenAt.take(10)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = { viewModel.askRevoke(device.id) },
                                    enabled = !state.busy,
                                ) {
                                    Text(stringResource(R.string.devices_revoke))
                                }
                            }
                        }
                    }
                    if (errorRes != null) {
                        item(key = "error") {
                            Text(
                                text = stringResource(errorRes),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }

        val confirmId = state.confirmId
        if (confirmId != null) {
            AlertDialog(
                onDismissRequest = viewModel::dismissRevoke,
                title = { Text(stringResource(R.string.devices_title)) },
                text = { Text(stringResource(R.string.devices_revoke_confirm)) },
                confirmButton = {
                    TextButton(onClick = viewModel::confirmRevoke) {
                        Text(stringResource(R.string.devices_revoke))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissRevoke) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}
