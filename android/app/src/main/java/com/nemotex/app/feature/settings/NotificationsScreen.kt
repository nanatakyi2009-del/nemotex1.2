package com.nemotex.app.feature.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import com.nemotex.app.data.remote.NotificationSettingsDto
import com.nemotex.app.push.NotificationPermission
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

data class NotificationsUiState(
    val settings: NotificationSettingsDto? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
)

class NotificationsViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(NotificationsUiState())
    val uiState: StateFlow<NotificationsUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val settings = repository.notificationSettings()
                _uiState.update { it.copy(settings = settings, loading = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = settingsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun setPushEnabled(enabled: Boolean) {
        save(
            optimistic = _uiState.value.settings?.copy(pushEnabled = enabled),
            request = { repository.updateNotificationSettings(pushEnabled = enabled) },
        )
    }

    fun setPreviewEnabled(enabled: Boolean) {
        save(
            optimistic = _uiState.value.settings?.copy(previewEnabled = enabled),
            request = { repository.updateNotificationSettings(previewEnabled = enabled) },
        )
    }

    fun setStealthEnabled(enabled: Boolean) {
        save(
            optimistic = _uiState.value.settings?.copy(stealthEnabled = enabled),
            request = { repository.updateNotificationSettings(stealthEnabled = enabled) },
        )
    }

    private fun save(
        optimistic: NotificationSettingsDto?,
        request: suspend () -> NotificationSettingsDto,
    ) {
        val current = _uiState.value
        if (current.saving || current.settings == null) return
        // Show the switch change at once; the server answer replaces it.
        _uiState.update {
            it.copy(settings = optimistic ?: it.settings, saving = true, errorRes = null, infoRes = null)
        }
        viewModelScope.launch {
            try {
                val saved = request()
                _uiState.update {
                    it.copy(settings = saved, saving = false, infoRes = R.string.notifications_saved)
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        settings = current.settings,
                        saving = false,
                        errorRes = settingsErrorRes(error),
                    )
                }
            } catch (_: IOException) {
                _uiState.update {
                    it.copy(
                        settings = current.settings,
                        saving = false,
                        errorRes = R.string.error_network,
                    )
                }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { NotificationsViewModel(repository) }
        }
    }
}

@Composable
fun NotificationsScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NotificationsViewModel = viewModel(factory = NotificationsViewModel.factory(authRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionTick by remember { mutableIntStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { permissionTick++ }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationsAllowed = remember(permissionTick) {
        NotificationPermission.notificationsEnabled(context)
    }
    val canAskPermission = remember(permissionTick) {
        NotificationPermission.needsRequest(
            Build.VERSION.SDK_INT,
            NotificationPermission.isGranted(context),
        )
    }

    NemoScreen(
        title = stringResource(R.string.notifications_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            val settings = state.settings
            val errorRes = state.errorRes
            val infoRes = state.infoRes
            when {
                state.loading && settings == null -> NemoLoadingState(
                    text = stringResource(R.string.notifications_loading),
                )
                settings == null -> NemoErrorState(
                    message = stringResource(errorRes ?: R.string.error_generic),
                    retryText = stringResource(R.string.action_try_again),
                    onRetry = viewModel::load,
                )
                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    if (errorRes != null) {
                        Text(
                            text = stringResource(errorRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    if (infoRes != null) {
                        Text(
                            text = stringResource(infoRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    if (!notificationsAllowed) {
                        NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column {
                                Text(
                                    text = stringResource(R.string.notifications_disabled_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.notifications_disabled_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (canAskPermission) {
                                        Button(
                                            onClick = {
                                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            },
                                        ) {
                                            Text(stringResource(R.string.notifications_allow_button))
                                        }
                                    }
                                    TextButton(
                                        onClick = { NotificationPermission.openSettings(context) },
                                    ) {
                                        Text(stringResource(R.string.notifications_open_settings))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    ToggleCard(
                        title = stringResource(R.string.notifications_push),
                        description = stringResource(R.string.notifications_push_desc),
                        checked = settings.pushEnabled,
                        enabled = !state.saving,
                        onCheckedChange = viewModel::setPushEnabled,
                    )
                    Spacer(Modifier.height(8.dp))
                    ToggleCard(
                        title = stringResource(R.string.notifications_preview),
                        description = stringResource(R.string.notifications_preview_desc),
                        checked = settings.previewEnabled,
                        enabled = !state.saving && settings.pushEnabled,
                        onCheckedChange = viewModel::setPreviewEnabled,
                    )
                    Spacer(Modifier.height(8.dp))
                    ToggleCard(
                        title = stringResource(R.string.notifications_stealth),
                        description = stringResource(R.string.notifications_stealth_desc),
                        checked = settings.stealthEnabled,
                        enabled = !state.saving,
                        onCheckedChange = viewModel::setStealthEnabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        }
    }
}
