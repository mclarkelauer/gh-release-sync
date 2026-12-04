package io.github.mclarkelauer.ghreleasesync.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.mclarkelauer.ghreleasesync.auth.DeviceFlowAuth
import io.github.mclarkelauer.ghreleasesync.auth.DeviceFlowResult
import io.github.mclarkelauer.ghreleasesync.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Progress of a device-flow sign-in started from this screen. */
sealed interface SignInState {
    data object Idle : SignInState
    /** Asking GitHub for a user code. */
    data object Requesting : SignInState
    /** Showing the code and polling until the user approves it on GitHub. */
    data class WaitingForUser(val userCode: String, val verificationUri: String) : SignInState
    data class Finished(val message: String, val success: Boolean) : SignInState
}

data class SettingsUiState(
    val loading: Boolean = true,
    val signedIn: Boolean = false,
    /** GitHub login of the signed-in user, when it could be fetched. */
    val login: String? = null,
    /** False when the build has no OAuth client ID, so sign-in is disabled. */
    val signInAvailable: Boolean = true,
    val signIn: SignInState = SignInState.Idle,
    val downloadFolderUri: String? = null,
    val checkIntervalHours: Long = 12L,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val auth: DeviceFlowAuth,
) : ViewModel() {

    private val signIn = MutableStateFlow<SignInState>(SignInState.Idle)

    private val login = settingsStore.settings
        .map { it.signedIn }
        .distinctUntilChanged()
        .mapLatest { signedIn -> if (signedIn) auth.currentLogin() else null }
        .onStart { emit(null) }

    val state: StateFlow<SettingsUiState> = combine(settingsStore.settings, login, signIn) { s, name, flow ->
        SettingsUiState(
            loading = false,
            signedIn = s.signedIn,
            login = name.takeIf { s.signedIn },
            signInAvailable = auth.isConfigured,
            signIn = flow,
            downloadFolderUri = s.downloadFolderUri,
            checkIntervalHours = s.checkIntervalHours,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    private var signInJob: Job? = null

    fun signIn() {
        if (!auth.isConfigured || signInJob?.isActive == true) return
        signInJob = viewModelScope.launch {
            signIn.value = SignInState.Requesting
            try {
                val code = auth.start()
                signIn.value = SignInState.WaitingForUser(code.userCode, code.verificationUri)
                val result = auth.awaitToken(code)
                signIn.value = SignInState.Finished(signInResultMessage(result), result == DeviceFlowResult.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                signIn.value = SignInState.Finished(signInErrorMessage(e), success = false)
            }
        }
    }

    /** Stops polling. GitHub drops the unused code when it expires. */
    fun cancelSignIn() {
        signInJob?.cancel()
        signInJob = null
        signIn.value = SignInState.Idle
    }

    fun dismissSignInMessage() {
        if (signIn.value is SignInState.Finished) signIn.value = SignInState.Idle
    }

    fun signOut() {
        cancelSignIn()
        viewModelScope.launch { auth.signOut() }
    }

    fun setDownloadFolder(uri: String) {
        viewModelScope.launch { settingsStore.setDownloadFolder(uri) }
    }

    fun setCheckInterval(hours: Long) {
        if (hours !in CHECK_INTERVAL_OPTIONS) return
        viewModelScope.launch { settingsStore.setCheckIntervalHours(hours) }
    }
}
