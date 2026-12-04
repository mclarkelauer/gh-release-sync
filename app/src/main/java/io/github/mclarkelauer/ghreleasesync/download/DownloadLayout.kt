package io.github.mclarkelauer.ghreleasesync.download

import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import io.github.mclarkelauer.ghreleasesync.domain.model.VersionRetention

/*
 * Pure naming rules for the download folder. Layout under the chosen tree root:
 *
 *   <forge>/<owner>__<name>/<tag>/<asset file>      e.g. github/octocat__hello/v1.0/app.zip
 *
 * The forge folder keeps the same owner/name on two forges apart (and out of each other's retention).
 * Every segment is sanitized, so a hostile tag or asset name can never escape its folder.
 */

/** Longest segment we create. Leaves room for the ".part" suffix under the common 255-byte limit. */
internal const val MAX_SEGMENT_LENGTH = 120

/** Suffix of the temporary file an asset is streamed into before it gets its final name. */
internal const val PART_SUFFIX = ".part"

private const val FORBIDDEN_CHARS = "/\\:*?\"<>|"
private const val MAX_EXTENSION_LENGTH = 16

/**
 * Makes [raw] safe as one file or folder name: strips / \ : * ? " < > | and control characters,
 * trims leading and trailing dots and spaces, caps the length (keeping a short extension), and
 * returns [fallback] when nothing usable is left.
 */
internal fun sanitizeSegment(raw: String, fallback: String = "_"): String {
    val stripped = buildString(raw.length) {
        raw.forEach { c -> if (c !in FORBIDDEN_CHARS && !c.isISOControl()) append(c) }
    }
    val trimmed = stripped.trimSegment()
    val capped = if (trimmed.length <= MAX_SEGMENT_LENGTH) trimmed else capKeepingExtension(trimmed)
    return capped.ifEmpty { fallback }
}

private fun String.trimSegment(): String = trim { it == '.' || it.isWhitespace() }

private fun capKeepingExtension(name: String): String {
    val dot = name.lastIndexOf('.')
    val ext = if (dot > 0 && name.length - dot <= MAX_EXTENSION_LENGTH) name.substring(dot) else ""
    val base = name.substring(0, name.length - ext.length).safeTake(MAX_SEGMENT_LENGTH - ext.length)
    return (base.trimSegment() + ext).trimSegment()
}

/** take(n) that never splits a surrogate pair. */
private fun String.safeTake(n: Int): String {
    if (length <= n) return this
    val end = if (n > 0 && this[n - 1].isHighSurrogate()) n - 1 else n
    return substring(0, end)
}

/** Top-level folder for one forge, e.g. "github". */
internal fun forgeFolderName(source: SourceType): String = sanitizeSegment(source.name.lowercase(), "forge")

/** Folder for one repository inside its forge folder, e.g. "octocat__hello-world". */
internal fun repoFolderName(owner: String, name: String): String =
    sanitizeSegment("${sanitizeSegment(owner, "owner")}__${sanitizeSegment(name, "repo")}", "repo")

/** Folder for one release inside the repo folder. */
internal fun tagFolderName(tag: String): String = sanitizeSegment(tag, "untagged")

/** Final file name of an asset inside its tag folder. */
internal fun assetFileName(assetName: String): String = sanitizeSegment(assetName, "asset")

/** Temporary name an asset is written to before being renamed to [finalName]. */
internal fun partFileName(finalName: String): String = finalName + PART_SUFFIX

/** Relative path of an asset under the tree root, as segments. */
internal fun assetPath(source: SourceType, owner: String, name: String, tag: String, assetName: String): List<String> =
    listOf(forgeFolderName(source), repoFolderName(owner, name), tagFolderName(tag), assetFileName(assetName))

/**
 * Whether REPLACE_WITH_LATEST may clean up after a successful download of [jobTag]: only when the
 * repo uses that retention, [jobTag] is the repo's latest release ([latestTag]; null when the lookup
 * failed), and every asset of it matching the filter ([matchingNames]) is on disk ([onDiskNames]).
 */
internal fun shouldApplyRetention(
    retention: VersionRetention,
    jobTag: String,
    latestTag: String?,
    matchingNames: Set<String>,
    onDiskNames: Set<String>,
): Boolean =
    retention == VersionRetention.REPLACE_WITH_LATEST &&
        latestTag != null &&
        jobTag == latestTag &&
        matchingNames.isNotEmpty() &&
        onDiskNames.containsAll(matchingNames)

/**
 * Which child folders of a repo folder REPLACE_WITH_LATEST removes after [keepTag] finished:
 * every folder except [keepTag]'s and those of [protectedTags] (release tags of this repo's jobs
 * that are still queued or running). Hidden folders (leading dot) are never ours and are left alone.
 */
internal fun tagFoldersToDelete(
    existingFolders: Collection<String>,
    keepTag: String,
    protectedTags: Set<String> = emptySet(),
): List<String> {
    val keep = protectedTags.mapTo(HashSet()) { tagFolderName(it) } + tagFolderName(keepTag)
    return existingFolders.filter { it !in keep && it.isNotEmpty() && !it.startsWith('.') }
}

/**
 * Snapshot of what is on disk for one repo: tag folder name to (file name to size in bytes).
 * Built by [AssetDownloader.downloadedFiles].
 */
class DownloadedFiles(private val byTagFolder: Map<String, Map<String, Long>>) {

    /** True when [asset] of release [tag] exists with its final name and, when known, the expected size. */
    fun contains(tag: String, asset: Asset): Boolean {
        val size = byTagFolder[tagFolderName(tag)]?.get(assetFileName(asset.name)) ?: return false
        return asset.sizeBytes <= 0 || size == asset.sizeBytes
    }

    /** Asset names of [assets] that are already on disk for release [tag]. */
    fun downloadedNames(tag: String, assets: List<Asset>): Set<String> =
        assets.filter { contains(tag, it) }.mapTo(HashSet()) { it.name }

    companion object {
        val EMPTY = DownloadedFiles(emptyMap())
    }
}
