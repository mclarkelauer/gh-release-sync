package io.github.mclarkelauer.ghreleasesync.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    if (state.loading) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { CircularProgressIndicator() }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        AccountSection(
            state = state,
            onSignIn = viewModel::signIn,
            onCancel = viewModel::cancelSignIn,
            onDismissMessage = viewModel::dismissSignInMessage,
            onSignOut = viewModel::signOut,
        )
        HorizontalDivider()
        DownloadFolderSection(
            folderUri = state.downloadFolderUri,
            onFolderChosen = viewModel::setDownloadFolder,
        )
        HorizontalDivider()
        UpdateChecksSection(
            selectedHours = state.checkIntervalHours,
            onSelect = viewModel::setCheckInterval,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun HelpText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// region GitHub account

@Composable
private fun AccountSection(
    state: SettingsUiState,
    onSignIn: () -> Unit,
    onCancel: () -> Unit,
    onDismissMessage: () -> Unit,
    onSignOut: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("GitHub account")

        val finished = state.signIn as? SignInState.Finished
        when {
            state.signedIn -> {
                if (finished != null && finished.success) {
                    OutcomeCard(finished.message, success = true, onDismiss = onDismissMessage)
                }
                Text(
                    state.login?.let { "Signed in as $it" } ?: "Signed in",
                    style = MaterialTheme.typography.bodyLarge,
                )
                HelpText("Requests use your account's limit of 5,000 per hour.")
                OutlinedButton(onClick = onSignOut) { Text("Sign out") }
            }

            !state.signInAvailable -> {
                HelpText(RATE_LIMIT_NOTE)
                Text(
                    "Sign-in is turned off in this build: it has no GitHub OAuth client ID. " +
                        "To enable it, create an OAuth app with Device Flow enabled and set githubClientId " +
                        "in gradle.properties (see the README).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Button(onClick = onSignIn, enabled = false) { Text("Sign in with GitHub") }
            }

            else -> when (val flow = state.signIn) {
                SignInState.Idle -> {
                    HelpText(RATE_LIMIT_NOTE)
                    Button(onClick = onSignIn) { Text("Sign in with GitHub") }
                }

                SignInState.Requesting -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Getting a sign-in code from GitHub…")
                    }
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }

                is SignInState.WaitingForUser -> DeviceCodePanel(flow, onCancel)

                is SignInState.Finished -> {
                    OutcomeCard(flow.message, success = flow.success, onDismiss = onDismissMessage)
                    HelpText(RATE_LIMIT_NOTE)
                    Button(onClick = onSignIn) { Text(if (flow.success) "Sign in with GitHub" else "Try again") }
                }
            }
        }
    }
}

private const val RATE_LIMIT_NOTE =
    "Signing in is optional. Without it, GitHub allows 60 requests per hour from your network, " +
        "which can run out with many tracked repositories. Signed in, the limit is 5,000 per hour."

@Composable
private fun DeviceCodePanel(flow: SignInState.WaitingForUser, onCancel: () -> Unit) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Enter this code on GitHub:", style = MaterialTheme.typography.bodyLarge)
            SelectionContainer {
                Text(
                    flow.userCode,
                    style = MaterialTheme.typography.displaySmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { copyToClipboard(context, flow.userCode) }) { Text("Copy code") }
                Button(onClick = { openInBrowser(context, flow.verificationUri) }) { Text("Open GitHub") }
            }
            HelpText("Open ${flow.verificationUri}, enter the code, and approve access. This screen updates on its own.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun OutcomeCard(message: String, success: Boolean, onDismiss: () -> Unit) {
    val colors = if (success) {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    } else {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (success) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = if (success) "Success" else "Error",
            )
            Spacer(Modifier.width(12.dp))
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

private fun copyToClipboard(context: Context, code: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("GitHub sign-in code", code))
    // Android 13+ shows its own confirmation when something is copied.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
    }
}

private fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No browser found. Open $url manually.", Toast.LENGTH_LONG).show()
    }
}

// endregion

// region Download folder

@Composable
private fun DownloadFolderSection(
    folderUri: String?,
    onFolderChosen: (String) -> Unit,
) {
    val context = LocalContext.current
    // Re-check access when returning to the app: the user may have revoked it in system settings.
    var refreshKey by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshKey++ }
    val status = remember(folderUri, refreshKey) { folderUri?.let { folderStatus(context, it) } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            Toast.makeText(context, "Could not get access to that folder. Choose another.", Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        val newUri = uri.toString()
        // Drop the grant on the old folder so persisted permissions do not pile up.
        if (folderUri != null && folderUri != newUri) {
            runCatching { context.contentResolver.releasePersistableUriPermission(folderUri.toUri(), flags) }
        }
        onFolderChosen(newUri)
        refreshKey++
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Download folder")
        HelpText("Release files are saved here, one subfolder per repository.")
        Text(
            status?.displayName ?: "Not set",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (status != null && !status.accessHeld) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "The app no longer has access to this folder. Choose it again to keep downloading.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Button(onClick = { picker.launch(null) }) {
            Text(if (folderUri == null) "Choose folder" else "Change folder")
        }
    }
}

// endregion

// region Update checks

@Composable
private fun UpdateChecksSection(
    selectedHours: Long,
    onSelect: (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("Update checks")
        HelpText("How often to check tracked repositories for new releases in the background.")
        Column(Modifier.selectableGroup()) {
            CHECK_INTERVAL_OPTIONS.forEach { hours ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = hours == selectedHours,
                            onClick = { onSelect(hours) },
                            role = Role.RadioButton,
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = hours == selectedHours, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Text(intervalLabel(hours), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        HelpText(scheduleHint(selectedHours))
    }
}

// endregion
