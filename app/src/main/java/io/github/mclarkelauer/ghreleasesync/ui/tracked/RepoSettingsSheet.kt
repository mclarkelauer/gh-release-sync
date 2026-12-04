package io.github.mclarkelauer.ghreleasesync.ui.tracked

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.domain.model.VersionRetention

internal fun VersionRetention.label(): String = when (this) {
    VersionRetention.KEEP_ALL -> "Keep old versions"
    VersionRetention.REPLACE_WITH_LATEST -> "Replace with latest"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoSettingsSheet(
    repo: TrackedRepo,
    onDismiss: () -> Unit,
    onSave: (TrackedRepo) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var filter by rememberSaveable(repo.id) { mutableStateOf(repo.assetFilter) }
    var includePrereleases by rememberSaveable(repo.id) { mutableStateOf(repo.includePrereleases) }
    var autoDownload by rememberSaveable(repo.id) { mutableStateOf(repo.autoDownload) }
    var retention by rememberSaveable(repo.id) { mutableStateOf(repo.retention) }
    val filterError = remember(filter) { validateAssetFilter(filter) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding(),
        ) {
            Text(repo.fullName, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Asset filter (regex)") },
                singleLine = true,
                isError = filterError != null,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                ),
                supportingText = {
                    Text(filterError ?: "Every asset whose file name matches is downloaded.")
                },
            )

            Spacer(Modifier.height(8.dp))
            SwitchRow("Include pre-releases", includePrereleases) { includePrereleases = it }
            SwitchRow("Download new releases automatically", autoDownload) { autoDownload = it }

            Spacer(Modifier.height(8.dp))
            Text("When a new release downloads", style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                VersionRetention.entries.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = retention == option,
                                onClick = { retention = option },
                                role = Role.RadioButton,
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = retention == option, onClick = null)
                        Text(option.label(), modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    onClick = {
                        onSave(
                            repo.copy(
                                assetFilter = filter,
                                includePrereleases = includePrereleases,
                                autoDownload = autoDownload,
                                retention = retention,
                            ),
                        )
                    },
                    enabled = filterError == null,
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text("Save") }
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}
