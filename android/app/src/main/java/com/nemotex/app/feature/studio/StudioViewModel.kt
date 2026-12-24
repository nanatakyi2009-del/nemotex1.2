package com.nemotex.app.feature.studio

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AvatarConfigDto
import com.nemotex.app.data.remote.PetConfigDto
import com.nemotex.app.data.studio.CustomizationOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class StudioUiState(
    val avatar: AvatarConfigDto = CustomizationOptions.defaultAvatar,
    /** Null means no pet. */
    val pet: PetConfigDto? = null,
    val busy: Boolean = false,
    val saved: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
) {
    val petNameBlank: Boolean get() = pet != null && pet.name.isBlank()
}

class StudioViewModel(private val repository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(initialState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private fun initialState(): StudioUiState {
        val profile = (repository.state.value as? AuthState.SignedIn)?.user?.profile
        return StudioUiState(
            avatar = profile?.avatarConfig ?: CustomizationOptions.defaultAvatar,
            pet = profile?.pet,
        )
    }

    private fun changeAvatar(transform: (AvatarConfigDto) -> AvatarConfigDto) {
        _uiState.update {
            it.copy(avatar = transform(it.avatar), saved = false, errorRes = null)
        }
    }

    fun selectBackground(value: String) = changeAvatar { it.copy(background = value) }

    fun selectBody(value: String) = changeAvatar { it.copy(body = value) }

    fun selectEyes(value: String) = changeAvatar { it.copy(eyes = value) }

    fun selectAccessory(value: String) = changeAvatar { it.copy(accessory = value) }

    /** Turns the pet on with its current or default choices, or removes it. */
    fun setPetEnabled(enabled: Boolean) {
        _uiState.update {
            if (enabled) {
                it.copy(pet = it.pet ?: CustomizationOptions.defaultPet, saved = false, errorRes = null)
            } else {
                it.copy(pet = null, saved = false, errorRes = null)
            }
        }
    }

    private fun changePet(transform: (PetConfigDto) -> PetConfigDto) {
        _uiState.update {
            val pet = it.pet ?: CustomizationOptions.defaultPet
            it.copy(pet = transform(pet), saved = false, errorRes = null)
        }
    }

    fun selectSpecies(value: String) = changePet { it.copy(species = value) }

    fun selectPetColor(value: String) = changePet { it.copy(color = value) }

    fun selectPetAccessory(value: String) = changePet { it.copy(accessory = value) }

    fun onPetNameChange(value: String) {
        changePet { it.copy(name = value.take(CustomizationOptions.PET_NAME_MAX)) }
    }

    fun save() {
        val current = _uiState.value
        if (current.busy) return
        val pet = current.pet
        if (pet != null && pet.name.trim().isEmpty()) {
            _uiState.update { it.copy(errorRes = R.string.error_pet_name, saved = false) }
            return
        }
        _uiState.update { it.copy(busy = true, errorRes = null, saved = false) }
        viewModelScope.launch {
            try {
                repository.updateCustomization(current.avatar, pet?.copy(name = pet.name.trim()))
                _uiState.update {
                    it.copy(
                        busy = false,
                        saved = true,
                        pet = pet?.copy(name = pet.name.trim()),
                    )
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        errorRes = if (error.statusCode == 401) R.string.error_session_expired else R.string.error_generic,
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { StudioViewModel(repository) }
        }
    }
}
