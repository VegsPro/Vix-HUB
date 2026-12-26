# VixHub

VixHub is an Android AI development workspace built around local projects, configurable model providers, and isolated project agent teams.

## Current implementation

- Android application ID: `com.vixhub.ms`
- Kotlin + Jetpack Compose
- Local project workspaces with a file browser, text/code editor, image preview and external document opening
- Unified local and Vix Cloud file browsing for text/code, images and documents (documents open through compatible Android apps)
- Password entry for protected Vix Cloud folders using the server's X-Folder-Key header and key query parameter
- Encrypted API credentials using Android Keystore
- OpenAI-compatible, Anthropic Messages and Google Gemini request adapters with SSE streaming responses
- Provider-specific model discovery for OpenAI-compatible, Anthropic and Gemini endpoints, with selectable model IDs in Settings
- Per-project agent teams with Boss, Designer, Coder, Tester and custom specialists
- Per-agent provider, model ID, endpoint, instructions and encrypted API key
- Per-project agent appearance editor with 15 built-in vector avatars and four restrained accent colors
- Independent agent run state per project; stopping one project does not stop another
- Agents receive a bounded, credential-redacted snapshot of local project files
- Coder can return structured file proposals; each file can be reviewed and selected before writing
- In-flight AI network requests are cancelled when a run is stopped
- Agent tasks are queued through WorkManager with a network constraint and foreground notification
- Agent task cancellation is connected to WorkManager; the Agents screen observes queued/running work after process recreation
- Private local checkpoints preserve the Boss plan, completed specialist outputs, proposed file changes and command approvals
- WorkManager retries can resume from the last completed planning/specialist checkpoint; an interrupted review cycle restarts, and the in-flight model request may repeat
- Per-project durable task history survives app process restarts and stores bounded, redacted results, events and pending file/command proposals; previous proposals can be restored to the review workspace
- Project-scoped long-term agent memory with bounded entries and credential redaction
- Boss can return structured long-term decisions/findings; the parser validates types, limits sizes and removes the metadata block from the visible answer
- Per-project GitHub repository and branch linking
- GitHub repository tree browsing and safe text-file sync
- Reviewed multi-file GitHub commits created as one Git Data commit and one branch update
- Remote SHA preflight, fast-forward protection, executable-bit preservation and rejection of symlinks/special Git objects
- Sensitive and signing-related paths are excluded from AI proposals, local batch apply, repository sync and GitHub commits
- Restricted local read-only terminal with per-command confirmation, bounded runtime/output and project-path checks
- Coder can propose structured terminal commands; unsupported or unsafe commands are discarded and each proposal requires a separate user confirmation
- Vix Cloud storage API adapter without embedded server credentials; protected folder keys are supplied by the user and kept in memory for the active folder; this is not a remote code-execution backend

## Verification status

Implemented in source does not mean verified on a physical Android device.

- JVM unit tests cover diff handling, workspace path safety, credential redaction, batch apply/rollback, terminal command policy, structured agent-memory parsing and streaming event decoding for all three provider families.
- Latest source changes compile and pass the test-only CI workflow; foreground execution and notification behavior still need physical-device verification.
- The test workflow runs `gradle --no-daemon testDebugUnitTest lintDebug`; it does not package an APK.
- The latest test and lint run passed on commit `d80ce9cb65c2df2b8830068a63db66388ae83882`.
- GitHub sync/atomic commit flows, provider requests, terminal execution and long-running agent behavior still require real-device and account-backed verification, including branch-protection and concurrent-update cases.
- Android runtime behavior and UI navigation have not yet been fully verified on-device.
- Durable history is stored locally per project. Background retry can repeat the in-flight model request if the process dies before the next checkpoint.

## Build status

A debug APK build is enabled following the user's explicit authorization. The workflow builds on pushes to `main` and on manual dispatch, runs tests and lint first, verifies the APK signature, and uploads the debug APK as a GitHub Actions artifact. This is a debug-signed test build, not a Play Store release.

## Build requirements

- JDK 17
- Android SDK 35
- Gradle 8.9

The current source version is 0.4.0 (versionCode 4). The debug APK output path is:

`app/build/outputs/apk/debug/app-debug.apk`

## Security

- Never commit API keys, access tokens, signing keys, keystore files or passwords.
- Provider credentials are stored with Android Keystore-backed encryption.
- Agent-generated paths are restricted to relative project paths and checked again by the local file store.
- Proposed edits are not applied automatically.
- Terminal commands are restricted to read-only operations and require user confirmation.

## Remaining roadmap

1. Full local code execution/test sandbox with explicit permissions and process isolation; current terminal is read-only.
2. Vix Cloud and self-hosted code execution require a documented server API contract and deployment credentials. The current Vix Cloud client covers storage routes only.
3. Real-device verification of navigation, provider APIs, GitHub PAT permissions, terminal behavior, notifications and background recovery.
4. Richer diff context, rename/delete support and reviewed pull-request workflows.
5. Optional custom image import for agent avatars.
