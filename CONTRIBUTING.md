# Contributing to HQ for Android

Thanks for helping. HQ for Android is the Android port of the [HQ iOS app](https://github.com/mrcharlesiv/hermes-hq-app)
for Hermes Agent. The iOS app is the reference: a change should make Android behave like iOS, or fix an Android bug.

## Ground rules

- **No personal information, ever.** Use invented data and `example.com` in code, tests, fixtures and screenshots. No real
  names, emails, phone numbers, hostnames, IP addresses, tokens or screenshots of real accounts.
- **No new gateway APIs.** Use only the endpoints and JSON-RPC methods the iOS app uses. Send every RPC through
  `GatewayConnection.call` so session-authority gateways keep working (`net/AuthorityWire.kt`).
- **Keep it scoped.** One feature or fix per PR, matching the existing architecture, naming and the iPhone-style kit
  (`ui/kit/HQKit.kt`, `HQMenu.kt`, `SettingsKit`).
- **Secrets stay secret.** Never log, print or show keys, tokens or passwords in full.
- **Demo mode.** If you add a screen that reads from the gateway, make the built-in demo gateway (`demo/`) answer it with
  invented data so it can be tried without a gateway.

## Build and test

Requirements: JDK 17 and the Android SDK (`ANDROID_HOME`).

```bash
./gradlew assembleDirectDebug testDirectDebugUnitTest testPlayDebugUnitTest
```

- Robolectric tests use `@Config(sdk = [35])`.
- Add focused tests for new logic; the full suite must pass for both flavors (`direct` and `play`).
- Add one line under `## [Unreleased]` in `CHANGELOG.md` describing the user-visible change.
- Don't change `hqVersionName` or signing config; maintainers handle releases.

## Pull requests

Describe what changed, which iOS screen or behaviour it matches (file paths in the iOS repo help), and what you tested.
By contributing you agree your work is licensed under the GPLv3, like the rest of the project.
