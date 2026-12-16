# Changelog

All notable changes to HQ for Android. Versions follow [Semantic Versioning](https://semver.org);
the format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

Release flow: bump `hqVersionName` in `gradle.properties`, move the `Unreleased` notes into a new
version section, then run `tools/publish-update.sh`.

## [Unreleased]

## [0.4.28] - 2026-12-15

### Changed
- Compare light and dark themes, preview app and chat wallpapers separately, browse icons and drag tabs into order.
- Settings, Appearance and Chat use inset cards, illustrated rows and selectable reply previews.
- Find Android notification channels, sound previews and device permissions in grouped cards, and open Status & Maintenance from either gateway entry point.
- Organise More into smaller groups, switch gateways from its header and open Edit Tabs directly beside search.
- Give each gateway its own collapsible Bots card and show activity beside running chats under a bot.
- Browse Sessions and Projects in grouped cards. Swipe a chat to reveal Read/Unread and Pin, or More, Delete and Archive. Swiping alone no longer changes a chat.
- Preview selected attachments inside the chat composer, with larger removal targets, and avoid repeating the chat title in the status pill.
- Thinking Bar: Afterburner lights the screen with rising embers and Lightspeed sends stars past the sheet. Both pulse faster as you drag up the effort level, respecting motion and haptic settings.
- Group voice conversation tips in a scrollable card and compact the in-chat Talk controls and hands-free memo waveform.
- Search Kanban from the header, manage boards from the board picker, and swipe tasks to reveal actions without changing them. Completed tasks offer Reopen and Archive with Undo.

## [0.4.27] - 2026-12-14

### Changed
- Chat bubbles fit the transcript pane and improve message contrast over wallpaper. See the current step and elapsed time, open completed step summaries, and manage background tasks separately from the reply.
- Chat steps stay live across steers and interim replies, and reconnecting checks the reply and background tasks before showing them as active. Activity dots and result expansion respect Android’s animation setting.
- Opening a chat no longer lets an older idle snapshot end a live reply. The activity shelf recovers from a stale runtime, and the Homepage hero demo finishes in the open chat.
- Refined the floating chat header and composer, with a centered title, quick access to Find, Pin and Share, and clearer message and send controls.

### Fixed
- Kept the composer reachable above the keyboard, made voice memo recording accessible to TalkBack, prevented attachments from being left behind by Reply in Thread, and restored the saved pin state when reopening a bot chat.

## [0.4.26] - 2026-12-14

### Added
- Bot Info has an Artifacts tab, as on iPhone: a bot's pinned tiles, its newest pages and pictures, its newest files and
  links, and All Artifacts for that bot alone.
- Your App Background now also shows behind Jobs, Artifacts, More and Settings, not just Bots and Sessions.
- The Cyberpunk theme now draws the whole app in a monospace typeface, like on iPhone.
- Your default project folder and each bot's message colour now follow you between your devices.
- Models now match the iPhone app. A Fast switch sits in a chat's Thinking & Controls (it switches the model's quicker
  tier, or between a model and its "-fast" twin, and says "Not on this model" when there is none). On a provider's page,
  tap a model's name to Rename Model (only HQ shows the new name, with Reset to Original) and use Add Model… to type an
  id the provider doesn't list yet; Remove Model takes an added one away again. A tile's Model menu now lists your bot's
  own models when you have no starred or recent ones yet.

### Fixed
- Approvals your bot waits on now always show. Commands the gateway holds in its approval queue, with no live request
  to announce them, used to wait unseen; they now appear as the usual approval card (while a step runs, when the chat
  opens, and when the gateway says one is waiting), and Run or Reject goes back to the gateway. Approvals and questions
  answered on another device, cancelled, or left behind after a reconnect now leave the screen, and a question that
  never reached the phone says so instead of leaving the bot waiting in silence. Steps whose output Hermes flagged as
  risky or redacted say so, the Tasks page and project lists follow changes made elsewhere, and a chat whose session
  the gateway dropped attaches again on your next message.

## [0.4.25] - 2026-12-14

### Fixed
- Questions from your bot now show up again. Newer Hermes gateways ask questions in a new way that iPhone and the web
  already understood, but this app ignored, so the bot waited with nothing on screen to pick from. They now appear as the
  usual question card with their choices, your answer goes back to the gateway, and a question answered or dropped
  elsewhere leaves the screen.

## [0.4.24] - 2026-12-14

### Added
- Your HQ settings now follow you between this phone and HQ on your iPhone, iPad or Mac. Appearance, chat, sound and
  voice choices, saved Prompts, Word Fixes, model favourites and your Tile Model choices are kept on your gateway, so a
  change on one device shows up on the others. The newer change to each setting wins, and settings only another device
  has are left untouched. Tile Model now shows Tile Activity, with Pause All Tile Updates and Resume All, and a tile's
  Model menu has Other Model… to pick any model your bot can use.
- Chats and models now match the iPhone more closely. A model you pick again gets back the Thinking and Fast settings you last used with it, and a bot's own default applies when it has none. Each provider's page lists its models with a Show switch, plus Show All and Hide All, so you choose which ones appear in model menus; this syncs with Hermes Desktop. Cards that a plugin posts while a reply is still coming in now show right away. Requests HQ sends to your main bot show a short title in the chat instead of the whole request. After Say Hello, three starter questions sit above the message bar, and once Hermes has said hello a "Get a Ping When It’s Done" card offers to turn on notifications.
- Update Hermes from each gateway's row in Settings › Gateways and from a Nous agent's page, Enable Screen Control on a bot's screen, Share Logs in Diagnostics, connection timings in performance logs, other gateways' group chats listed before they connect, and Reopen Last Chat skips a chat that was on screen when HQ last closed unexpectedly.

## [0.4.23] - 2026-12-14

### Fixed
- HQ opens again. Since 0.4.21 it closed right at launch on phones, because the new log privacy filter used a
  text-matching option Android does not support. Logging can no longer stop the app.

## [0.4.22] - 2026-12-14

### Fixed
- Photos and image files no longer disappear after selection. Import errors now appear in the chat where the attachment was picked.
- The Add sheet now previews photos you choose for this chat, with numbered multi-selection and updated model controls. Sending waits for attachment preparation.

## [0.4.21] - 2026-12-14

### Added
- All Gateways Together now tells you when a reply finishes on one of your other gateways: a banner in the app, or an
  alert when HQ is in the background, naming that gateway. Tapping it switches to that gateway and opens the chat there.
  Other gateways' group chats also show in the merged Bots list, and opening one switches to its gateway first. Muting
  a bot now applies to that gateway only, and each gateway's saved lists on this phone are kept fully apart.
- Bot Screen and Watch Browser catch up with the iPhone. The Bot Screen asks for the compact Tight and JPEG pictures,
  so a live screen loads faster on a slow link; on a Mac it waits for the Mac helper's word that the pointer and keyboard
  work before Take Control (and says when the Mac is locked or a password field blocks typing); and if HQ closed while
  you were in control, the screen says "You were in control" with Resume Control and Give Back. In Watch Browser, tap
  the address while in control to go to a page or search, answer a page's alerts, questions, "Leave this page?" boxes
  and "Sign in with…" account choices, and install or update the browser add-on right from Watch Browser. Tile widgets
  on the Home Screen now refresh in the background about every 30 minutes, on Wi-Fi or mobile data and never on low
  battery.
- Favorite and recent models, as on the iPhone. Star any model in All Models (Favorites lead the list, and a tap on a
  provider's heading folds it); the chat's title menu offers your favorites in one tap, and Thinking & Controls lists
  every favorite, a star for the chat's model and your recent models. Favorites, folded providers, model presets and
  Hermes Desktop's model lists sync with Hermes Desktop and the Webapp (and your other devices) on gateways that offer
  them, per gateway. Settings › Chat adds Favorites Wait for Models and Clear Favorite & Recent Models…, and Settings ›
  Models adds Tile Model: a default and a fallback model for every tile's updates, plus a Model choice in each tile's
  Updates menu.
- Chat polish, as on the iPhone. A page's own buttons now message the bot without adding a bubble to the chat, and a
  comment on a page shows just your words. Links to a heading in a note scroll to that heading. Say Hello on first run
  has your Hermes write the first message itself. Alert cards now also appear for notifications the bot passes on in
  plain words and for plugin cards, with Show Original in the message's menu. Live Words leaves out “uh” and “um”,
  spells your bots’ names right, learns Word Fixes, and lets you choose the language this phone listens for.
- More of Settings, as on the iPhone. A connector's tools each get a level (Always allow, Auto-review, Needs approval
  or Blocked) where the Hermes HQ add-on enforces them. "Ask <main bot> to Restart Hermes" (Proactivity) and "Ask
  <main bot> to Install It" (Watch Browser, Browser Use Cloud) send the request to the main bot's chat and open it, and
  Check In Now offers Open Chat. Settings › Browser › Browser Use Cloud adds your Browser Use API key and Use for All
  Bots. Settings › Workspace & Tasks › Tasks turns Tasks on or off. About › Troubleshooting adds Send Performance Logs
  to Hermes, Detailed Logging and Mark a Slow Moment: timings and crash records go only to the computer running
  Hermes, with tokens, passwords, message text, addresses and other personal details taken out first. Updating
  Hermes shows each step (Check, Wait for Bots, Install, Restart, Confirm) and says "Updated" only once the new version
  answers.

### Changed
- Bots and Sessions now show the app backdrop behind inset cards, with roomier controls, a brighter working ring and a clearer selected tab.

## [0.4.20] - 2026-12-13

### Added
- Several gateways at once, as on the iPhone. With two or more saved gateways the Bots and Sessions title menu says
  what's new on the others ("3 New", "Signed Out", "Can’t Reach"), read with each gateway's own saved sign-in, and a dot
  before the gateway's name when another one has news. Settings › Gateways › Show All Gateways Together (or All
  Gateways in the title menu) shows every gateway's bots in one Bots list, each under its own header; picking a bot on
  another gateway switches to it and opens its chat there. Other gateways' connections close when HQ leaves the screen.

## [0.4.19] - 2026-12-13

### Added
- Live Words, first run and a Tile widget, as on the iPhone. Settings › Voice › Live Words: Words as You Speak shows
  your words while you dictate or record a voice memo (and sends them), from This Phone or Hermes' live speech to
  text; if live words fail, Hermes transcribes after you stop, as before. A new install opens on the welcome (Where is
  your Hermes?, the note to send it, Get Hermes first) and ends on "Hermes is here." after the first sign-in or Try the
  Demo; anyone who has signed in before goes straight to the sign-in form. The Tile widget puts one of your page tiles
  on the Home Screen, picked in its settings, and a tap opens it in HQ; its picture is drawn while HQ is open.

## [0.4.18] - 2026-12-13

### Fixed
- The message box follows what you type: once it is full, it keeps the line you are typing in view instead of
  making you scroll down to see it.

## [0.4.17] - 2026-12-13

### Changed
- A project on Sessions › Projects shows the working spinner while any of its chats is running, so a closed
  project tells you work is going on inside it.

## [0.4.16] - 2026-12-13

### Added
- Pull request cards, page talk-back and pins, as on the iPhone. In a coding project, tap a chat's PR mark (or its
  Pull Request row in Chat Info) for the card: checks with each run, the changed files with their diffs (tap a line to
  comment to the bot), Ask to Merge / Fix Checks with the exact words shown first, Mark as Closed / Reopen, and the
  chat's other pull requests. A coding project page counts its chats by PR state and filters by a tap; marks are kept
  for the next launch. Changes says when a folder isn't a Git folder. A page opened from a chat can send a message
  (after you confirm it), takes comments on any part of it, and has Find in Page. Artifacts leads with your pins
  (Pin / Unpin from a row's hold menu), and a note's links to other notes open them. Try the Demo shows all of it.

## [0.4.15] - 2026-12-13

### Added
- More of live voice and Hermes Cloud, as on the iPhone. When a GPT-Live or Grok Live talk ends, what was said stays in
  the chat as one "Voice Chat · 4:12" line that opens on the words. A question your bot asks during a live talk is
  asked aloud, and your spoken answer goes back to it. Bot Info › Settings › Voice picks a live voice for that bot
  only, and the ElevenLabs row names your voice. The iPhone's connected chime and haptics play. A Hermes Cloud agent's
  page can now change its size, grow its disk, set or remove variables (values are sent to Nous and never shown or
  kept on the phone), turn Team Gateway on or off and update Hermes, each asking first. The Play build names no
  prices.

## [0.4.14] - 2026-12-13

### Added
- Live voice, as on the iPhone. Talk can run on GPT-Live (OpenAI's realtime voice through your gateway) or Grok Live
  (through the HQ add-on and your Grok login): it answers at once, you can talk over it, and your bot does the work.
  Settings › Voice › Voice Model picks the engine on this phone, and the live engine's voices play a sample and are
  saved for every bot (asking first when a bot has its own). If a live voice can't start or drops, Talk carries on
  with Standard. The ElevenLabs voice is picked from your account's voices. In the Play build a live talk pauses
  when HQ leaves the screen.

## [0.4.13] - 2026-12-13

### Added
- Hermes Cloud, as on the iPhone: sign in to Nous Portal once, then pick one of your agents or make a new one, and watch
  it come up. HQ then signs you in to it. You can start, stop, restart, rename or delete an agent from its own page.
  With two or more gateways, the name under the Bots and Sessions titles opens a gateway menu: switch gateways,
  Manage Agent…, Add Gateway…, Hermes Cloud… and Manage Gateways….

## [0.4.12] - 2026-12-13

### Fixed
- Lists scroll far enough that the last row clears the tab bar, with blank space under it, on phones with
  the three-button navigation bar too.

## [0.4.11] - 2026-12-13

### Changed
- Page titles (Bots, Sessions, Jobs, Artifacts, More and the rest) stay large while you scroll, as on the iPhone,
  instead of folding into a small title beside the buttons.

## [0.4.10] - 2026-12-13

### Added
- System integration as on the iPhone. Reply alerts have Reply: type in the alert and it goes through the chat's own
  send (unlock first; words that can't go wait in the chat's draft). While HQ is on screen another chat's finished
  reply drops in as a peek under the status bar. hermes://session, hermes://connect and other hermes:// links open
  their chat, fill the sign-in address (never signing in by itself), or say they aren't on Android yet. Text and
  photos shared from other apps go to a picked bot's composer, unsent. A reconnect notice says why the computer
  running Hermes can't be reached, and a chat's header reads Reconnecting… then Offline. "<bot> is using its browser"
  (or screen) with Watch, switched per bot by Bot Info › Alert When It Uses Its Computer.

## [0.4.9] - 2026-12-13

### Added
- Rich chat rendering at iPhone parity. Tables open a full page with a frozen first column, sorting, search, Fit to
  Screen, cell menus, Copy as Markdown or CSV, Share CSV File and Copy as Text. Inline and display math is typeset on
  the phone. Mermaid flowcharts, sequence, state and pie diagrams draw natively, with a zoomable sheet and Copy Image.
  Videos play inline (one at a time, full screen on Expand). Lone links show a preview chip, and `::preview` pages show
  as interactive page cards that open in a sheet. Coding chats show their pull request's mark and number, and a checks
  and size verdict, on their rows, with the mark in the chat's title. The demo gateway gains a chat with all of it.

## [0.4.8] - 2026-12-13

### Added
- Tiles v2 and goal offers, as on iPhone. New Tile asks a bot to make a tile in its own hidden chat; Change, Duplicate
  and Keep Updated work from a tile's menu, every change keeps a version beside the tile with Versions to look back
  and Roll Back, and a live tile can refresh itself and ask before sending a bot a message. A bot's goal, plan,
  check-in or tasks now show as a card at the top of Today and on the goal's page, with Undo once answered. The demo
  has versioned tiles, a live tile and a waiting plan.

## [0.4.7] - 2026-12-13

### Added
- Goals and Tasks at iPhone depth. A goal's page shows its number with Update, its date and what is left, its bots,
  pace, milestones with their tasks, and Pause, Resume, Mark Achieved, Let It Go and Delete; New Goal and Edit Goal
  set the why, date, number, colour, bots and check-in, and the lead is asked for a plan in the goal's own chat. A
  task's page messages its bot in the task's own chat and sets its goal and tags; History, the Completed Logbook and
  Tasks Settings (Catch Tasks in Chats, Getting Tasks Ready, Suggested Tasks) are in, and Today leads with a Goals
  shelf. The demo has a goal with milestones and a team.

### Changed
- The chat header is the iPhone's size: a 44-point capsule up to two thirds of the screen wide, the title 15 point over a
  12-point line, centred. The bot's face shows only in its own chat and in group chats, so a long title and its
  project fit, and " · " always shows between the project and the model.

## [0.4.6] - 2026-12-13

### Changed
- A chat's header shows its title, and under it the project (its emoji, or a folder in its colour) before the model,
  as on the iPhone ("📁 Website · ✦ Sonnet 4.5"). A chat outside a project names its bot there; the bot's own chat is unchanged.

## [0.4.5] - 2026-12-13

### Added
- Shopping, Travel and Proactive deck cards in chats, as on the iPhone. Product cards show photos, prices and ratings
  with Buy, Notify Me and a product page (Why It Fits, Where to Buy, Details); an order card shows the items, charges,
  total, shipping and payment with Cancel and Pay. Flight and hotel cards open a page with Book, Watch Fare or Rate
  and Open Site. A bot's deck of suggested tasks shows one card at a time with Hide (and Undo) and Start. Draft cards'
  conversation preview now skips greetings and quoted lines. The demo gateway has an "Offsite trip and gear" chat
  with one of each.

### Fixed
- Shift+Enter (or Enter, when Enter doesn't send) inside a list now carries the list on: under "- milk" the new line
  starts "- ", under "3. Ship it" it starts "4. ", and a checklist line starts "- [ ] ". Enter on an empty item ends the list.

## [0.4.4] - 2026-12-13

### Added
- Ask, Draft and Alert cards in chats, as on the iPhone. A bot's question before it acts shows its choices (with a
  Recommended pick and a ready reply you can edit and send) and "Something else…"; a draft for review shows where it
  goes, the conversation it answers and Don’t Send · Edit · Send; an incoming message shows who sent it and where, with
  Reply, Investigate or Follow Up and a link to open it. Answers go out as your normal message and the card shows what
  you chose. The demo gateway has a "Launch check-in" chat with one of each.

## [0.4.3] - 2026-12-13

### Added
- Group chats your Hermes gateway runs (made in Hermes Desktop, on the iPhone or here) show under the bots in Bots, as
  on the iPhone. Open one to read it, send to every bot at once, see who is replying and Stop them; Group Info renames
  it, changes its bots and shows its Activity, and Delete Group Chat removes it. Bots › + › New Group Chat makes one with
  2 to 6 bots. The demo gateway has a "Launch crew" group whose bots answer.

## [0.4.2] - 2026-12-13

### Added
- Capabilities in depth, as on the iPhone: Skills, Tools, Connectors and Plugins tabs. Tools have setup pages (provider,
  keys, one-time install, model, the terminal's backend) and show configuration issues; connectors can be added (web
  address with sign-in or a token, or a command), signed in to, have single tools turned off, and show their masked
  configuration and logs; plugins can be installed from Git, updated, configured and removed; skills have their own page
  (SKILL.md, Lock), hub updates and hub search. Jobs can start from a blueprint and have a Cron Inbox, and Status &
  Maintenance's update now offers the update channel, says what is still running first, and can cancel or hurry an
  update and say how it ended. The demo gateway answers all of these with invented data.

## [0.4.1] - 2026-12-13

### Added
- Chat power features from the iPhone app: an activity pill above the composer opens a shelf with the reply's steps,
  helpers (live output, Steer, Stop), background commands (Stop Task) and teammates the bot waits on; /btw asks a side
  question and /bg runs a task in the background, each answering in a row that opens; on gateways that keep their own
  queue, queued messages show there with Send Now and Delete, Stop holds the queue and Resume sends it on; and the
  chat's ⋯ menu has Usage & Limits (plan windows, rate limits, this chat's tokens and cost, balances) and Model Prices.

## [0.4.0] - 2026-12-13

### Changed
- HQ now looks and feels like the iPhone app: iOS system colours (true black in dark, system blue, grey detail text),
  large titles that fold into a centred title as you scroll, glass back buttons with the title centred on pushed pages,
  More and its pages on iOS grouped cards, glass segmented controls with a blue chosen segment, iOS alerts, switches,
  checkmarks, text fields and loading spinner, and taps that grey like iOS instead of rippling. Other themes in
  Settings › Appearance keep their own colours.

## [0.3.6] - 2026-12-13

### Added
- Matrix bot heads, the iPhone's dot-matrix theme: thirteen LED outlines with slit eyes that look, blink and glitch,
  lit by mood (a comet while thinking, a radar sweep while searching, rain while running), in the head editor and
  Roll. A project page's ⋯ now has Files, Project Settings… (Icon & Color, Move Quiet Chats to Done, Coding Project,
  Notifications, New Chats' model and reasoning), Coding Project, Sort (Needs Me First, Newest, By Status) and
  Repository…, synced with the iPhone. More › Composio sets Composio up with your key (kept encrypted on the phone),
  connects apps through Composio's sign-in page and chooses which bots use them. A provider's Add Account… can Sign In
  in Terminal.

## [0.3.5] - 2026-12-13

### Added
- More › Terminal now matches the iPhone: up to eight shell tabs (open, close, switch, rename, move), named by what runs
  in them, and Require Unlock (on at first) asks for your fingerprint, face or screen lock each time it opens, locks
  again when HQ goes to the background and covers the screen in the app switcher. A bot's screen can now be controlled
  (Take Control, Give Back, End Their Control, a trackpad pointer, keys and paste), and a bot's menu has More › Watch
  Browser to watch the browser it is using live and take over when it needs you.

## [0.3.4] - 2026-12-13

### Fixed
- Sending failed with "Couldn't send: invalid_params" on gateway-hosted Hermes (its own sign-in page, the browser
  Desktop, a Team Gateway). HQ now speaks that gateway's session-authority wire like the iPhone app: each send carries
  a request id, and Stop/redirect, approvals and new chats use the keys it expects.

## [0.3.3] - 2026-12-13

### Changed
- Sessions, a project's page and Status & Maintenance now match the iPhone: project rows show the project's initials
  and say what it is doing ("Working", "2 new"), a project's page has "‹ Projects", a project switcher, a star and an
  "open chats" filter, and Status & Maintenance lists Restart, Update, the checks and a new Recent Logs page in one place.

## [0.3.2] - 2026-12-13

### Changed
- Google Play testing builds don't run background services yet: Talk mode and live replies pause while HQ is off
  screen. Sideloaded builds are unchanged.

## [0.3.1] - 2026-12-13

### Added
- Demo mode: Try the Demo on the sign-in screen opens "HQ Demo", a built-in gateway with seven invented bots, chats,
  sessions, projects, jobs and tasks. It runs on the phone and sends nothing over the network. Store reviewers can
  also sign in at `demo.hq` as `googlereview` with the password set at build time (`HQ_DEMO_PASSWORD`). Voice,
  Terminal, View Screen, file browsing and other features that need a real computer say "Not Available in the Demo".

## [0.3.0] - 2026-12-13

### Added
- Themed bot heads: Robot, Dots, Orb, Pixel and Emoji, drawn like iOS, with idle motion and blinking. Edit Head has a
  theme grid with each theme's parts, colours and extras.
- Appearance: 21 theme skins, UI Scale, compact density, Chats Under Bots line styles, the Working Ring on busy bots,
  and Reset Appearance.
- Chat: message reactions, reply in thread (threads fold under their message), chat bubble styles and corners, app and
  chat backgrounds, Thinking Bar looks, and a message colour per bot.
- Chat settings: Message Bar (Compact or Classic), Open Links In, Swipe Left, Send While Replying, Remember Flash.
- Bot Info: Talk, Memo, Screen and Mute tiles, a live working status, All Chats with the bot, Mark as Unread, per-bot
  Mute Notifications and Talk voice.
- View Screen: watch a bot's screen live (view only), with a latest-screenshots fallback.
- Providers: Add Provider (presets, local servers, custom endpoints with Test Connection), rename, and Show in Model
  Menus, which also filters the chat's model list.
- About: What's New (this changelog), Open-Source Licenses.
- A Google Play build that updates through Play instead of the built-in updater.

## [0.2.1] - 2026-12-13

### Added
- Release signing with a dedicated HQ key, so updates install over the previous version.
- Updates without ADB: Settings › About › Updates checks an update feed (an Update Address you can change),
  shows the new version's notes, and downloads and installs it after checking its size, SHA-256, version and
  signing key. A quiet check runs at most every 12 hours and badges About, Settings and More.
  `tools/publish-update.sh` builds a signed release and writes the APK and `update.json` to a folder.

### Changed
- More › GitHub opens this app's repository (dmkjr/hermes-hq-android) instead of the iOS app's.

### Fixed
- A temporary 502/503/504 while renewing the sign-in no longer shows a dead-end error. HQ retries,
  keeps you signed in, and the Sessions list asks again on its own.
- Error text on empty screens is readable in dark mode.

## [0.2.0] - 2026-12-13

Parity round 3 with the iOS app.

### Added
- Bot heads move while their bot works (turn, tilt, hop, blink), ported from iOS FaceMotion.
- iOS-style menus everywhere: rounded glass menus with icons, checkmarks, submenus, alerts and sheets.
- Full bot long-press menu: Talk, Memo, Pin, Bot Info, Change Face, New Chat, View Sessions, Mute,
  Mark as Read/Unread, Chats Under.
- Bots header with Filter, Search and New Bot; pinned faces row, sections and chats under bots.
- Sessions › Chats: iOS unread rules, chats with background tasks counted as Working
  ("2 background tasks…"), the latest reply as each row's second line, iOS refresh timing.
- Photo heads for bots that have a photo avatar.
- Settings: full Bot Info (Brain with the real or inherited model, Chats, Organize), Tab Order,
  Reopen Last Chat on Launch, App Icon, Diagnostics, Mixture of Agents, Providers sign-in,
  per-bot settings pickers, and `docs/SETTINGS-PARITY.md`.
- More tab in the iOS order, with Tasks, Files, Changes, Terminal, Tiles, Marketplace, Composio,
  Messaging and Webhooks.

### Changed
- Smaller rows and text, rounder cards and sheets to match iOS sizes.
- Project page shows only the project name; the folder path moved to its own row.

### Fixed
- Read state sticks: a chat is marked read on leaving it, and reads now reach the gateway (the old
  write was rejected).
- The Bots tab's unread dot no longer comes back after a refresh.

## [0.1.0] - 2026-12-12

First Android build of HQ.

### Added
- Sign in to a Hermes gateway; Bots, Sessions, Jobs, Kanban/Artifacts and More tabs.
- Chats with streaming replies, approvals, attachments, slash commands and the chat menus.
- Sessions › Projects view matching iOS (colors, order, favorites, Edit).
- Profiles (one profile per bot): create, clone, rename, delete, import and export.
- Voice: Talk mode and voice memos.
- iOS look kit: Inter font, glass controls, floating tab bar, large titles.
- Settings first round and the More hub with Favorites, Usage, Spawn Tree, Star Map, Plugin Pages,
  Passwords, Shopping and Import Sessions.
