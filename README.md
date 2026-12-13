# Hermes HQ for Android

A native Android client for Hermes Agent gateways, ported from the iOS app
([hermes-hq-app](https://github.com/mrcharlesiv/hermes-hq-app)). The iOS app is upstream; this repo follows it.
See [UPSTREAM.md](UPSTREAM.md) for the synced commit and the sync procedure.

Kotlin, Jetpack Compose (Material 3, dynamic color), OkHttp, kotlinx.serialization. minSdk 28, targetSdk 36.

## What works (milestone 1)

- **Sign in**: gateway address with a live probe, username and password, or Sign in with Nous (PKCE through a
  Custom Tab and a loopback listener). Several gateways can be saved and switched between. Credentials are
  encrypted with an Android Keystore key and kept out of backups.
- **Connection**: one JSON-RPC WebSocket per gateway, with ticket auth, a 15 s heartbeat, jittered reconnect,
  missed-event replay, and re-binding open chats after a reconnect. The socket pauses 25 s after the app is
  backgrounded, unless a turn is running.
- **Bots**: robot heads, previews, unread dots, pinned and hidden bots, and search. Tapping a bot opens its Bot Chat,
  or finds or creates one.
- **Chats**: every chat across bots, grouped by date with a 4 AM rollover, with search and server unread flags.
- **Chat**: history with tool steps folded in, Load Earlier, and streaming text and reasoning. Send, Stop, steer a
  running turn, a queue, and a status line. Markdown covers code blocks with Copy, tables, quotes and links.
- **Questions**: command approvals (Run, Reject, Allow for This Chat, Always Allow with a confirm), clarify
  questions, and sudo, secret and vault prompts. Each is answered exactly once.

## Parity roadmap

The rest of the iOS app, in a suggested order:

1. Push notifications (FCM relay) and a notification for finished turns
2. Attachments: upload and image previews
3. Session actions: rename, pin, archive, delete, new side chat from a bot
4. Settings pages (spec `1x-settings`, `3x-settings`)
5. Voice and Talk (`1x-voice`, `3x-talk*`)
6. Pages: jobs, kanban, activity (`1x-pages`, `3x-jobs`, `1x-activity`)
7. Share target, widgets, app shortcuts (`3x-share`, `3x-intents`)
8. Groups, threads, presence (`3x-groups`, `3x-threads`, `3x-presence`)
9. Tablet layout (`3x-ipad`), accessibility pass (`3x-a11y`)

## Build

Requires JDK 17 and the Android SDK (platform 36).

```bash
./gradlew assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk` (application id `net.sitekings.hermeshq.debug`).
Release builds are signed only from `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
`ANDROID_KEY_PASSWORD`. Without them the release build refuses to sign.

## Updating without ADB

The release app (`net.sitekings.hermeshq`) updates itself from a folder of signed builds.

- **One time on the phone:** install the release build, then allow *Install unknown apps* for HQ (HQ asks and opens
  the page the first time). The release app installs beside the debug app (`.debug`); uninstall the debug one after
  signing in to the release app.
- **Then:** Settings › About › Check for Updates. HQ also checks quietly at most every 12 hours and badges About when a
  newer version is ready. Before installing, it checks the download's size and SHA-256, the package name, a higher
  version code, and that it is signed with the same key as the installed app.
- **Release flow:** bump `hqVersionName` in `gradle.properties`, move the `Unreleased` notes in `CHANGELOG.md` into a new
  `## [x.y.z] - date` section, then run `tools/publish-update.sh <folder> --feed-base <URL the folder is served at>`.
  It builds a signed release (key read from `~/private_keys/hq-android-release.properties`), copies
  `hq-<versionCode>.apk` and writes `update.json` (that section as its notes), keeping the last 3 APKs. It refuses a
  version with no changelog section or one the folder already offers.
- The feed address is built in from `--feed-base` (or `-PhqUpdateFeed` / `HQ_UPDATE_FEED`) and can be changed in
  Settings › About › Updates › Update Address. It must be https, or http on a private LAN address or `.local` name.
- Uploading the folder to its host is not wired yet; see the marked hook in `tools/publish-update.sh`.

## Tests

```bash
./gradlew testDebugUnitTest
```

Unit tests cover address rules, head vectors, roster text rules, history folding and tool wording.

### End-to-end test

`FixtureGatewayTest` drives the real network and chat code against upstream's loopback questions fixture: sign-in,
roster, a chat turn, an approval, a clarify and a sudo prompt. It then asserts the fixture saw no strict-param
errors and no unanswered requests. Without the fixture it is skipped.

```bash
python3 ../hermes-hq-app/windows/ci/fixtures/questions-gateway.py --port 9720 --credentials /tmp/hq-fixture/questions.json
```

```bash
HERMES_FIXTURE_CREDENTIALS=/tmp/hq-fixture/questions.json ./gradlew testDebugUnitTest --tests '*FixtureGatewayTest*'
```

From an emulator the same fixture is at `http://10.0.2.2:9720`.

`AttachmentsFixtureTest` does the same for photos and files against upstream's attachments fixture: multipart upload,
`image.attach`/`file.attach`, the prompt text, staging cleanup, the stored `@image:` row, an authenticated download and a
stale runtime during attach.

```bash
python3 ../hermes-hq-app/windows/ci/fixtures/attachments-gateway.py --port 9743 --credentials /tmp/hq-fixture/attach.json --files /tmp/hq-fixture/attach-files
```

```bash
HERMES_ATTACH_FIXTURE_CREDENTIALS=/tmp/hq-fixture/attach.json ./gradlew testDebugUnitTest --tests '*AttachmentsFixtureTest*'
```

## License and name

The code is GPLv3, the same as upstream (see [LICENSE](LICENSE)). The "Hermes HQ" name and icons belong to the
upstream project and are not covered by the GPL (upstream `TRADEMARKS.md`). A published build needs its own name and
icon before it ships to a store. The launcher icon here is a placeholder.
