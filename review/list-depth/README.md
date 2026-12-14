# Bots and Sessions · Android visual review

Android 11 · hq30 emulator · 720 × 1280 · dark mode · built-in demo. Tap a screenshot for full size.

## Bots

Before · Direct debug | After · Play debug
---|---
![Original Bots](bots-before.png) | ![Inset roster and toolbar](bots-after.png)

## Sessions → Projects

Before · Direct debug | After · Play debug
---|---
![Original directory](projects-before.png) | ![Inset project directory](projects-after.png)

## Sessions → Chats

Before · Direct debug | After · Play debug
---|---
![Original Chats](chats-before.png) | ![Wrapped New chip and inset list](chats-after.png)

### Build notes

Baseline `d352f4096d1134245d2fff07b567abb0a047d7de`. Candidate: local `feat/ios-list-depth` on that base, app/src/main diff SHA-256 `4da0ff1cf0a26ea2a8ad9b85b2361d52aef7be5a14d2291657e5f66de1af71c6`. Play APK SHA-256 `01d6bc4eb4e4b381b26c90836333eb1c734935a22b8eacbc49066fcc63a1a307`. This branch contains screenshots only, not the implementation.

Direct and Play each passed 1,195 tests with 40 skipped and zero failures on the completed rerun. On the software emulator, the initial Direct candidate hit a ConnectionService startup timeout twice. Play showed a startup not-responding dialog and recovered after Wait. These are visual comparisons, not startup or release sign-off. Demo content and badges vary across launches.
