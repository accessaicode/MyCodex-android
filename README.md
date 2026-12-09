# MyCodex Android

Android remote client for MyCodex. It connects to a paired MyCodex Windows host through the MyCodex Relay service.

This repository contains only the Android client. A compatible MyCodex Windows host and Relay deployment are required for end-to-end operation.

| Repository | Description |
|---|---|
| [MyCodex](https://github.com/jintonglu6688/MyCodex) | Windows desktop client and remote host |
| [MyCodex-relay](https://github.com/jintonglu6688/MyCodex-relay) | Relay service for mobile remote connections |
| [MyCodex-auth-host](https://github.com/jintonglu6688/MyCodex-auth-host) | Authentication backend used by the Windows client |
| [MyCodex-android](https://github.com/jintonglu6688/MyCodex-android) | Android remote client (this repository) |

## Current status

The client currently implements:

- Secure device pairing from a `mycodex://pair?...` URI, including short-code confirmation
- Android Keystore-backed device identity and persisted Windows device bindings
- Relay certificate pinning, signed challenge/proof authentication, and short-lived WebSocket tickets
- An end-to-end encrypted mobile-to-Windows channel over Relay
- Multiple paired-device management, selection, deletion, and connection testing
- Coding workspace and session browsing
- Remote chat, message refresh, generation stop, and foreground completion monitoring
- Session creation, rename, archive, delete, fork, derive, rollback, and context compaction
- Per-conversation statistics and goal management in Coding and Office, available through screen-reader actions and long-press menus
- Plugin and skill references as chat input attachments
- Per-session model, reasoning, approval, and plan-mode settings
- Office sessions and chat through the same remote protocol with a reduced feature set
- Remote approval, plan-execution confirmation, and tool-input dialogs
- Optional background request and completion notifications with session navigation and configurable scope
- A native accessible send text button and a persistent Enter-to-send setting, enabled by default
- Remote Windows defaults, custom permissions, command prefixes, and Codex advanced settings
- User Center with official account usage and the active third-party provider's configured quota
- Accessibility-focused navigation, custom screen-reader actions, and focus restoration
- System-following and explicit light/dark Material 3 themes across Compose, native views, and system bars

The following areas are still placeholders:

- Diagnostics

The ongoing connection notification opens the app. Request and completion notifications open their originating session and contain only fixed status text. Background reception uses the existing encrypted Relay connection and a foreground service; it requires the app to remain running and does not bypass Android force-stop.

Session statistics, goal management, and third-party quota require a Windows host that supports the corresponding remote commands. Setup, module responsibilities, and verification scenarios are documented in [the notification and remote-session guide](docs/notifications-and-session-insights.md).

## Platform requirements

- The app has `minSdk 26` and `targetSdk 36`.
- Secure pairing and remote control support Android 8.0 / API 26 or newer. Android 12+ keeps agreement keys directly in Android Keystore; Android 8–11 encrypts agreement keys with an Android Keystore AES-GCM key.
- Building requires JDK 17 and Android SDK 36.
- Runtime use requires a compatible Windows host capable of generating a MyCodex pairing URI and a reachable Relay service.

Pairing is currently performed by pasting or importing the complete pairing URI. Camera-based QR scanning is not implemented in this repository.

## Architecture

The project is a single Android application module using Jetpack Compose, Kotlin coroutines, OkHttp, `org.json`, Android Keystore, and SharedPreferences.

```text
Compose UI
  -> feature controllers and page coroutines
  -> CodingRemoteRepository / WindowsSettingsRepository / UserCenterRepository
  -> RelayDeviceConnectionManager
  -> authenticated secure WebSocket
  -> MyCodex Relay
  -> MyCodex Windows host
```

Main source packages:

- `com.mycodex.mobile`: application entry point, app shell, navigation, and shared accessible native controls
- `com.mycodex.mobile.devices`: pairing, device identity, device bindings, and device management
- `com.mycodex.mobile.relay`: Relay authentication, WebSocket lifecycle, request/response routing, events, and foreground monitoring
- `com.mycodex.mobile.notifications`: notification preferences, event filtering, deduplication, standard notification content, and notification-channel settings
- `com.mycodex.mobile.security`: protocol transcripts and cryptographic primitives
- `com.mycodex.mobile.coding`: Coding and Office models, repositories, controllers, screens, attachments, and remote interaction dialogs
- `com.mycodex.mobile.settings`: remote Windows settings models, repository, controller, and screens
- `com.mycodex.mobile.account`: User Center repository, official account usage, and third-party quota parsing and display
- `com.mycodex.mobile.ui.theme`: Material 3 color and theme definitions

Navigation is intentionally implemented as a small app-level state machine rather than with Navigation Compose. Coding and Office share the same repository and UI flow; their wire command prefixes and supported operations differ through `CodingRemoteMode`.

Background notification flow: `RemoteTaskForegroundService` observes connection state through `RemoteConnectionMonitor`, consumes Relay events, and delegates presentation to `BackgroundNotifications`. `BackgroundNotificationModels` decides event eligibility and fixed labels; notification intents enter through `MainActivity` and navigate in `MyCodexApp`. A healthy connection does not run an additional periodic reconnect check, and conversation history refresh pauses while the chat page is in the background.

`ComposerPreferences` stores the shared Enter-to-send setting. `CodingComposer` uses the native text button `NativeAccessibleButton` from `AccessibleNativeControls`. Its visible text and accessible name are both “发送”, changing to “发送中” while disabled during submission. The button keeps a minimum height of 56dp and sizes its width to the text. `ComposerAccessibilityDeviceTest` covers accessibility text search and clicking; `CodingComposerTest` covers text, accessible names, and disabled state.

## Security model

User Center sends `host.account.get` with `includeProviderUsage: true` through the existing secure channel. Windows queries the current saved provider using its existing authentication backend and returns an optional `providerUsage` block. [ProviderUsage.kt](app/src/main/java/com/mycodex/mobile/account/ProviderUsage.kt) validates bounded fields and preserves decimal precision; [UserCenter.kt](app/src/main/java/com/mycodex/mobile/account/UserCenter.kt) displays quota, configuration failures, and the refresh action. Opening the page or explicitly refreshing queries the host; focus changes do not. Provider credentials and query scripts remain on the computer. Older Windows hosts prompt the user to update. [ProviderUsageTest](app/src/test/java/com/mycodex/mobile/account/ProviderUsageTest.kt) covers the protocol and display behavior.

[SessionInsights.kt](app/src/main/java/com/mycodex/mobile/coding/SessionInsights.kt) owns bounded statistics/goal parsing, budget conversion, and the mode-specific encrypted commands. [SessionInsightsDialog.kt](app/src/main/java/com/mycodex/mobile/coding/SessionInsightsDialog.kt) presents statistics and view/set/replace/clear goal actions. [CodingScreens.kt](app/src/main/java/com/mycodex/mobile/coding/CodingScreens.kt) exposes both entries on each native conversation row's screen-reader action menu and visible long-press menu. A successful start opens that conversation; closing restores the original row. Ambiguous writes can be checked using the same operation ID. Focus changes never send commands. [SessionInsightsAccessibilityTest](app/src/androidTest/java/com/mycodex/mobile/coding/SessionInsightsAccessibilityTest.kt) exercises both modes on a device.

[GoalNotificationModels.kt](app/src/main/java/com/mycodex/mobile/notifications/GoalNotificationModels.kt) supplies fixed terminal goal labels and filters intermediate completion events from background notifications. [BackgroundNotifications.kt](app/src/main/java/com/mycodex/mobile/notifications/BackgroundNotifications.kt) persists watched goals and notification identities per host; [RemoteTaskForegroundService.kt](app/src/main/java/com/mycodex/mobile/relay/RemoteTaskForegroundService.kt) retrieves goal snapshots after reconnection. Turning off background reception leaves the existing chat-task message monitoring and vibration active. Approval and question notifications retain existing behavior. No goal text is included in notifications. Account quota remains in User Center.

The pairing URI is treated as a short-lived trust handoff. The client validates its exact schema, expiry, Relay signing-key fingerprint, HTTPS endpoint, and Windows host signature before submitting a pairing claim.

The Android device keeps separate P-256 signing and key-agreement private keys in Android Keystore. After pairing:

1. The client verifies the signed and encrypted Windows approval before saving a binding.
2. Relay authentication uses a signed challenge/proof exchange to obtain a short-lived WebSocket ticket.
3. The WebSocket performs an additional signed ephemeral ECDH handshake with the paired Windows host.
4. Business messages use per-direction AES-GCM keys, nonce prefixes, and strictly increasing sequence numbers.

Relay tickets, pairing claim tokens, session keys, and conversation contents are not persisted. SharedPreferences store device binding metadata and message scroll anchors; Windows remains the source of truth for workspaces, sessions, messages, and host settings.

## Accessibility

Accessibility behavior is part of the application structure, not a later styling pass. The app uses native Android views where Compose accessibility focus restoration is unreliable, exposes secondary row operations as custom accessibility actions, preserves focus targets across child screens, and keeps destructive actions behind the same confirmation flows used by the visible UI.

The staged UI theme and accessibility specification is documented in [`docs/ui-theme-accessibility-spec.md`](docs/ui-theme-accessibility-spec.md).

The reviewed implementation plan for UI phases 0 and 1 is documented in [`docs/ui-theme-phase-0-1-implementation-plan.md`](docs/ui-theme-phase-0-1-implementation-plan.md).

The reviewed implementation plan for UI phase 2 is documented in [`docs/ui-theme-phase-2-implementation-plan.md`](docs/ui-theme-phase-2-implementation-plan.md).

The completed implementation and validation record for UI phase 3 is documented in [`docs/ui-theme-phase-3-implementation-plan.md`](docs/ui-theme-phase-3-implementation-plan.md).

The completed implementation and core validation record for UI phase 4 is documented in [`docs/ui-theme-phase-4-implementation-plan.md`](docs/ui-theme-phase-4-implementation-plan.md).

The completed implementation and core validation record for UI phase 5 is documented in [`docs/ui-theme-phase-5-implementation-plan.md`](docs/ui-theme-phase-5-implementation-plan.md).

## Build

From PowerShell:

```powershell
.\gradlew.bat assembleDebug
```

Build the unsigned release APK:

```powershell
.\gradlew.bat assembleRelease
```

Without signing configuration the release APK is unsigned. To sign it, create `app/signing/release-signing.properties` (the `app/signing/` directory is ignored by Git):

```properties
storeFile=signing/release.jks
storePassword=<store password>
keyAlias=<key alias>
keyPassword=<key password>
```

`storeFile` is resolved relative to the `app` module. Keep the keystore and its passwords out of the repository.

## Tests

Run JVM unit tests:

```powershell
.\gradlew.bat testDebugUnitTest
```

Compile the instrumentation-test APK:

```powershell
.\gradlew.bat assembleDebugAndroidTest
```

Run instrumentation tests on a connected emulator or device:

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

The JVM suite covers protocol parsing, cryptography, pairing, Relay authentication and secure channels, repositories, controllers, persistence helpers, message behavior, settings, and source-level accessibility contracts. Instrumentation tests cover selected Compose behavior, navigation, pairing accessibility, Keystore identity, and the secure Relay channel.

## License

MyCodex Android is released under the [MIT License](LICENSE). Dependencies are used under their own licenses.

## Security

Please do not report vulnerabilities in public issues. See [SECURITY.md](SECURITY.md).
