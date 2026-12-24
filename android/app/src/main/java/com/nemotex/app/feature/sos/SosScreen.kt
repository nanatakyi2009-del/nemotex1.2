package com.nemotex.app.feature.sos

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.EmergencyContactDto
import com.nemotex.app.data.safety.SafetyRepository
import com.nemotex.app.data.safety.safetyErrorRes
import com.nemotex.app.feature.auth.AuthValidation
import com.nemotex.app.feature.auth.fieldErrorRes
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoErrorState
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoSecondaryButton
import com.nemotex.app.ui.components.NemoTextField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class SosUiState(
    val contacts: List<EmergencyContactDto> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val addOpen: Boolean = false,
    val name: String = "",
    val phone: String = "",
    val nameError: Boolean = false,
    val phoneInvalid: Boolean = false,
    val message: String = "",
    val confirmOpen: Boolean = false,
    val sending: Boolean = false,
    val sentSummary: String? = null,
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
)

class SosViewModel(private val repository: SafetyRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(SosUiState())
    val uiState: StateFlow<SosUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val contacts = repository.emergencyContacts()
                _uiState.update { it.copy(contacts = contacts, loading = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = safetyErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun openAdd() {
        _uiState.update {
            it.copy(addOpen = true, name = "", phone = "", nameError = false, phoneInvalid = false, errorRes = null)
        }
    }

    fun dismissAdd() {
        _uiState.update { it.copy(addOpen = false) }
    }

    fun onNameChange(value: String) {
        _uiState.update { it.copy(name = value.take(50), nameError = false, errorRes = null) }
    }

    fun onPhoneChange(value: String) {
        _uiState.update { it.copy(phone = value, phoneInvalid = false, errorRes = null) }
    }

    fun addContact() {
        val current = _uiState.value
        if (current.busy) return
        val nameBad = current.name.trim().isEmpty()
        val phoneBad = AuthValidation.phone(current.phone) != null
        if (nameBad || phoneBad) {
            _uiState.update { it.copy(nameError = nameBad, phoneInvalid = phoneBad) }
            return
        }
        _uiState.update { it.copy(busy = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val added = repository.addEmergencyContact(current.name, current.phone)
                _uiState.update {
                    it.copy(
                        contacts = it.contacts + added,
                        busy = false,
                        addOpen = false,
                        name = "",
                        phone = "",
                        infoRes = R.string.sos_contact_added,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        errorRes = when (error.statusCode) {
                            409 -> R.string.error_contact_exists_sos
                            400 -> R.string.error_sos_contact_invalid
                            else -> safetyErrorRes(error)
                        },
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun removeContact(contactId: String) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                repository.removeEmergencyContact(contactId)
                _uiState.update {
                    it.copy(
                        contacts = it.contacts.filterNot { contact -> contact.id == contactId },
                        busy = false,
                        infoRes = R.string.sos_contact_removed,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = safetyErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun onMessageChange(value: String) {
        _uiState.update { it.copy(message = value.take(300), errorRes = null) }
    }

    fun openConfirm() {
        if (_uiState.value.contacts.isEmpty()) {
            _uiState.update { it.copy(errorRes = R.string.error_sos_no_contacts) }
            return
        }
        _uiState.update { it.copy(confirmOpen = true, errorRes = null, sentSummary = null) }
    }

    fun dismissConfirm() {
        _uiState.update { it.copy(confirmOpen = false) }
    }

    /** Sends the alert. Location is optional and needs the user's permission. */
    fun triggerSos(latitude: Double?, longitude: Double?) {
        val current = _uiState.value
        if (current.sending) return
        _uiState.update { it.copy(confirmOpen = false, sending = true, errorRes = null, sentSummary = null) }
        viewModelScope.launch {
            try {
                val result = repository.triggerSos(current.message, latitude, longitude)
                _uiState.update {
                    it.copy(
                        sending = false,
                        message = "",
                        sentSummary = "SOS sent: ${result.contactsNotified} of ${result.totalContacts} contacts notified.",
                    )
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        sending = false,
                        errorRes = when (error.statusCode) {
                            400 -> R.string.error_sos_trigger
                            else -> safetyErrorRes(error)
                        },
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(sending = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: SafetyRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { SosViewModel(repository) }
        }
    }
}

/** Last known location from any provider, or null when permission or data is missing. */
@SuppressLint("MissingPermission")
private fun lastKnownLocation(context: Context): Pair<Double, Double>? {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) {
        return null
    }
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER,
    )
    val best: Location? = providers
        .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
        .maxByOrNull { it.time }
    // A fix older than a day is not useful for an emergency alert.
    if (best == null || System.currentTimeMillis() - best.time > 24 * 60 * 60 * 1000L) return null
    return best.latitude to best.longitude
}

@Composable
fun SosScreen(
    safetyRepository: SafetyRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SosViewModel = viewModel(factory = SosViewModel.factory(safetyRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result.values.any { it }
        val location = if (granted) lastKnownLocation(context) else null
        viewModel.triggerSos(location?.first, location?.second)
    }
    val errorRes = state.errorRes

    NemoScreen(
        title = stringResource(R.string.sos_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                state.loading && state.contacts.isEmpty() -> NemoLoadingState(
                    text = stringResource(R.string.sos_loading),
                )
                errorRes != null && state.contacts.isEmpty() && state.infoRes == null -> NemoErrorState(
                    message = stringResource(errorRes),
                    retryText = stringResource(R.string.action_try_again),
                    onRetry = viewModel::load,
                )
                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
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
                    val infoRes = state.infoRes
                    if (infoRes != null) {
                        Text(
                            text = stringResource(infoRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    val summary = state.sentSummary
                    if (summary != null) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }

                    NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(
                            text = stringResource(R.string.sos_contacts_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.sos_contacts_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        state.contacts.forEach { contact ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(contact.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        contact.phone,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = { viewModel.removeContact(contact.id) },
                                    enabled = !state.busy,
                                ) {
                                    Text(stringResource(R.string.action_remove))
                                }
                            }
                        }
                        if (state.contacts.isEmpty()) {
                            Text(
                                text = stringResource(R.string.sos_no_contacts),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = viewModel::openAdd, enabled = !state.busy) {
                            Text(stringResource(R.string.sos_add_contact))
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(
                            text = stringResource(R.string.sos_trigger_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.sos_trigger_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = state.message,
                            onValueChange = viewModel::onMessageChange,
                            label = { Text(stringResource(R.string.sos_message_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3,
                            shape = RoundedCornerShape(14.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        NemoPrimaryButton(
                            text = stringResource(
                                if (state.sending) R.string.sos_sending else R.string.sos_send,
                            ),
                            onClick = viewModel::openConfirm,
                            enabled = !state.sending,
                        )
                    }
                }
            }
        }

        if (state.addOpen) {
            AlertDialog(
                onDismissRequest = { if (!state.busy) viewModel.dismissAdd() },
                title = { Text(stringResource(R.string.sos_add_contact)) },
                text = {
                    Column {
                        NemoTextField(
                            value = state.name,
                            onValueChange = viewModel::onNameChange,
                            label = stringResource(R.string.sos_contact_name),
                            errorText = if (state.nameError) stringResource(R.string.error_required) else null,
                        )
                        Spacer(Modifier.height(8.dp))
                        NemoTextField(
                            value = state.phone,
                            onValueChange = viewModel::onPhoneChange,
                            label = stringResource(R.string.sos_contact_phone),
                            errorText = if (state.phoneInvalid) {
                                stringResource(R.string.error_invalid_phone)
                            } else {
                                null
                            },
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::addContact, enabled = !state.busy) {
                        Text(stringResource(R.string.action_add))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissAdd, enabled = !state.busy) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        if (state.confirmOpen) {
            AlertDialog(
                onDismissRequest = { if (!state.sending) viewModel.dismissConfirm() },
                title = { Text(stringResource(R.string.sos_confirm_title)) },
                text = {
                    Text(
                        text = stringResource(R.string.sos_confirm_body, state.contacts.size),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val permissions = arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_FINE_LOCATION,
                            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                val location = lastKnownLocation(context)
                                viewModel.triggerSos(location?.first, location?.second)
                            } else {
                                permissionLauncher.launch(permissions)
                            }
                        },
                        enabled = !state.sending,
                    ) {
                        Text(stringResource(R.string.sos_send))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissConfirm, enabled = !state.sending) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}
