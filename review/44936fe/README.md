# HQ Android · Photo attachments

[44936fe](https://github.com/TheophilusChinomona/hermes-hq-android/commit/44936fee8e299ba45dbf93441d96f46f89bb9a70) · Play debug · Android 11 · 720 × 1280, 300 dpi · offline demo only.

## Local HQ emulator · Quill, dark mode

| Before · earlier Play debug, pre-redesign | After · 44936fe, local KVM |
|---|---|
| ![Earlier Add sheet](before.png) | ![Updated Add sheet](kvm-add.png) |

| Choose a generated image | Add a deliberately unreadable file |
|---|---|
| ![Selected photo](one.png) | ![Mixed selection](pair.png) |

| Import error | Valid photo retained after dismissal |
|---|---|
| ![Alert](combo.png) | ![Retained image](retained.png) |

## GitHub Actions · Atlas, light mode

[Hardware-accelerated run](https://github.com/TheophilusChinomona/hermes-hq-android/actions/runs/49269861620) on a fresh emulator with the signed HQ Dev APK.

| Chat | Add |
|---|---|
| ![Atlas](01-chat.png) | ![Add](02-add.png) |

| Photo selected | Composer |
|---|---|
| ![Selected](03-selection.png) | ![Prepared photo](04-composer.png) |

The red badge is the offline demo rejecting uploads. These screenshots verify selection and preparation, not live delivery. The attachment gateway fixture passed separately for both flavors. Full unit suites: 1,201 passed and 40 skipped per flavor. The earlier unaccelerated local emulator restarted Android services; the local KVM walkthrough completed without a restart.
