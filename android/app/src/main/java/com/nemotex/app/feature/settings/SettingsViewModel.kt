package com.nemotex.app.feature.settings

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

data class SettingsUiState(
    val verifyOpen: Boolean = false,
    val code: String = "",
    val busy: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
)

class SettingsViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun openVerify() {
        _uiState.update {
            it.copy(verifyOpen = true, code = "", errorRes = null, infoRes = null, busy = false)
        }
    }

    fun dismissVerify() {
        _uiState.update {
            it.copy(verifyOpen = false, code = "", errorRes = null, infoRes = null, busy = false)
        }
    }

    fun onCodeChange(value: String) {
        _uiState.update { it.copy(code = value.uppercase(), errorRes = null) }
    }

    fun sendCode() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                repository.requestEmailVerification()
                _uiState.update { it.copy(busy = false, infoRes = R.string.settings_code_sent) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = settingsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun sendCodeBySms() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                repository.requestEmailVerificationBySms()
                _uiState.update { it.copy(busy = false, infoRes = R.string.settings_code_sent_sms) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = settingsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun verify() {
        val current = _uiState.value
        if (current.busy) return
        if (current.code.isBlank()) {
            _uiState.update { it.copy(errorRes = R.string.error_invalid_code) }
            return
        }
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                repository.verifyEmail(current.code)
                _uiState.update {
                    it.copy(verifyOpen = false, code = "", busy = false, infoRes = R.string.settings_verified_done)
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        errorRes = if (error.statusCode == 400) {
                            R.string.error_invalid_code
                        } else {
                            settingsErrorRes(error)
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
            initializer { SettingsViewModel(repository) }
        }
    }
}

@StringRes
fun settingsErrorRes(error: ApiException): Int = when (error.statusCode) {
    401 -> R.string.error_session_expired
    409 -> R.string.error_phone_in_use
    429 -> R.string.error_too_many_attempts
    else -> R.string.error_generic
}
