# MyCodex Android

Android 2.0 connects to Windows 9.0 through the official MyCodex Cloud and Relay services. Mobile access requires a MyCodex membership. The hosted Cloud and Relay services are maintained separately from this open-source client. Register once on the computer with a verified email address or mainland China mobile number, then sign in with your password on both devices. Open the work navigation drawer and choose My Computers on Android, select the computer, and accept the invitation on the other device. Either device can invite. The eight-character device identifiers help distinguish devices with the same name. Once paired, the phone can use every Windows, WSL or SSH target that the computer shares. Each target has an **Allow remote control of this target** setting, enabled by default.

| Repository | Description |
|---|---|
| [MyCodex](https://github.com/accessaicode/MyCodex) | Windows desktop client and remote host |
| [MyCodex-auth-host](https://github.com/accessaicode/MyCodex-auth-host) | Authentication backend used by the Windows client |
| [MyCodex-android](https://github.com/accessaicode/MyCodex-android) | Android remote client (this repository) |

## Current status

The client currently implements:

- Email or phone and password sign-in, computer discovery, and one approval per phone–computer pair
- Android Keystore-backed device identity and persisted Windows device bindings
- Pinned target identity keys and short-lived, single-use WebSocket tickets issued by Cloud
- An end-to-end encrypted mobile-to-Windows channel over Relay
- Computer and target selection, connection checks, and pairing revocation
- Coding workspace and session browsing
- Remote chat, message refresh, generation stop, and foreground completion monitoring
- Session creation, rename, archive, delete, fork, derive, rollback, and context compaction
- Plugin and skill references as chat input attachments
- Per-session model, reasoning, approval, and plan-mode settings
- Office sessions and chat through the same remote protocol with a reduced feature set
- Remote approval, plan-execution confirmation, and tool-input dialogs
- Remote Windows defaults, custom permissions, command prefixes, and Codex advanced settings
- Accessibility-focused navigation, custom screen-reader actions, and focus restoration
- System-following and explicit light/dark Material 3 themes across Compose, native views, and system bars

Coding and Office share a target picker in the title bar. Select a paired target to return to its workspace. The drawer contains computers, task reminders, target settings, model usage and recent sessions. Profile groups account security, phone preferences, updates and diagnostic sharing. Opening a task notification checks the target grant before entering the conversation.

### Task notifications

After the first successful connection, allow notifications to receive completion and interaction reminders. Phone settings shows the app permission and separate sound settings for tasks and background connection status. The test notification checks local delivery and sound.

While the app is open or monitoring a running task, one Cloud subscription covers all approved computers. The selected target also sends events directly over its existing connection. Background reception and text previews are on by default. Once signed in with notifications allowed, an ongoing notification shows connection status and offers a stop action. With the default channels, MyCodex plays its task and request sounds through Android's notification volume even in the background or with the screen locked. Connection status uses a separate short tone. Android handles custom channel sounds and vibration. Repeated refreshes and late previews do not alert again. Phone settings lets you turn off either option independently. Both choices survive sign-out and app restarts. Deep sleep, network restrictions and force-stop can delay delivery. Reopen Task reminders to check history.

## Platform requirements

- The app has `minSdk 26` and `targetSdk 36`.
- Secure pairing and remote control support Android 8.0 / API 26 or newer. Android 12+ keeps agreement keys directly in Android Keystore; Android 8–11 encrypts agreement keys with an Android Keystore AES-GCM key.
- Building requires JDK 17 and Android SDK 36.
- Keep MyCodex open and signed in on the Windows computer. Selecting a shared target on Android asks the computer to open it when needed. Either device can revoke the phone–computer pairing.

## Architecture

The project is a single Android application module using Jetpack Compose, Kotlin coroutines, OkHttp, `org.json`, Android Keystore, and SharedPreferences.

```text
Compose UI
  -> feature controllers and page coroutines
  -> CodingRemoteRepository / WindowsSettingsRepository
  -> RelayDeviceConnectionManager
  -> authenticated secure WebSocket
  -> MyCodex Relay
  -> MyCodex Windows host
```

Main source packages:

- `com.mycodex.mobile`: application entry point, app shell, navigation, and shared accessible native controls
- `com.mycodex.mobile.cloud`: account sign-in, target directory, ticket requests and task notices
- `com.mycodex.mobile.devices`: device identity, saved targets and connection selection
- `com.mycodex.mobile.relay`: ticket-authenticated WebSocket lifecycle, request/response routing, events, and foreground monitoring
- `com.mycodex.mobile.security`: protocol transcripts and cryptographic primitives
- `com.mycodex.mobile.coding`: Coding and Office models, repositories, controllers, screens, attachments, and remote interaction dialogs
- `com.mycodex.mobile.settings`: remote Windows settings models, repository, controller, and screens
- `com.mycodex.mobile.ui.theme`: Material 3 color and theme definitions

Navigation is intentionally implemented as a small app-level state machine rather than with Navigation Compose. Coding and Office share the same repository and UI flow; their wire command prefixes and supported operations differ through `CodingRemoteMode`.

## Security model

The phone registers its signing and agreement public keys with Cloud. Accepting an invitation authorizes that phone to use the computer's shared targets. A phone with an older per-target grant keeps access to its previously approved targets while an invitation for computer-wide access is pending. My Computers shows which access will be removed when cancelling or declining that invitation.

When a target is selected, the phone checks and pins its identity. Cloud checks the effective grant and issues a single-use ticket. The phone opens the official WSS endpoint and performs a signed ephemeral ECDH handshake with the target. Each direction uses its own AES-GCM key and nonce prefix with strictly increasing sequence numbers. Windows stores the workspaces, sessions and task state.

## Accessibility

Accessibility behavior is part of the application structure, not a later styling pass. The app uses native Android views where Compose accessibility focus restoration is unreliable, exposes secondary row operations as custom accessibility actions, preserves focus targets across child screens, and keeps destructive actions behind the same confirmation flows used by the visible UI.

See the [theme and accessibility guidelines](docs/ui-theme-accessibility-spec.md).

## Build

From PowerShell:

```powershell
.\gradlew.bat assembleDebug
```

Keep both values in `version.properties` for local rebuilds. Change them only when the maintainer requests a new version.

For a local release build, supply your own keystore and a `release-signing.properties` file in `app/signing/` or `signing/`. The app directory takes precedence. Both directories are ignored by Git. Keep signing material out of source control.

```properties
storeFile=signing/release.jks
storePassword=<store password>
keyAlias=<key alias>
keyPassword=<key password>
```

Resolve `storeFile` relative to the directory containing the chosen `signing/` folder. Run `.\gradlew.bat assembleRelease`. A build signed with a different key cannot update the official app in place.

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

The JVM suite covers protocol parsing, cryptography, cloud invitations, target selection and v2 secure channels, repositories, controllers, persistence helpers, message behavior, settings, and source-level accessibility contracts. Instrumentation tests cover selected Compose behavior, navigation, target-picker accessibility, Keystore identity, and the secure Relay channel.

## License

MyCodex Android is released under the [MIT License](LICENSE). Dependencies are used under their own licenses.

## Security

Please do not report vulnerabilities in public issues. See [SECURITY.md](SECURITY.md).
