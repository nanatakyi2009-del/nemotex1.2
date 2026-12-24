package com.nemotex.app.feature.auth

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoTextField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class ForgotPasswordUiState(
    val email: String = "",
    val code: String = "",
    val newPassword: String = "",
    val codeSent: Boolean = false,
    val done: Boolean = false,
    val busy: Boolean = false,
    val emailError: FieldError? = null,
    val passwordError: FieldError? = null,
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
)

class ForgotPasswordViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ForgotPasswordUiState())
    val uiState: StateFlow<ForgotPasswordUiState> = _uiState.asStateFlow()

    fun onEmailChange(value: String) {
        _uiState.update { it.copy(email = value, emailError = null, errorRes = null) }
    }

    fun onCodeChange(value: String) {
        _uiState.update { it.copy(code = value.uppercase(), errorRes = null) }
    }

    fun onNewPasswordChange(value: String) {
        _uiState.update { it.copy(newPassword = value, passwordError = null, errorRes = null) }
    }

    fun requestCode() {
        val current = _uiState.value
        if (current.busy) return
        val emailError = AuthValidation.email(current.email)
        if (emailError != null) {
            _uiState.update { it.copy(emailError = emailError, errorRes = null) }
            return
        }
        _uiState.update { it.copy(busy = true, emailError = null, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                repository.forgotPassword(current.email)
                _uiState.update {
                    it.copy(busy = false, codeSent = true, infoRes = R.string.forgot_code_sent)
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = forgotErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun resetPassword() {
        val current = _uiState.value
        if (current.busy) return
        val passwordError = AuthValidation.newPassword(current.newPassword)
        if (current.code.isBlank() || passwordError != null) {
            _uiState.update {
                it.copy(
                    passwordError = passwordError,
                    errorRes = if (current.code.isBlank()) R.string.error_invalid_code else null,
                )
            }
            return
        }
        _uiState.update { it.copy(busy = true, passwordError = null, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                repository.resetPassword(current.email, current.code, current.newPassword)
                _uiState.update {
                    it.copy(busy = false, done = true, infoRes = R.string.forgot_done)
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        errorRes = if (error.statusCode == 400) {
                            R.string.error_invalid_code
                        } else {
                            forgotErrorRes(error)
                        },
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ForgotPasswordViewModel(repository) }
        }
    }
}

@StringRes
private fun forgotErrorRes(error: ApiException): Int = when (error.statusCode) {
    429 -> R.string.error_too_many_attempts
    else -> R.string.error_generic
}

@Composable
fun ForgotPasswordScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForgotPasswordViewModel = viewModel(factory = ForgotPasswordViewModel.factory(authRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    NemoScreen(
        title = stringResource(R.string.forgot_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.forgot_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            NemoTextField(
                value = state.email,
                onValueChange = viewModel::onEmailChange,
                label = stringResource(R.string.label_email),
                errorText = state.emailError?.let { stringResource(fieldErrorRes(it)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            if (!state.codeSent) {
                Spacer(Modifier.height(20.dp))
                NemoPrimaryButton(
                    text = stringResource(R.string.forgot_send_code),
                    onClick = viewModel::requestCode,
                    enabled = !state.busy,
                )
            } else {
                Spacer(Modifier.height(12.dp))
                NemoTextField(
                    value = state.code,
                    onValueChange = viewModel::onCodeChange,
                    label = stringResource(R.string.forgot_code_label),
                )
                Spacer(Modifier.height(12.dp))
                NemoTextField(
                    value = state.newPassword,
                    onValueChange = viewModel::onNewPasswordChange,
                    label = stringResource(R.string.forgot_new_password),
                    errorText = state.passwordError?.let { stringResource(fieldErrorRes(it)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Spacer(Modifier.height(20.dp))
                NemoPrimaryButton(
                    text = stringResource(R.string.forgot_reset),
                    onClick = viewModel::resetPassword,
                    enabled = !state.busy && !state.done,
                )
            }
            val infoRes = state.infoRes
            if (infoRes != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(infoRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            val errorRes = state.errorRes
            if (errorRes != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(errorRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.done) {
                Spacer(Modifier.height(20.dp))
                NemoPrimaryButton(
                    text = stringResource(R.string.action_sign_in),
                    onClick = onSignIn,
                )
            }
        }
    }
}
