# gh-release-sync

An Android app that tracks GitHub releases and downloads their files as raw data. It works like [Obtainium](https://github.com/ImranR98/Obtainium), but for any release asset (firmware, datasets, binaries, archives), not APKs.

## Features (planned)

- Search GitHub and track repositories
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
