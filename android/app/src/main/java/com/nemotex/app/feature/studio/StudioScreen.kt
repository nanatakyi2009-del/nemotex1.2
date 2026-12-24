package com.nemotex.app.feature.studio

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.studio.CustomizationOptions
import com.nemotex.app.ui.brand.PixelAvatar
import com.nemotex.app.ui.brand.PixelPet
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoTextField

@Composable
fun StudioScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: StudioViewModel = viewModel(factory = StudioViewModel.factory(authRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val errorRes = state.errorRes

    NemoScreen(
        title = stringResource(R.string.studio_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            NemoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.studio_preview),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PixelAvatar(config = state.avatar, size = 112.dp)
                    if (state.pet != null) {
                        Spacer(Modifier.height(0.dp))
                        Text(
                            text = "  ",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        PixelPet(pet = state.pet, size = 84.dp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            NemoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.studio_avatar),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(6.dp))
                OptionRow(
                    label = stringResource(R.string.studio_background),
                    options = CustomizationOptions.backgrounds,
                    selected = state.avatar.background,
                    onSelect = viewModel::selectBackground,
                )
                OptionRow(
                    label = stringResource(R.string.studio_body),
                    options = CustomizationOptions.bodies,
                    selected = state.avatar.body,
                    onSelect = viewModel::selectBody,
                )
                OptionRow(
                    label = stringResource(R.string.studio_eyes),
                    options = CustomizationOptions.eyes,
                    selected = state.avatar.eyes,
                    onSelect = viewModel::selectEyes,
                )
                OptionRow(
                    label = stringResource(R.string.studio_accessory),
                    options = CustomizationOptions.avatarAccessories,
                    selected = state.avatar.accessory,
                    onSelect = viewModel::selectAccessory,
                )
            }
            Spacer(Modifier.height(8.dp))

            NemoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.studio_pet),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = state.pet == null,
                        onClick = { viewModel.setPetEnabled(false) },
                        label = { Text(stringResource(R.string.studio_no_pet)) },
                    )
                    FilterChip(
                        selected = state.pet != null,
                        onClick = { viewModel.setPetEnabled(true) },
                        label = { Text(stringResource(R.string.studio_has_pet)) },
                    )
                }
                val pet = state.pet
                if (pet != null) {
                    OptionRow(
                        label = stringResource(R.string.studio_species),
                        options = CustomizationOptions.petSpecies,
                        selected = pet.species,
                        onSelect = viewModel::selectSpecies,
                    )
                    OptionRow(
                        label = stringResource(R.string.studio_pet_color),
                        options = CustomizationOptions.petColors,
                        selected = pet.color,
                        onSelect = viewModel::selectPetColor,
                    )
                    OptionRow(
                        label = stringResource(R.string.studio_accessory),
                        options = CustomizationOptions.petAccessories,
                        selected = pet.accessory,
                        onSelect = viewModel::selectPetAccessory,
                    )
                    NemoTextField(
                        value = pet.name,
                        onValueChange = viewModel::onPetNameChange,
                        label = stringResource(R.string.studio_pet_name),
                        errorText = if (state.petNameBlank) stringResource(R.string.error_pet_name) else null,
                    )
                }
            }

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
                    text = stringResource(R.string.studio_saved),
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

@Composable
private fun OptionRow(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(stringResource(studioOptionLabel(option))) },
            )
        }
    }
}

/** Label for a studio option id. Shared ids use the same label everywhere. */
@StringRes
fun studioOptionLabel(id: String): Int = when (id) {
    "navy" -> R.string.studio_option_navy
    "coral" -> R.string.studio_option_coral
    "turquoise" -> R.string.studio_option_turquoise
    "mist" -> R.string.studio_option_mist
    "plum" -> R.string.studio_option_plum
    "gold" -> R.string.studio_option_gold
    "lilac" -> R.string.studio_option_lilac
    "dot" -> R.string.studio_option_dot
    "wide" -> R.string.studio_option_wide
    "sleepy" -> R.string.studio_option_sleepy
    "happy" -> R.string.studio_option_happy
    "star" -> R.string.studio_option_star
    "none" -> R.string.studio_option_none
    "hat" -> R.string.studio_option_hat
    "glasses" -> R.string.studio_option_glasses
    "headphones" -> R.string.studio_option_headphones
    "crown" -> R.string.studio_option_crown
    "cat" -> R.string.studio_option_cat
    "dog" -> R.string.studio_option_dog
    "bunny" -> R.string.studio_option_bunny
    "bot" -> R.string.studio_option_bot
    "dragon" -> R.string.studio_option_dragon
    "bow" -> R.string.studio_option_bow
    "scarf" -> R.string.studio_option_scarf
    "sparkle" -> R.string.studio_option_sparkle
    else -> R.string.studio_option_none
}
