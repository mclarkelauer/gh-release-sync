package io.github.mclarkelauer.ghreleasesync.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    val signedIn: Boolean,
    /** Storage Access Framework tree URI the user picked for downloads. */
    val downloadFolderUri: String?,
    val checkIntervalHours: Long,
)

// TODO: move the token to EncryptedSharedPreferences or a Keystore-backed store before release.
@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val token = stringPreferencesKey("github_token")
    private val folder = stringPreferencesKey("download_folder_uri")
    private val interval = longPreferencesKey("check_interval_hours")

    val settings: Flow<AppSettings> = context.dataStore.data.map {
        AppSettings(
            signedIn = !it[token].isNullOrBlank(),
            downloadFolderUri = it[folder],
            checkIntervalHours = it[interval] ?: 12L,
        )
    }

    suspend fun currentToken(): String? = context.dataStore.data.first()[token]

    suspend fun setToken(value: String?) = context.dataStore.edit {
        if (value == null) it.remove(token) else it[token] = value
    }

    suspend fun setDownloadFolder(uri: String) = context.dataStore.edit { it[folder] = uri }

    suspend fun setCheckIntervalHours(hours: Long) = context.dataStore.edit { it[interval] = hours }
}
