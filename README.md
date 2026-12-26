# VixHub

VixHub is an Android AI development workspace built around local projects, configurable model providers, and isolated project agent teams.

## Current implementation

- Android application ID: `com.vixhub.ms`
- Kotlin + Jetpack Compose
- Local project workspaces with a file browser and editor
- Encrypted API credentials using Android Keystore
- OpenAI-compatible, Anthropic Messages and Google Gemini request adapters
- Per-project agent teams with Boss, Designer, Coder, Tester and custom specialists
- Per-agent provider, model ID, endpoint, instructions and encrypted API key
- Independent agent run state per project; stopping one project does not stop another
- Agents receive a bounded, credential-redacted snapshot of local project files\n- Coder can return structured file proposals; each file can be reviewed and selected before writing
- In-flight AI network requests are cancelled when a run is stopped
- Per-project GitHub repository and branch linking\n- GitHub repository tree browsing, safe text-file sync and reviewed file commits with remote revision conflict checks
- Restricted local read-only terminal with per-command confirmation, bounded runtime/output and project-path checks
- Coder can propose structured terminal commands; unsupported or unsafe commands are discarded and each proposal requires a separate user confirmation\n- Vix Cloud API adapter without embedded server credentials

## Build status

APK builds and publishing are intentionally paused while core functionality is being implemented. Do not publish an APK until the planned feature set is complete and verified.

The Android workflow is retained but currently disabled. Re-enable it only after implementation and verification are complete.

## Build requirements

- JDK 17
- Android SDK 35
- Gradle 8.9

When builds are re-enabled, the debug APK output path is:

`app/build/outputs/apk/debug/app-debug.apk`

## Security

- Never commit API keys, access tokens, signing keys, keystore files or passwords.
- Provider credentials are stored with Android Keystore-backed encryption.
- Agent-generated paths are restricted to relative project paths and checked again by the local file store.
- Proposed edits are not applied automatically.

## Remaining roadmap

1. GitHub repository connection, branch browsing, sync and reviewed commits.
2. Expand safe terminal capabilities only after security review; current version is read-only.
3. Expand diff review with richer context, rename detection and multi-file transactional commits.
4. Streaming model responses and improved provider/model discovery.
5. Durable background task lifecycle and notifications.
6. Local, Vix Cloud and self-hosted execution backends.
7. Agent appearance/personality editor.
8. Automated tests, security review and only then APK publishing.
