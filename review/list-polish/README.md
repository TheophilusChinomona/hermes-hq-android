# Bots and Sessions · second visual review

Installed Play debug · Android 11 hq30 emulator · 720 × 1280 · built-in demo. Before: `1cb5098` (first pass). After: [769c757](https://github.com/TheophilusChinomona/hermes-hq-android/commit/769c757badb3cbd591ffd7ae389b6da17d7b64ac). Demo content varies between runs. [Original Android vs first pass](https://github.com/TheophilusChinomona/hermes-hq-android/tree/73a2eafa2f6673711de22b9edcaa7f5e9841cf26/review/list-depth).

First pass | Updated
---|---
![Bots before](bots-before.png) | ![Bots after](bots.png)
![Projects before](projects-before.png) | ![Projects after](sessions.png)
![Chats before](chats-before.png) | ![Chats after](chats.png)

## Bots · end of list

Dark | Light
---|---
![Dark last row](end.png) | ![Light last row](light.png)

Both debug APKs built. Direct and Play each passed 1,196 tests, with 40 skipped and zero failures. The new layout test covers simulated bottom spacing and the optional voice overlay. These images show the default backdrop, not a custom photo or a live voice call. Earlier Direct startup timeouts were not retested on-device. Play APK SHA-256: `5474cbc66f4a89811deaa8ea9f674d9f158856789a87f882036718935ba1beaa`.
