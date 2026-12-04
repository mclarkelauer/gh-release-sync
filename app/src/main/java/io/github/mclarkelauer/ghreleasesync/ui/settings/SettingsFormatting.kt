package io.github.mclarkelauer.ghreleasesync.ui.settings

import io.github.mclarkelauer.ghreleasesync.auth.DeviceFlowResult
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import java.net.URLDecoder

/** Update-check intervals offered in Settings, in hours. */
internal val CHECK_INTERVAL_OPTIONS: List<Long> = listOf(1L, 3L, 6L, 12L, 24L)

internal fun intervalLabel(hours: Long): String = when (hours) {
    1L -> "Every hour"
    24L -> "Once a day"
    else -> "Every $hours hours"
}

/** One-line hint under the interval choices, e.g. "Next automatic check: every 6 hours, when online." */
internal fun scheduleHint(hours: Long): String = "Next automatic check: ${intervalLabel(hours).lowercase()}, when online."

/** User-facing text for how the device flow ended. */
internal fun signInResultMessage(result: DeviceFlowResult): String = when (result) {
    DeviceFlowResult.SUCCESS -> "Signed in to GitHub."
    DeviceFlowResult.DENIED -> "Sign-in was denied on GitHub. Start again if that was a mistake."
    DeviceFlowResult.EXPIRED -> "The code expired before it was approved. Start again to get a new code."
    DeviceFlowResult.FAILED -> "GitHub did not complete the sign-in. Try again."
}

/** User-facing text for an exception thrown while requesting a code or polling for the token. */
internal fun signInErrorMessage(error: Throwable): String = when (error) {
    is IOException -> "Network error. Check your connection and try again."
    is HttpException -> when (error.code()) {
        400, 401, 404 ->
            "GitHub rejected this app's client ID (HTTP ${error.code()}). Check that the OAuth app exists and has Device Flow enabled."
        403, 429 -> "GitHub rate limit reached. Wait a minute and try again."
        in 500..599 -> "GitHub is having trouble (HTTP ${error.code()}). Try again later."
        else -> "Sign-in failed (HTTP ${error.code()})."
    }
    // GitHub answers some client-ID problems with an error body instead of a code.
    is SerializationException ->
        "GitHub sent an unexpected reply. Check that the OAuth app has Device Flow enabled."
    else -> error.message?.takeIf { it.isNotBlank() } ?: "Sign-in failed."
}

/** One persisted URI permission, as plain data so the check below can be unit-tested. */
internal data class FolderGrant(val uri: String, val read: Boolean, val write: Boolean)

/** True when the app still holds persisted read and write access to [folderUri]. */
internal fun isFolderAccessHeld(folderUri: String, grants: List<FolderGrant>): Boolean =
    grants.any { it.uri == folderUri && it.read && it.write }

/**
 * Readable name from a Storage Access Framework tree URI, for when DocumentFile cannot give one.
 * content://com.android.externalstorage.documents/tree/primary%3ADownload%2Fgh gives "Download/gh".
 */
internal fun folderNameFromTreeUri(treeUri: String): String {
    val encoded = treeUri.substringAfter("/tree/", missingDelimiterValue = "")
        .substringBefore('/')
    if (encoded.isEmpty()) return treeUri
    val docId = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)
    val path = docId.substringAfter(':', missingDelimiterValue = docId)
    return path.ifEmpty { docId.substringBefore(':').ifEmpty { treeUri } }
}
