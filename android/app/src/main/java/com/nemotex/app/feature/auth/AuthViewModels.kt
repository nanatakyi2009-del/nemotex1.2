package com.nemotex.app.feature.auth

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.remote.ApiException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class LoginUiState(
    val identifier: String = "",
    val password: String = "",
    val identifierError: FieldError? = null,
    val passwordError: FieldError? = null,
    val isSubmitting: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
)

class LoginViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onIdentifierChange(value: String) {
        _uiState.update { it.copy(identifier = value, identifierError = null, errorRes = null) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, passwordError = null, errorRes = null) }
    }

    fun submit() {
        val current = _uiState.value
        if (current.isSubmitting) return
        val identifierError = AuthValidation.identifier(current.identifier)
        val passwordError = AuthValidation.loginPassword(current.password)
        if (identifierError != null || passwordError != null) {
            _uiState.update {
                it.copy(identifierError = identifierError, passwordError = passwordError, errorRes = null)
            }
            return
        }
        _uiState.update {
            it.copy(isSubmitting = true, identifierError = null, passwordError = null, errorRes = null)
        }
        viewModelScope.launch {
            try {
                repository.login(current.identifier, current.password)
                _uiState.update { it.copy(isSubmitting = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(isSubmitting = false, errorRes = authErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(isSubmitting = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { LoginViewModel(repository) }
        }
    }
}

data class RegisterUiState(
    val displayName: String = "",
    val username: String = "",
    val email: String = "",
    val phone: String = "",
    val password: String = "",
    val displayNameError: FieldError? = null,
    val usernameError: FieldError? = null,
    val emailError: FieldError? = null,
    val phoneError: FieldError? = null,
    val passwordError: FieldError? = null,
    val isSubmitting: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
)

class RegisterViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(RegisterUiState())
    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    fun onDisplayNameChange(value: String) {
        _uiState.update { it.copy(displayName = value, displayNameError = null, errorRes = null) }
    }

    fun onUsernameChange(value: String) {
        _uiState.update { it.copy(username = value.lowercase(), usernameError = null, errorRes = null) }
    }

    fun onEmailChange(value: String) {
        _uiState.update { it.copy(email = value, emailError = null, errorRes = null) }
    }

    fun onPhoneChange(value: String) {
        _uiState.update { it.copy(phone = value, phoneError = null, errorRes = null) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, passwordError = null, errorRes = null) }
    }

    fun submit() {
        val current = _uiState.value
        if (current.isSubmitting) return
        val displayNameError = AuthValidation.displayName(current.displayName)
        val usernameError = AuthValidation.username(current.username)
        val emailError = AuthValidation.email(current.email)
        val phoneError = AuthValidation.phone(current.phone)
        val passwordError = AuthValidation.newPassword(current.password)
        if (displayNameError != null || usernameError != null || emailError != null || phoneError != null || passwordError != null) {
            _uiState.update {
                it.copy(
                    displayNameError = displayNameError,
                    usernameError = usernameError,
                    emailError = emailError,
                    phoneError = phoneError,
                    passwordError = passwordError,
                    errorRes = null,
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                isSubmitting = true,
                displayNameError = null,
                usernameError = null,
                emailError = null,
                phoneError = null,
                passwordError = null,
                errorRes = null,
            )
        }
        viewModelScope.launch {
            try {
                repository.register(
                    email = current.email,
                    username = current.username,
                    password = current.password,
                    displayName = current.displayName,
                    phone = current.phone,
                )
                _uiState.update { it.copy(isSubmitting = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(isSubmitting = false, errorRes = authErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(isSubmitting = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { RegisterViewModel(repository) }
        }
    }
}
