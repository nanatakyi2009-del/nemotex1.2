package com.nemotex.app.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.remote.PublicUserDto
import com.nemotex.app.ui.brand.PixelAvatar
import com.nemotex.app.ui.brand.PixelPet
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoSecondaryButton
import com.nemotex.app.ui.components.NemoTextField

@Composable
fun SettingsScreen(
    authRepository: AuthRepository,
    user: PublicUserDto?,
    signingOut: Boolean,
    onBack: () -> Unit,
    onSignOut: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenStudio: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenSos: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(authRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val errorRes = state.errorRes
    val infoRes = state.infoRes

    NemoScreen(
        title = stringResource(R.string.settings_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            if (errorRes != null && !state.verifyOpen) {
                Text(
                    text = stringResource(errorRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (infoRes != null && !state.verifyOpen) {
                Text(
                    text = stringResource(infoRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (user != null) {
                NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(
                        text = stringResource(R.string.settings_account),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PixelAvatar(config = user.profile.avatarConfig, size = 56.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = user.profile.displayName,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            user.profile.pet?.let { pet ->
                                Spacer(Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    PixelPet(pet = pet, size = 24.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.settings_pet_name, pet.name),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_username, user.username),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = user.email,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            if (user.emailVerified) R.string.settings_email_verified
                            else R.string.settings_email_unverified,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (user.emailVerified) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    if (!user.emailVerified) {
                        TextButton(onClick = viewModel::openVerify) {
                            Text(stringResource(R.string.settings_verify_email))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                SettingsItem(stringResource(R.string.settings_edit_profile), onClick = onEditProfile)
                SettingsItem(stringResource(R.string.settings_studio), onClick = onOpenStudio)
                SettingsItem(stringResource(R.string.settings_devices), onClick = onOpenDevices)
                SettingsItem(stringResource(R.string.settings_contacts), onClick = onOpenContacts)
                SettingsItem(stringResource(R.string.settings_assistant), onClick = onOpenAssistant)
                SettingsItem(stringResource(R.string.settings_reports), onClick = onOpenReports)
                SettingsItem(stringResource(R.string.settings_sos), onClick = onOpenSos)
            }
            SettingsItem(stringResource(R.string.settings_notifications), onClick = onOpenNotifications)
            SettingsItem(stringResource(R.string.settings_privacy))
            Setti