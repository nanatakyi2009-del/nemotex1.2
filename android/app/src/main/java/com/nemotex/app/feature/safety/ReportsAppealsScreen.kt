package com.nemotex.app.feature.safety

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
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AppealDto
import com.nemotex.app.data.remote.ReportDto
import com.nemotex.app.data.safety.SafetyRepository
import com.nemotex.app.data.safety.safetyErrorRes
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

data class ReportsUiState(
    val reports: List<ReportDto> = emptyList(),
    val appeals: List<AppealDto> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val appealTarget: ReportDto? = null,
    val appealText: String = "",
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
)

class ReportsViewModel(private val repository: SafetyRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ReportsUiState())
    val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val reports = repository.myReports()
                val appeals = repository.myAppeals()
                _uiState.update { it.copy(reports = reports, appeals = appeals, loading = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = safetyErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun openAppeal(report: ReportDto) {
        _uiState.update { it.copy(appealTarget = report, appealText = "", errorRes = null, infoRes = null) }
    }

    fun dismissAppeal() {
        _uiState.update { it.copy(appealTarget = null, appealText = "") }
    }

    fun onAppealTextChange(value: String) {
        _uiState.update { it.copy(appealText = value.take(1000), errorRes = null) }
    }

    fun submitAppeal() {
        val current = _uiState.value
        val target = current.appealTarget ?: return
        if (current.busy) return
        if (current.appealText.trim().length < 10) {
            _uiState.update { it.copy(errorRes = R.string.error_appeal_short) }
            return
        }
        _uiState.update { it.copy(busy = true, errorRes = null) }
        viewModelScope.launch {
            try {
                repository.submitAppeal(target.id, current.appealText)
                val appeals = repository.myAppeals()
                _uiState.update {
                    it.copy(
                        busy = false,
                        appeals = appeals,
                        appealTarget = null,
                        appealText = "",
                        infoRes = R.string.reports_appeal_sent,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        errorRes = if (error.statusCode == 409) {
                            R.string.error_appeal_exists
                        } else if (error.statusCode == 400) {
                            R.string.error_appeal_short
                        } else {
                            safetyErrorRes(error)
                        },
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: SafetyRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ReportsViewModel(repository) }
        }
    }
}

@Composable
fun ReportsAppealsScreen(
    safetyRepository: SafetyRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReportsViewModel = viewModel(factory = ReportsViewModel.factory(safetyRepository)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val errorRes = state.errorRes
    val infoRes = state.infoRes

    NemoScreen(
        title = stringResource(R.string.reports_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                state.loading -> NemoLoadingState(text = stringResource(R.string.reports_loading))
                state.reports.isEmpty() && state.appeals.isEmpty() && errorRes != null -> NemoErrorState(
                    message = stringResource(errorRes),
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

                    Text(
                        text = stringResource(R.string.reports_mine),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (state.reports.isEmpty()) {
                        Text(
                            text = stringResource(R.string.reports_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                    state.reports.forEach { report ->
                        val hasOpenAppeal = state.appeals.any {
                            it.reportId == report.id && it.status == "OPEN"
                        }
                        NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(
                                            if (report.role == "REPORTED") R.string.reports_against_you
                                            else R.string.reports_you_filed,
                                            report.reportedDisplayName.ifBlank { report.reportedUsername },
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "${report.reason} · ${report.status} · ${report.createdAt.take(10)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    report.resolutionNote?.takeIf { it.isNotBlank() }?.let { note ->
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = stringResource(R.string.reports_moderator_note, note),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (report.status != "OPEN" && !hasOpenAppeal) {
                                    TextButton(
                                        onClick = { viewModel.openAppeal(report) },
                                        enabled = !state.busy,
                                    ) {
                                        Text(stringResource(R.string.reports_appeal))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.appeals_mine),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (state.appeals.isEmpty()) {
                        Text(
                            text = stringResource(R.string.appeals_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                    state.appeals.forEach { appeal ->
                        NemoCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                text = appeal.status,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(text = appeal.text, style = MaterialTheme.typography.bodyMedium)
                            appeal.resolutionNote?.takeIf { it.isNotBlank() }?.let { note ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.reports_moderator_note, note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        val target = state.appealTarget
        if (target != null) {
            AlertDialog(
                onDismissRequest = { if (!state.busy) viewModel.dismissAppeal() },
                title = { Text(stringResource(R.string.reports_appeal_title)) },
                text = {
                    Column {
                        Text(
                            text = stringResource(R.string.reports_appeal_body),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = state.appealText,
                            onValueChange = viewModel::onAppealTextChange,
                            label = { Text(stringResource(R.string.reports_appeal_hint)) },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 5,
                            shape = RoundedCornerShape(14.dp),
                        )
                        if (errorRes != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(errorRes),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::submitAppeal, enabled = !state.busy) {
                        Text(stringResource(R.string.reports_appeal_send))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissAppeal, enabled = !state.busy) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}
