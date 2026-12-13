<div align="center">

<img src=".github/readme/icon.png" width="112" alt="HQ app icon">

# HQ for Android

**Your Hermes bots, on your Android phone.**

A native Android app for [Hermes Agent](https://github.com/NousResearch/hermes-agent): chat with every bot on your
gateway, read the tools they ran, answer their approvals and questions, put them in group chats, and keep an eye on
their jobs, tasks, projects and computer, all against the Hermes you run yourself. It is the Android port of the
[HQ iPhone app](https://github.com/mrcharlesiv/hermes-hq-app), and it looks and works like it.

<sub>HQ is an independent app. It is not affiliated with, endorsed by or sponsored by Nous Research, the makers of Hermes Agent.</sub>

[![Google Play — public beta](https://img.shields.io/badge/Google_Play-public_beta-01875F?logo=googleplay&logoColor=white)](https://play.google.com/apps/testing/net.sitekings.hermeshq)
[![Download APK](https://img.shields.io/github/v/release/dmkjr/hermes-hq-android?label=Download%20APK&logo=android&logoColor=white&color=3DDC84)](https://github.com/dmkjr/hermes-hq-android/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/license-GPLv3-blue)](LICENSE)
<br>
![Android 9+](https://img.shields.io/badge/Android-9%2B_(API_28)-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?logo=jetpackcompose&logoColor=white)

<img src=".github/readme/hero.png" alt="HQ on Android: the Bots list, Sessions, a chat with tool steps and a code block, Jobs and a group chat" width="100%">

</div>

---

<p align="center">
<a href="#why-hq-for-android">Why</a> ·
<a href="#tour">Tour</a> ·
<a href="#get-started">Get started</a> ·
<a href="#things-to-try">Things to try</a> ·
<a href="#privacy">Privacy</a> ·
<a href="#build-it-yourself">Build it yourself</a> ·
<a href="#how-the-code-is-laid-out">Code layout</a> ·
<a href="#faq">FAQ</a> ·
<a href="#contributing">Contributing</a>
</p>

## Why HQ for Android

Hermes runs on a computer you control and does real work there. HQ lets you follow that work, and steer it, from
your phone.

- **Native.** Kotlin and Jetpack Compose, no web views for the core app. One live connection per gateway streams
  replies as they are written and catches up on what it missed after a dropped network.
- **The same HQ on both phones.** Screens, menus and wording follow the iPhone app, so people with either kind of
  phone see the same app.
- **Built for agents.** Tool steps, approvals, questions, helpers, background tasks, jobs and projects are part of
  the interface, not text in a bubble.
- **Yours.** HQ talks only to the gateway address you enter. No HQ account, no ads, no analytics.

## Tour

### Your bots, at a glance

<img src=".github/readme/bots.png" align="right" width="36%" alt="The Bots list in dark mode: pinned bots, Work and Personal sections, two bots working and a group chat">

- **Bots** lists every bot on your gateway with its last reply, an unread dot, and a ring while it works.
- **Pin, sort into sections, hide and search.** Long-press a bot for Talk, Memo, Bot Info, Change Face, New Chat,
  View Sessions, Mute and more.
- **Bot heads** that move while their bot works: robots, dot grids, orbs, pixels, shapes, emoji, photos, and the
  iPhone's **Matrix** LED heads that light up by mood. Edit Head has a theme grid and Shuffle.
- **Bot Info** with Talk, Memo, Screen and Mute tiles, the bot's brain (model and provider), its chats and settings.
- **Several gateways**: save more than one Hermes and switch between them.

<br clear="right">

### Chat, with the work shown

<img src=".github/readme/chat.png" align="left" width="36%" alt="A chat with Atlas: two terminal commands folded into one line, a reply in Markdown and a shell code block with Copy">

- **Streaming replies** with Markdown: highlighted code blocks with Copy, tables, quotes and links.
- **Tool steps** fold into one readable line ("Ran 2 commands") that opens to show each command and its output.
- **Approvals** in the chat: Run, Reject, Allow for This Chat or Always Allow, each answered once. Approve or deny from
  the notification, too.
- **Questions** a bot asks (clarify, sudo, secrets) take the place of the message box.
- **Attachments** from the camera, photos or files, with image previews.
- **Reactions and threads** (reply in thread, folded under the message), Branch in New Chat, Rename, Export and Read
  Aloud.
- **Model menu** with Thinking & Controls, plus **Usage & Limits** (plan windows, rate limits, this chat's tokens and
  cost) and **Model Prices**.

<br clear="left">

### Keep it moving while it works

<img src=".github/readme/shelf.png" align="right" width="36%" alt="The activity shelf over a running chat: Scout working on a check and Juniper waiting for an answer">

- **Steer or queue.** Type while a reply runs: send now to steer it, or queue the message for after. On gateways that
  keep their own queue, queued messages show there with Send Now and Delete, and Stop holds the queue.
- **The activity shelf.** A pill above the message box opens the reply's steps, its helpers (live output, Steer,
  Stop), background commands (Stop Task) and the teammates the bot is waiting on.
- **`/btw` and `/bg`.** Ask a side question, or send a task to the background; each answers in its own row.
- **Talk.** A hands-free voice conversation with a bot through your gateway's speech, which you can interrupt at any
  time. Plus voice memos and dictation.

<br clear="right">

### Group chats

<img src=".github/readme/group.png" align="left" width="36%" alt="The Launch crew group chat: Quill, Scout and Nova each answer a launch checklist question">

- **Rooms your gateway runs**, made here, on the iPhone or in Hermes Desktop, listed under the bots.
- **Send to every bot at once**, see who is replying, and Stop them.
- **Group Info** renames the room, changes its bots and shows its activity.
- **New Group Chat** from Bots › + with two to six bots.

<br clear="left">

### Sessions and projects

<p align="center">
  <img src=".github/readme/sessions.png" width="31%" alt="Sessions: Working, Pinned, Today and Yesterday groups with unread dots">
  <img src=".github/readme/projects.png" width="31%" alt="Projects: Website working, Finance and Travel Plans with new replies">
  <img src=".github/readme/project.png" width="31%" alt="The Website project page: a pinned chat and two active chats">
</p>

- **Sessions** shows every chat across your bots by date, with Working and Pinned groups, bot chips, unread counts,
  search, and chats with background tasks counted as working.
- **Projects** groups chats by folder and says what each project is doing ("Working", "1 new"). A project's page has
  a switcher, a star, an "open chats" filter, Files, Sort and Project Settings, synced with the iPhone.
- **Chat actions**: rename, pin, archive, delete, mark as unread and move to a project.

### Jobs, tasks and the computer

<p align="center">
  <img src=".github/readme/jobs.png" width="31%" alt="Jobs: five scheduled jobs, one paused, and blueprints to start from">
  <img src=".github/readme/tasks.png" width="31%" alt="Tasks: Today, Upcoming, Inbox and Goals, with Bots' Tasks">
  <img src=".github/readme/more.png" width="31%" alt="More: the gateway card, Settings and the Workspace pages">
</p>

- **Jobs**: scheduled jobs by state, with run now, pause, edit and new. Start one from a **blueprint**, and read what
  jobs delivered in the **Cron Inbox**.
- **Tasks** shared with your bots, **Kanban** boards when your gateway has them, and the **Artifacts** your chats
  produced.
- **Terminal**: a real shell on your Hermes computer with up to eight tabs and **Require Unlock** (fingerprint, face
  or screen lock), which locks again when HQ goes to the background.
- **Screen control**: watch a bot's screen, then Take Control with a trackpad pointer, keys and paste.
  **Watch Browser** shows the browser a bot is using and lets you take over when it needs you.
- **More**: Favorites, Files, Changes, Tiles, Usage, Spawn Tree, Star Map, Messaging, Webhooks, Bot Profiles and
  Import Sessions.

### Capabilities

<img src=".github/readme/capabilities.png" align="right" width="36%" alt="Capabilities: Skills, Tools, Connectors and Plugins tabs, with hub updates and installed skills">

- **Skills**: turn them on or off, read their SKILL.md, update from the hub and search it.
- **Tools** with setup pages (provider, keys, one-time install, model, the terminal's backend) and configuration
  issues.
- **Connectors**: add one by web address (with sign-in or a token) or by command, sign in, turn single tools off and
  read their logs.
- **Plugins**: install from Git, update, configure and remove.
- **Composio**: set it up with your key, connect apps through Composio's sign-in, and choose which bots use them.
- **Marketplace** and **Providers**, including your own endpoints and local servers.

<br clear="right">

### Status & Maintenance

<img src=".github/readme/status.png" align="left" width="36%" alt="Status & Maintenance: version, messaging and sessions, then Restart Gateway, Update Hermes, Update Channel, Run Doctor, Security Audit, Create Backup and Recent Logs">

- **Status** of your Hermes: version, messaging and active sessions.
- **Maintenance**: Restart Gateway, Update Hermes (pick the update channel, see what is still running first, and
  learn how the update ended), Run Doctor, Security Audit, Create Backup and **Recent Logs**.
- **Settings** for the gateway and the app: models and providers, Mixture of Agents, messaging, keys, diagnostics,
  tab order and Reopen Last Chat on Launch.

<br clear="left">

### Make it yours

<img src=".github/readme/bots-light.png" align="right" width="36%" alt="The Bots list in light mode">

- **Light, dark or system**, with iOS colours, large titles that fold as you scroll, glass buttons and grouped cards.
- **21 theme skins**, UI Scale, compact density, chat bubble styles, backgrounds and a message colour per bot.
- **Fourteen app icons** to choose from.
- **Notifications** when a reply lands, a bot needs you or a job finishes, with per-bot mute and completion sounds.

<br clear="right">

## Get started

<img src=".github/readme/signin.png" align="right" width="30%" alt="The sign-in screen with Sign in with Nous, a password sign-in and Try the Demo">

1. **Run Hermes** on a computer you control. See the [Hermes Agent docs](https://hermes-agent.nousresearch.com/docs/).
2. **Install HQ** from the [Google Play public beta](https://play.google.com/apps/testing/net.sitekings.hermeshq) (join
   the test, then install from Play), download the signed APK from the
   [latest release](https://github.com/dmkjr/hermes-hq-android/releases/latest), or [build it yourself](#build-it-yourself).
3. **Sign in.** Type your Hermes address; HQ checks it as you type. Then:

| Way to sign in | What you do |
|---|---|
| **Sign in with Nous** | Tap it and finish in the browser tab that opens. |
| **Password** | Enter the username and password of your Hermes dashboard. |

Addresses use https. Plain http is allowed only for addresses on your own network: private IPs, your tailnet
(`.ts.net`) and local names (`.local`, `.lan`, `.home.arpa`, `.internal`).

**No Hermes yet?** Tap **Try the Demo**. It opens "HQ Demo", a gateway built into the app with seven invented bots,
chats, projects, a group chat, jobs and tasks. It runs on the phone and sends nothing anywhere. Features that need a
real computer (voice, Terminal, the screen, files) say so.

<br clear="right">

## Things to try

**Approve without opening the chat.** Ask a bot to restart a service. When it wants to run the command, the
notification shows it: tap **Approve**, or **Deny**.

**Steer mid-reply.** While a bot is working, type "use the staging server instead" and send it now. The bot reads it
straight away instead of after it finishes.

**Ask on the side.** In a busy chat, send `/btw what was the port again?`. The answer arrives in its own row without
interrupting the reply.

**Put your bots in a room.** Make a group chat with your writing and research bots and ask for a launch post. Each
one answers, and Stop ends it whenever you like.

**Talk it through.** Tap a bot's Talk tile and speak. Interrupt it mid-answer: it stops and listens.

**Check what it costs.** In a chat's ⋯ menu, open **Usage & Limits** for your plan's windows, rate limits and this
chat's tokens and cost.

## Privacy

- Messages, voice, files and settings go between your phone and **the gateway address you enter**. There is no HQ
  server in the middle.
- Your sign-in is encrypted with a key in the **Android Keystore** and left out of backups. A Composio key is
  encrypted on the phone the same way.
- Passwords and secrets you type into a bot's question are never logged or cached.
- No account, no ads, and no analytics, crash reporting or tracking SDKs. The demo sends nothing over the network.
- Full policy: [docs/play/privacy-policy.html](docs/play/privacy-policy.html).

## Build it yourself

**You need:** JDK 17 and the Android SDK with platform 36 (set `ANDROID_HOME`).

```sh
git clone https://github.com/dmkjr/hermes-hq-android.git
cd hermes-hq-android
./gradlew assembleDirectDebug        # app/build/outputs/apk/direct/debug/app-direct-debug.apk
```

There are two flavors. **direct** is the sideloaded build: it keeps a connection service so replies and approvals
can alert while HQ is in the background, and it can update itself. **play** is the Google Play build, without the
self-updater; Google Play testing builds don't run background services yet. Debug builds install beside release
builds (`net.sitekings.hermeshq.debug`).

```sh
./gradlew testDirectDebugUnitTest testPlayDebugUnitTest   # the unit tests, both flavors
```

The tests run on Robolectric (`@Config(sdk = [35])`). Some drive the app against upstream's stand-in gateways (for
example `FixtureGatewayTest` and `AttachmentsFixtureTest`) and skip themselves when no fixture is running. The
pictures in this README come from `ReadmeShotsTest`, which drives the real screens in demo mode
(`HQ_READMESHOTS=1 ./gradlew testDirectDebugUnitTest --tests '*ReadmeShotsTest*'`).

<details>
<summary><b>End-to-end tests against upstream's stand-in gateways</b></summary>

With the iPhone repo cloned next to this one (`../hermes-hq-app`), start a fixture and point the test at its
credentials file. `FixtureGatewayTest` covers sign-in, the roster, a chat turn, an approval, a clarify and a sudo
prompt; `AttachmentsFixtureTest` covers photo and file uploads.

```sh
python3 ../hermes-hq-app/windows/ci/fixtures/questions-gateway.py --port 9720 --credentials /tmp/hq-fixture/questions.json
HERMES_FIXTURE_CREDENTIALS=/tmp/hq-fixture/questions.json ./gradlew testDirectDebugUnitTest --tests '*FixtureGatewayTest*'

python3 ../hermes-hq-app/windows/ci/fixtures/attachments-gateway.py --port 9743 --credentials /tmp/hq-fixture/attach.json --files /tmp/hq-fixture/attach-files
HERMES_ATTACH_FIXTURE_CREDENTIALS=/tmp/hq-fixture/attach.json ./gradlew testDirectDebugUnitTest --tests '*AttachmentsFixtureTest*'
```

From an emulator the same fixtures are at `http://10.0.2.2:<port>`.

</details>

**Release builds** sign only with a key from `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`
and `ANDROID_KEY_PASSWORD`. Without them a release build stops with an error rather than build unsigned.

**Updating without a cable.** A direct release build can update itself from a folder of signed builds that you host.
Settings › About › Updates checks it (and quietly every 12 hours), shows the notes, and installs only after checking
the download's size, SHA-256, package name, a higher version and the same signing key. `tools/publish-update.sh`
builds that folder; pass `--feed-base` with the address you serve it at, or set the address in the app.

## How the code is laid out

| Folder (under `app/src/main/java/net/sitekings/hermeshq/`) | What's in it |
|---|---|
| `net/` | Gateway addresses, sign-in (password and Nous), the JSON-RPC socket and connection, encrypted accounts |
| `chat/` | Chat state, history folding, send, stream and stop, approvals and questions, the activity shelf, usage |
| `model/` | Bots, heads (Matrix heads included), messages and session rows |
| `ui/` | Compose screens: Bots, chat, Sessions, More, group chats, heads, voice, and the iPhone-style kit in `ui/kit/` |
| `pages/` | Jobs (blueprints, Cron Inbox), Kanban and Artifacts |
| `more/`, `settings/`, `profiles/` | More's pages (Terminal, Tasks, Composio, Marketplace…), Settings and Bot Profiles |
| `groups/`, `voice/`, `screen/`, `browser/` | Group chats, Talk and memos, screen control, Watch Browser |
| `demo/` | The built-in demo gateway behind Try the Demo, with its invented data |
| `notify/`, `update/` | Notifications and the background connection; the direct build's self-updater |

Tests live in `app/src/test/`, with the picture tests in `shots/`. [`UPSTREAM.md`](UPSTREAM.md) maps the iPhone
app's specs to the Kotlin and explains how this repo follows upstream. `docs/` holds the Play listing and porting
notes.

## FAQ

**Is this made by Nous Research?**
No. HQ is an independent app. It is not affiliated with, endorsed by or sponsored by Nous Research, the makers of
Hermes Agent.

**How does it relate to the iPhone app?**
It is a port of [HQ for iPhone](https://github.com/mrcharlesiv/hermes-hq-app). The iPhone app is upstream: changes to
how HQ talks to Hermes land there first, and this app follows them.

**Does it cost anything?**
The Google Play beta is free, and so is this code under the GPLv3.

**Does my computer have to be on?**
Yes. Your bots run on it, and HQ connects to it.

**Why don't I get alerts when HQ is closed?**
Alerts come over HQ's own connection to your gateway, not a push service. The sideloaded (direct) build keeps that
connection open in the background; Google Play testing builds pause it when HQ leaves the screen, for now.

**Do I need Tailscale or a VPN?**
Only if your phone can't reach your Hermes otherwise. Any https address works.

## Contributing

Bug reports, ideas and pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first: it covers the ground
rules (invented data only, no new gateway APIs, demo mode for new screens) and how to build and test. Changes that
bring the app closer to the iPhone app's behaviour are the easiest to review.

## License

HQ for Android is free software under the [GNU General Public License v3.0](LICENSE), the same as upstream.

The "HQ" name and icons belong to the upstream project and are not covered by the GPL (see upstream's
`TRADEMARKS.md`); this port uses them with the upstream maintainer's permission. Third-party code and fonts keep their
own licenses, listed in `docs/third-party/` and in the app under Settings › About › Open-Source Licenses.

<div align="center">
<sub>An Android port of <a href="https://github.com/mrcharlesiv/hermes-hq-app">HQ for iPhone</a> · Made for people who run their own agents.</sub>
</div>
