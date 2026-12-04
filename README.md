# gh-release-sync

An Android app that tracks GitHub releases and downloads their files as raw data. It works like [Obtainium](https://github.com/ImranR98/Obtainium), but for any release asset (firmware, datasets, binaries, archives), not APKs.

## Features (planned)

- Search GitHub and track repositories
- Add a repository by GitHub URL (`https://github.com/owner/name`, including release and tree links, or `git@github.com:owner/name.git`) or by full name (`owner/name`, or `owner\name`)
- Share a GitHub link from another app (browser, chat) into gh-release-sync to look it up
- Browse releases and download any asset directly
- Per-repo filename filter (regex); every matching asset downloads
- Per-repo choice: keep old versions or replace with the latest
- Background checks for new releases, with notifications and optional auto-download
- Files saved to a folder you pick, one subfolder per repo
- Sign in with GitHub device login
- Built so more sources (GitLab, Codeberg) can be added later

## Building

Requirements: Android Studio (or the Android SDK) and JDK 17.

1. Create a GitHub OAuth app at <https://github.com/settings/developers> and turn on **Enable Device Flow**. The callback URL is unused; any URL works.
2. Put its client ID in `gradle.properties` (`githubClientId=...`). The client ID is public, so it is safe to commit.
3. Build: `./gradlew assembleDebug`

## Installing

Every commit to `main` publishes a signed APK as a GitHub release (`v0.1.N`). The easiest way to install and stay updated is [Obtainium](https://github.com/ImranR98/Obtainium): add `https://github.com/Mclarkelauer/gh-release-sync` as an app. You can also download the APK from the [Releases](https://github.com/Mclarkelauer/gh-release-sync/releases) page.

## Releases

`.github/workflows/release.yml` runs on every push to `main`. It builds a release APK, signs it, verifies the signature, and publishes it as release `v0.1.<run number>`. It needs these repository settings:

| Name | Kind | Purpose |
| --- | --- | --- |
| `RELEASE_KEYSTORE_BASE64` | Secret | Base64 of the release keystore (`.jks`) |
| `RELEASE_KEYSTORE_PASSWORD` | Secret | Keystore password |
| `RELEASE_KEY_ALIAS` | Secret | Key alias |
| `RELEASE_KEY_PASSWORD` | Secret | Key password |
| `GH_OAUTH_CLIENT_ID` | Variable | OAuth app client ID for device sign-in (optional; sign-in is disabled without it) |

If any secret is missing, the workflow fails instead of publishing an unsigned build. Every release must be signed with the same key, or installed copies can't update.

## Architecture

Kotlin, Jetpack Compose, Hilt, Room, WorkManager, Retrofit + OkHttp, kotlinx.serialization, DataStore, Storage Access Framework.

```
app/src/main/java/io/github/mclarkelauer/ghreleasesync/
  auth/        GitHub device-flow sign-in
  data/
    source/    ReleaseSource interface (one per forge)
    remote/    GitHub API client and GitHubSource
    local/     Room database for tracked repos
    repository/RepoRepository: the one entry point for UI and workers
  domain/      Models (TrackedRepo, Release, Asset)
  download/    Asset downloads to the chosen folder
  sync/        Background release checks
  settings/    DataStore settings
  ui/          Compose screens, one package per feature
  di/          Hilt modules
```

## License

[GPL-3.0](LICENSE)
