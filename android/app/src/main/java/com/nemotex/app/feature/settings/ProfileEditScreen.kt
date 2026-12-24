package com.nemotex.app.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.feature.auth.AuthValidation
import com.nemotex.app.feature.auth.FieldError
import com.nemotex.app.feature.auth.fieldErrorRes
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoTextField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class ProfileEditUiState(
    val displayName: String = "",
    val phone: String = "",
    val bio: String = "",
    val displayNameError: FieldError? = null,
    val phoneError: FieldError? = null,
    val bioError: Boolean = false,
    val busy: Boolean = false,
    val saved: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
)

class ProfileEditViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ProfileEditUiState())
    val uiState: StateFlow<ProfileEditUiState> = _uiState.asStateFlow()

    init {
        val user = (repository.state.value as? AuthState.SignedIn)?.user
        _uiState.value = ProfileEditUiState(
            displayName = user?.profile?.displayName.orEmpty(),
            phone = user?.phone.orEmpty(),
            bio = user?.profile?.bio.orEmpty(),
        )
    }

    fun onDisplayNameChange(value: String) {
        _uiState.update { it.copy(displayName = value, displayNameError = null, errorRes = null, saved = false) }
    }

    fun onPhoneChange(value: String) {
        _uiState.update { it.copy(phone = value, phoneError = null, errorRes = null, saved = false) }
    }

    fun onBioChange(value: String) {
        _uiState.update { it.copy(bio = value, bioError = false, errorRes = null, saved = false) }
    }

    fun save() {
        val current = _uiState.value
        if (current.busy) return
        val nameError = AuthValidation.displayName(current.displayName)
        val phoneError = AuthValidation.phone(current.phone)
        val bioTooLong = current.bio.trim().length > 300
        if (nameError != null || phoneError != null || bioTooLong) {
            _uiState.update {
                it.copy(
                    displayNameError = nameError,
                    phoneError = phoneError,
                    bioError = bioTooLong,
                    errorRes = null,
                    saved = false,
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                busy = true,
                displayNameError = null,
                phoneError = null,
                bioError = false,
                errorRes = null,
                saved = false,
            )
        }
        viewModelScope.launch {
            try {
                val updated = repository.updateProfile(current.displayName, current.bio)
                val desiredPhone = current.phone.trim().ifEmpty { null }
                // Only send the phone when it changed, so an empty body never clears it.
                if (desiredPhone != updated.phone) repository.updatePhone(desiredPhone)
                _uiState.update { it.copy(busy = false, saved = true) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = settingsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ProfileEditViewModel(repository) }
        }
    }
}

@Composable
fun ProfileEditScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfileEditViewModel = viewModel(factory = ProfileEditViewModel.factory(authRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    NemoScreen(
        title = stringResource(R.string.profile_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(20.dp),
        ) {
            NemoTextField(
                value = state.displayName,
                onValueChange = viewModel::onDisplayNameChange,
                label = stringResource(R.string.label_display_name),
                errorText = state.displayNameError?.let { stringResource(fieldErrorRes(it)) },
            )
            Spacer(Modifier.height(12.dp))
            NemoTextField(
                value = state.phone,
                onValueChange = viewModel::onPhoneChange,
                label = stringResource(R.string.label_phone),
                errorText = state.phoneError?.let { stringResource(fieldErrorRes(it)) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone,
                ),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.bio,
                onValueChange = viewModel::onBioChange,
                label = { Text(stringResource(R.string.label_bio)) },
                isError = state.bioError,
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.bioError) {
                Text(
                    text = stringResource(R.string.error_generic),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                )
            }
            val errorRes = state.errorRes
            if (errorRes != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(errorRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.saved) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.profile_saved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(20.dp))
            NemoPrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = viewModel::save,
                enabled = !state.busy,
            )
        }
    }
}
