# Google Play listing — HQ for Android

Published by SiteKings with the HQ maintainer's permission (name and icon). Package `net.sitekings.hermeshq`.

## Store listing
- **App name (30):** HQ — Hermes Agent
- **Short description (80):** Chat, talk and run jobs with your Hermes Agent bots from your phone.
- **Category:** Productivity · **Tags:** AI assistant, Productivity
- **Contact email:** _(owner to supply — required by Play)_
- **Website:** https://hq-updates.site-kings.com
- **Privacy policy:** https://hq-updates.site-kings.com/privacy/

### Full description
HQ puts your Hermes Agent gateway in your pocket. Sign in to the gateway you run, and every bot on it is one tap away.

• Chats with every bot, with live replies, reactions, threads, attachments and read state that stays in sync
• Talk mode and voice memos — speak to a bot hands-free and hear it answer
• Sessions and Projects — find any conversation, see which bots are working right now
• Jobs and Tasks — schedule and watch recurring work
• Workspace — files, changes and a terminal on your gateway
• Profiles — switch between bots, edit their heads, brains and settings
• Full gateway settings — models, providers, messaging, webhooks, plugins
• Animated bot heads that blink, look around and show when they're busy
• In a dark or light theme that follows your phone

HQ needs a Hermes Agent gateway to connect to; it does not include one. Your messages go straight from your phone to your gateway — SiteKings never sees them. No ads, no analytics, no tracking.

HQ is the Android port of HQ for iOS, published with its maintainer's permission. Free software under the GNU GPL v3; source available on request. Not affiliated with or endorsed by Nous Research.

## Graphics
- App icon 512×512: `docs/play/icon-512.png`
- Feature graphic 1024×500: `docs/play/feature-graphic.png`
- Phone screenshots (1080×1920, demo data only): `docs/play/screenshots/`
  - Regenerate: `HQ_PLAYSHOTS=1 JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew testDirectDebugUnitTest --tests '*PlayStoreShotsTest*' --rerun` (PlayStoreShotsTest; skipped without `HQ_PLAYSHOTS=1`)

## App content answers
- **Ads:** No.
- **App access:** Requires the tester's own Hermes gateway. For review, provide demo gateway credentials in Play Console › App access _(owner to supply, or mark "all functionality available without special access" is NOT true)_.
- **Target audience:** 18+. Not designed for children.
- **Data safety:**
  - Data collected by the developer: **None** (all data goes to the user's own gateway, which the developer does not operate).
  - Data shared with third parties: **None**.
  - Encrypted in transit: Yes (HTTPS to gateway; HTTP allowed only to LAN addresses the user enters).
  - Users can request deletion: Yes — uninstall or Settings › Backup & Reset.
- **Permissions declarations:** Microphone (Talk mode/voice memos); Foreground service types mediaPlayback, microphone, remoteMessaging (Talk mode and reply streaming while the screen is off).
- **Play build:** the `play` flavor removes the self-updater and `REQUEST_INSTALL_PACKAGES` (Play policy forbids self-updates).

## Testing tracks
- Internal testing: up to 100 testers by email, available in minutes.
- Closed testing: opt-in link to share; each release goes through review.
