# VixHub

VixHub is an Android AI development workspace built around local projects, configurable model providers, and isolated project agent teams.

## Current implementation

- Android application ID: `com.vixhub.ms`
- Kotlin + Jetpack Compose
- Local project workspaces with a file browser and editor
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
- Project-scoped long-term agent memory with bounded entries and credential redaction
- Boss can return structured long-term decisions/findings; the parser validates types, limits sizes and removes the metadata block from the visible answer
- Per-project GitHub repository and branch linking
- GitHub repository tree browsing and safe text-file sync
- Reviewed multi-file GitHub commits created as one Git Data commit and one branch update
- Remote SHA preflight, fast-forward protection, executable-bit preservation and rejection of symlinks/special Git objects
- Sensitive and signing-related paths are excluded from AI proposals, local batch apply, repository sync and GitHub commits
- Restricted local read-only terminal with per-command confirmation, bounded runtime/output and project-path checks
- Coder can propose structured terminal commands; unsupported or unsafe commands are discarded and each proposal requires a separate user confirmation
- Vix Cloud API adapter without embedded server credentials

## Verification status

Implemented in source does not mean verified on a physical Android device.

- JVM unit tests cover diff handling, workspace path safety, credential redaction, batch apply/rollback, terminal command policy, structured agent-memory parsing and streaming event decoding for all three provider families.
- Latest source changes compile and pass the test-only CI workflow; foreground execution and notification behavior still need physical-device verification.
- The test-only GitHub Actions workflow runs `gradle --no-daemon testDebugUnitTest lintDebug`; it does not package an APK.
- GitHub sync/atomic commit flows, provider requests, terminal execution and long-running agent behavior still require real-device and account-backed verification, including branch-protection and concurrent-update cases.
- Android runtime behavior and UI navigation have not yet been fully verified on-device.
- Completed task results and pending proposals are still held in process state rather than a durable task-history store; a process death after completion can lose that final screen state.

## Build status

APK packaging and publishing are intentionally paused while core functionality is being implemented and verified. Do not build or publish an APK until the planned feature set is complete and the user explicitly authorizes it.

The Android workflow remains in the repository, but its build job is hard-disabled with a job-level condition. Keep it that way until implementation and verification are complete and explicit authorization is given.

## Build requirements

- JDK 17
- Android SDK 35
- Gradle 8.9

When APK builds are explicitly re-enabled, the debug APK output path is:

`app/build/outputs/apk/debug/app-debug.apk`

## Security

- Never commit API keys, access tokens, signing keys, keystore files or passwords.
- Provider credentials are stored with Android Keystore-backed encryption.
- Agent-generated paths are restricted to relative project paths and checked again by the local file store.
- Proposed edits are not applied automatically.
- Terminal commands are restricted to read-only operations and require user confirmation.

## Remaining roadmap

1. Model-list pagination, capability checks and live API compatibility verification against real provider accounts.
2. Persisted task history/results, review-cycle checkpoints and live notification progress updates.
3. Complete and verify local, Vix Cloud and self-hosted execution backends.
4. Richer diff context, rename/delete support and reviewed pull-request workflows.
5. Agent custom image import and expanded appearance/personality controls.
6. Real-device verification of navigation, providers, GitHub, terminal and background behavior.
7. Broader automated tests, security review and only then APK publishing.
