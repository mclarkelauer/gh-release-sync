package io.github.mclarkelauer.ghreleasesync.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** A download problem that retrying will not fix (no folder, lost access, HTTP 4xx). */
class DownloadException(message: String) : Exception(message)

/** A server-side HTTP failure (5xx, 429, 408) worth retrying. */
class RetryableHttpException(val code: Int, message: String) : IOException(message)

/** Whether the download folder is usable. */
enum class FolderState { NOT_SET, ACCESS_LOST, READY }

internal const val NO_FOLDER_MESSAGE = "No download folder is set. Choose one in Settings."
internal const val ACCESS_LOST_MESSAGE = "The app lost access to the download folder. Choose it again in Settings."

/** Result of a successful [AssetDownloader.download]. */
data class DownloadResult(
    val downloaded: List<String>,
    val skipped: List<String>,
)

/**
 * Downloads release assets into the user's Storage Access Framework folder.
 *
 * Layout: `<tree root>/<forge>/<owner>__<name>/<tag>/<asset>` (see DownloadLayout.kt). Each asset streams
 * into `<asset>.part` and is renamed when complete, so a file with the final name is always whole.
 * Call it from a worker ([DownloadWorker]); use [DownloadScheduler] to start downloads.
 */
@Singleton
class AssetDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("download") private val client: OkHttpClient,
    private val settingsStore: SettingsStore,
) {
    /** Serializes folder creation and deletion so parallel jobs do not create "name (1)" duplicates. */
    private val folderLock = Mutex()

    suspend fun folderState(): FolderState = folderState(settingsStore.settings.first().downloadFolderUri)

    suspend fun folderState(folderUri: String?): FolderState = withContext(Dispatchers.IO) {
        when {
            folderUri == null -> FolderState.NOT_SET
            openRoot(folderUri) == null -> FolderState.ACCESS_LOST
            else -> FolderState.READY
        }
    }

    /**
     * Downloads [assets] of release [tag] for [repo]. Throws [DownloadException] for problems that
     * retrying will not fix and [IOException] for ones it might. Already-complete files are skipped.
     * Never deletes other releases; retention is [removeOtherTagFolders], decided by [DownloadWorker].
     */
    suspend fun download(
        repo: TrackedRepo,
        tag: String,
        assets: List<Asset>,
        onProgress: suspend (DownloadProgress) -> Unit = {},
    ): DownloadResult = withContext(Dispatchers.IO) {
        val root = requireRoot()
        val tagDir = folderLock.withLock {
            root.findOrCreateDir(forgeFolderName(repo.source))
                .findOrCreateDir(repoFolderName(repo.owner, repo.name))
                .findOrCreateDir(tagFolderName(tag))
        }

        val total = assets.sumOf { it.sizeBytes.coerceAtLeast(0) }
        var doneBefore = 0L
        val downloaded = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        onProgress(DownloadProgress(0, total, assets.firstOrNull()?.name, 0, assets.size))

        assets.forEachIndexed { index, asset ->
            currentCoroutineContext().ensureActive()
            val finalName = assetFileName(asset.name)
            val existing = tagDir.findFile(finalName)
            if (existing != null && existing.isFile && asset.sizeBytes > 0 && existing.length() == asset.sizeBytes) {
                skipped += asset.name
            } else {
                downloadOne(tagDir, finalName, existing, asset) { written ->
                    onProgress(DownloadProgress(doneBefore + written, total, asset.name, index, assets.size))
                }
                downloaded += asset.name
            }
            doneBefore += asset.sizeBytes.coerceAtLeast(0)
            onProgress(DownloadProgress(doneBefore, total, assets.getOrNull(index + 1)?.name, index + 1, assets.size))
        }

        DownloadResult(downloaded, skipped)
    }

    /**
     * REPLACE_WITH_LATEST cleanup: deletes every tag folder of [repo] except [keepTag]'s and those of
     * the tags [protectedTags] returns (jobs still queued or running). [protectedTags] is called while
     * holding the folder lock, so no job can create a folder between the snapshot and the delete.
     * Only direct children of `<forge>/<owner>__<name>/` are touched. Returns the deleted folder names.
     */
    suspend fun removeOtherTagFolders(
        repo: TrackedRepo,
        keepTag: String,
        protectedTags: suspend () -> Set<String>,
    ): List<String> = withContext(Dispatchers.IO) {
        val root = requireRoot()
        folderLock.withLock {
            val repoDir = root.findFile(forgeFolderName(repo.source))?.takeIf { it.isDirectory }
                ?.findFile(repoFolderName(repo.owner, repo.name))?.takeIf { it.isDirectory }
                ?: return@withLock emptyList<String>()
            val folders = repoDir.listFiles().filter { it.isDirectory }
            val names = tagFoldersToDelete(folders.mapNotNull { it.name }, keepTag, protectedTags()).toSet()
            folders.filter { it.name in names }.mapNotNull { dir ->
                dir.name.takeIf { runCatching { dir.delete() }.getOrDefault(false) }
            }
        }
    }

    /** What is on disk for [repo]: tag folder to (file name to size). Partial ".part" files are left out. */
    suspend fun downloadedFiles(repo: TrackedRepo): DownloadedFiles = withContext(Dispatchers.IO) {
        val uri = settingsStore.settings.first().downloadFolderUri ?: return@withContext DownloadedFiles.EMPTY
        val root = openRoot(uri) ?: return@withContext DownloadedFiles.EMPTY
        val repoDir = root.findFile(forgeFolderName(repo.source))?.takeIf { it.isDirectory }
            ?.findFile(repoFolderName(repo.owner, repo.name))?.takeIf { it.isDirectory }
            ?: return@withContext DownloadedFiles.EMPTY
        val map = repoDir.listFiles().filter { it.isDirectory }.mapNotNull { dir ->
            val name = dir.name ?: return@mapNotNull null
            name to dir.listFiles()
                .filter { it.isFile }
                .mapNotNull { f -> f.name?.takeUnless { n -> n.endsWith(PART_SUFFIX) }?.let { it to f.length() } }
                .toMap()
        }.toMap()
        DownloadedFiles(map)
    }

    // region internals

    private suspend fun requireRoot(): DocumentFile {
        val uri = settingsStore.settings.first().downloadFolderUri ?: throw DownloadException(NO_FOLDER_MESSAGE)
        return openRoot(uri) ?: throw DownloadException(ACCESS_LOST_MESSAGE)
    }

    /** The tree root, or null when the app no longer holds read and write access to it. */
    private fun openRoot(folderUri: String): DocumentFile? {
        val held = context.contentResolver.persistedUriPermissions.any {
            it.uri.toString() == folderUri && it.isReadPermission && it.isWritePermission
        }
        if (!held) return null
        val root = runCatching { DocumentFile.fromTreeUri(context, folderUri.toUri()) }.getOrNull() ?: return null
        return root.takeIf { runCatching { it.exists() && it.canWrite() }.getOrDefault(false) }
    }

    private fun DocumentFile.findOrCreateDir(name: String): DocumentFile {
        findFile(name)?.let { found ->
            if (found.isDirectory) return found
            throw DownloadException("A file named \"$name\" is in the way in the download folder.")
        }
        return createDirectory(name) ?: throw IOException("Could not create folder \"$name\".")
    }

    private suspend fun downloadOne(
        dir: DocumentFile,
        finalName: String,
        existing: DocumentFile?,
        asset: Asset,
        onBytes: suspend (Long) -> Unit,
    ) {
        val tempName = partFileName(finalName)
        dir.findFile(tempName)?.delete()
        val temp = dir.createFile(MIME_BINARY, tempName) ?: throw IOException("Could not create \"$tempName\".")

        if (!supportsRename(temp.uri)) {
            // The provider cannot rename: write the final file directly and delete it if anything fails.
            // Fallback trade-off: an existing copy (wrong or unknown size) is deleted before the new
            // download finishes, so a failed download leaves no file at all for this asset.
            temp.delete()
            existing?.delete()
            val target = dir.createFile(MIME_BINARY, finalName) ?: throw IOException("Could not create \"$finalName\".")
            writeOrDelete(target, asset, onBytes)
            return
        }

        writeOrDelete(temp, asset, onBytes)
        // Only now remove an older, different-size copy, then give the complete file its final name.
        (existing ?: dir.findFile(finalName))?.delete()
        val renamed = runCatching { temp.renameTo(finalName) }.getOrDefault(false)
        if (!renamed) {
            temp.delete()
            throw IOException("Could not rename \"$tempName\" to \"$finalName\".")
        }
        // Some providers adjust or de-duplicate names on rename. A file under another name would never
        // match the skip check or the "Downloaded" mark, and every retry would add a copy.
        val actual = temp.name
        if (actual != finalName) {
            temp.delete()
            throw DownloadException("The storage provider renamed \"$finalName\" to \"$actual\". Choose a different download folder.")
        }
    }

    private suspend fun writeOrDelete(target: DocumentFile, asset: Asset, onBytes: suspend (Long) -> Unit) {
        try {
            fetchInto(target.uri, asset, onBytes)
        } catch (t: Throwable) {
            withContext(NonCancellable) { runCatching { target.delete() } }
            throw t
        }
    }

    private suspend fun fetchInto(target: Uri, asset: Asset, onBytes: suspend (Long) -> Unit) {
        val request = Request.Builder().url(asset.downloadUrl).header("Accept", "application/octet-stream").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val code = response.code
                val message = "Download of ${asset.name} failed (HTTP $code)."
                if (code >= 500 || code == 429 || code == 408) throw RetryableHttpException(code, message)
                throw DownloadException(message)
            }
            val body = response.body ?: throw IOException("Empty response for ${asset.name}.")
            val out = context.contentResolver.openOutputStream(target, "w")
                ?: throw IOException("Could not open \"${asset.name}\" for writing.")
            var written = 0L
            var lastReport = 0L
            out.use { sink ->
                body.byteStream().use { source ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                            lastReport = now
                            onBytes(written)
                        }
                    }
                }
            }
            if (asset.sizeBytes > 0 && written != asset.sizeBytes) {
                throw IOException("Download of ${asset.name} was incomplete ($written of ${asset.sizeBytes} bytes).")
            }
            onBytes(written)
        }
    }

    private fun supportsRename(uri: Uri): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)
            ?.use { c -> c.moveToFirst() && (c.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0 }
            ?: false
    }.getOrDefault(false)

    // endregion

    private companion object {
        const val MIME_BINARY = "application/octet-stream"
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_INTERVAL_MS = 250L
    }
}
