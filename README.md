# VixHub

VixHub is an Android AI development workspace built around local projects, pluggable model providers, and project-scoped agent teams.

## Current foundation (0.1.0)

- Android application ID: `com.vixhub.ms`
- Kotlin + Jetpack Compose
- Workspace shell, local project list, agent-team overview, AI chat and provider settings
- OpenAI-compatible chat-completions transport
- API key encryption using Android Keystore
- GitHub Actions builds debug and release APKs and uploads them as workflow artifacts

## Build

Requires JDK 17, Android SDK 35 and Gradle 8.9.

```bash
gradle assembleDebug
```

The generated APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## Security

Never commit API keys, access tokens, signing keys, keystore files, or passwords. Release signing will be configured through GitHub Actions secrets in a later step. The current release APK is unsigned.

## Roadmap

1. Bring back the Vix file manager and connect it to the Vix API without shipping embedded credentials.
2. Persistent project workspaces, file tree, editor and terminal.
3. Provider adapters for OpenAI, Anthropic, Gemini, DeepSeek, OpenRouter and Ollama.
4. Project-scoped multi-agent orchestration (Boss, Designer, Coder, Tester).
5. Tool permissions, autonomy levels, approvals and background task lifecycle.
6. Local, Vix Cloud and self-hosted execution backends.
7. Agent appearance and personality editor.
8. Tests, signed release pipeline and release publishing.
