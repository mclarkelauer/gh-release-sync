package io.github.mclarkelauer.ghreleasesync.ui.settings

import android.content.Context
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile

internal data class FolderStatus(val displayName: String, val accessHeld: Boolean)

/** Looks up the chosen download folder's name and whether the app still has access to it. */
internal fun folderStatus(context: Context, folderUri: String): FolderStatus {
    val grants = context.contentResolver.persistedUriPermissions.map {
        FolderGrant(it.uri.toString(), it.isReadPermission, it.isWritePermission)
    }
    val held = isFolderAccessHeld(folderUri, grants)
    val name = if (held) {
        runCatching { DocumentFile.fromTreeUri(context, folderUri.toUri())?.name }.getOrNull()
    } else {
        null
    }
    return FolderStatus(name ?: folderNameFromTreeUri(folderUri), held)
}
