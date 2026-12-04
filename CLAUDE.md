# Working on gh-release-sync

Android app in Kotlin. See README.md for architecture.

## Rules for contributors (human or agent)

- One feature branch per milestone: `feat/<short-name>`. Never commit directly to `main`.
- Open a pull request into `main`. CI (`.github/workflows/build.yml`) must pass before merge: it runs `assembleDebug lintDebug testDebugUnitTest`.
- Stay inside your feature's packages. Shared files (`di/AppModule.kt`, `ui/nav/AppNavGraph.kt`, `data/repository/RepoRepository.kt`, `domain/model/Models.kt`, `gradle/libs.versions.toml`) may be changed only with small, additive edits, and the PR description must call them out.
- Screens: one package under `ui/<feature>`, a `@HiltViewModel` per screen, state exposed as `StateFlow`, collected with `collectAsStateWithLifecycle`.
- UI and workers reach data only through `RepoRepository`, `SettingsStore`, `DeviceFlowAuth`, and the downloader. Never call `GitHubApi` from UI code.
- Anything forge-specific stays behind `ReleaseSource`.
- Add unit tests for pure logic (filters, tag comparison, file naming) under `app/src/test`.
- No secrets in the repo. The GitHub OAuth client ID in `gradle.properties` is public and fine.
- Squash-merge PRs with a conventional title: `feat: ...`, `fix: ...`, `chore: ...`.
