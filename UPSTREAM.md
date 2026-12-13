# Upstream

This Android app is a port of the iOS app at https://github.com/mrcharlesiv/hermes-hq-app. The iOS app is
upstream: protocol and behavior changes land there first, and this repo follows them.

| Field | Value |
| --- | --- |
| Upstream repo | https://github.com/mrcharlesiv/hermes-hq-app |
| Last synced upstream commit | `26fbe233b240ecd5543610612ec493853b49cbdb` (2026-12-12, iOS 1.0.8) |
| Specs ported from | `docs/spec/01`, `02`, `03`, `04`, `06`, `1x-questions` |

## Sync procedure

1. Clone or update the upstream repo next to this one (default path `../hermes-hq-app`).
2. Run `scripts/upstream-diff.sh` to see what changed in `docs/spec`, `HermesKit/Net` and `Tests` since the commit above.
3. For each change that touches a ported area, update the matching Kotlin (map below) and its unit test.
4. Run `./gradlew testDirectDebugUnitTest testPlayDebugUnitTest assembleDirectDebug` and the fixture tests (README, "Build it yourself" › "End-to-end tests").
5. Update the commit in the table above in the same change.

## Spec → Kotlin map

| Upstream | Android |
| --- | --- |
| `docs/spec/01-transport-auth.md` | `net/` (GatewayAddress, GatewayHttp, SignIn, RpcSocket, GatewayConnection, Accounts) |
| `docs/spec/02-bots-sessions.md` | `model/` (Bot, RosterRules, Head, SessionRow), `ui/ListsScreens.kt`, `ui/HeadView.kt` |
| `docs/spec/03-chat-history.md` | `chat/HistoryFold.kt`, `chat/TranscriptCache.kt` |
| `docs/spec/04-send-stream-stop.md` | `chat/ChatSession.kt`, `chat/ToolWords.kt` |
| `docs/spec/1x-questions.md` | `chat/RequestCenter.kt`, the question docks in `ui/ChatScreen.kt` |
| `docs/spec/1x-attachments.md`, `HermesKit/Attachments/` | `chat/attachments/`, `ui/attachments/`, `GatewayHttp.upload`/`download` |
| `docs/spec/06-native-feel-and-design.md` | `ui/Theme.kt`, `ui/Markdown.kt` |

Where a spec table and upstream's own unit tests disagree, the tests win: they are run on every upstream build.
(Example: the `ivy` and `otto` rows of the head-vector table in spec 02 §10.3 are stale; `HeadTest` uses
`Tests/HeadModelTests.swift`.)
