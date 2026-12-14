# Settings parity: iOS HQ → Android

This compares the Android port with the upstream iOS HQ app's Settings. The iOS sources checked are:

- `App/Settings/` (SettingsDirectory, SettingsRootView, SettingsScreens and every page under it)
- `App/BotInfo/BotInfoSheet.swift`
- `HermesKit/Settings/ConfigCatalog`

The Android code is in `app/src/main/java/net/sitekings/hermeshq/settings/` unless the table names another path.

Status values:

- **Done**: the same row, control and wire.
- **Partial**: the row exists but something is missing (the note says what).
- **Missing**: not built yet (the note says why).
- **N/A**: has no Android meaning (the note says why).

The tables do not cover iOS rows that are Mac-only or OpenClaw-only. Mac-only rows include Window Transparency, the Sidebar, the ⌘N rows and Sync with Hermes Desktop. OpenClaw-only rows include Agent Settings, Profile & Data and Gateway Status. All of these are N/A.

## Root (SettingsRootView, SettingsDirectory)

| Page › Row | Control | Wire / storage | Android |
|---|---|---|---|
| Gateway card | button → Gateway | `/api/status` version, link state | Done (`SettingsScreen.kt` GatewayCard) |
| Add-on reminder ("Add-on Needed" / "Add-on Update Available") + red 1 badge + footer naming bots ("A, B and N more don’t have…") | nav | `plugins.manage` list | Done (`PluginUpdates.kt`) |
| Plugin reminder ("Plugin Update Available" / "N Plugin Updates Available") + count badge + footer ("A and B have newer versions.") | nav | `plugins.manage` list | Done |
| App › Appearance / Chat / Notifications / Sounds & Haptics / Device Access | nav | local | Done |
| Models & Providers › Models / Providers / Keys / Billing | nav | config, env, `billing.state` | Done (regrouped to upstream) |
| Bot Behavior › Replies & Attachments / Voice / Memory / Proactivity (Beta) | nav | `config:chat`, voice, `config:memory`, proactive plugin | Done (Voice is the voice agent's `VoiceSettingsScreen`) |
| Tools & Workspace › Capabilities / Workspace & Tasks / Browser / Safety / Advanced | nav | config | Done |
| Personal › Passwords / Shopping & Payments | nav | vault RPCs | Done as links to their own pages (owned elsewhere) |
| Backup & About › Backup & Reset / About | nav | config | Done |
| Plugin Updates › Check Automatically / Check for Plugin Updates | switch / button | local per account | Done (Android keeps the iPhone screenshot's group) |
| Search | field | local index | Done (group names follow the new directory) |

**Grouping:** the owner's newer screenshots still show "Hermes" and "Accounts, Keys & Passwords". The current upstream source groups rows as Models & Providers, Bot Behavior, Tools & Workspace and Personal. Android follows the source, as the coordinator directed, and keeps every row.

## Appearance (AppearancePage)

| Row | Control | Storage | Android |
|---|---|---|---|
| Look cards (Native / Hermes look) | cards | `hqn.theme.desktopLook` | N/A (Android draws the native look only; there is no Hermes desktop look to switch to) |
| Light or Dark | menu | `hqn.appearance` | Done (radio rows) |
| Theme (skins) | nav | `hqn.theme.skin` | Partial (`AppearancePages.kt` SkinsPage, `ui/Skins.kt`: all 21 iOS skins with swatches, Light/Dark Only tags and one-look skins locking Light or Dark; each skin's palette maps onto the Material colours, so the iOS skins' finer chrome is not ported; Cyberpunk draws the whole app in the system monospace face, as iOS does (`Skin.sansFamily`, `HQFace`); the only other typeface iOS names, Mona Sans, belongs to its Hermes Look, which Android has no equivalent of; Nous keeps HQ's own colours) |
| High Contrast / Corners | toggle / slider | `hqn.theme.*` | N/A (Hermes look only) |
| Text Size › UI Scale | seg | `hqn.theme.uiScale` | Done (90/100/110/125/150 %, scales the whole UI through `LocalDensity`; Chat Text Size is its own page under it) |
| Chats › Chat Bubbles / Backgrounds / Thinking Bar | nav / menu | `hqn.theme.bubble*`, `hqn.appBackground.*`, `hqn.thinkingDrive` | Partial (all stored and drawn in chats; the App Background also shows behind Bots, Sessions, Jobs, Artifacts, More, Settings and the pages that use the grouped page; pages that draw their own opaque colour deeper in More (goals, tasks) stay plain, and Soft Cards are not ported) |
| Bots & Sessions › Density / Chats Under Bots / Working Ring | seg / nav / toggle | local | Done (`AppearancePrefs.kt`: Density standard/compact sizes the Bots and Sessions rows and faces; Chats Under Bots picks one of the nine iOS line styles, with a live preview, drawn by `ui/BotChatsLine.kt`; Working Ring (off by default) draws the travelling arc round a working bot's row, pinned face and session row, `ui/WorkingArc.kt`) |
| Keyboard › Send with Enter | toggle | local | Done (Android-only row) |
| App › Tabs | nav → Tab Order | `hqn.tabOrder.<account>` | Done (`TabOrder.kt`: the four main tabs, arrows to reorder, hide/add, Use Default; hidden tabs move to More) |
| App › Top Edge | seg | `hqn.theme.topEdge` | N/A (no scroll-edge effect on Android) |
| App › App Icon | nav | alternate icons | Done (`AppIcons.kt`: all 14 icons as activity-aliases). Partial: the iOS Look (System/Light/Dark) is N/A, because launchers draw the icon they are given |
| Reset Appearance… | button | local | Done (confirm dialog; resets skin, UI Scale, density, Working Ring, Light or Dark and Chat Text Size; keeps the Chats Under Bots style, as iOS does) |

## Chat (ChatSettingsPage)

| Row | Control | Storage / wire | Android |
|---|---|---|---|
| Tool Calls (nav → Tool Call Style, After Reply) | nav | `hq.chat.toolCallStyle`, `…AfterReply` | Done |
| File Changes | menu | `hq.chat.fileChanges` | Done |
| Message Reactions | toggle | `hqn.reactions` (+ `display.message_reactions` per bot) | Done (Tapbacks on the hold menu via `message.react`, badges from stored rows; `display.message_reactions` written once per bot after the switch is used) |
| Greeting on Empty Chats | toggle | `hqn.introSplash` | Done |
| Message Bar | menu | `hqn.composerStyle` | Done |
| Files Button in Chats | toggle | `hqn.fileBrowser` | Done |
| Other Chats at the Top | toggle | `hqn.sessionStrip` | Done |
| Open Links In | menu | `hqn.links.browser` | Done (Custom Tab or the default browser) |
| Swipe Left in a Bot’s Chat | checkmarks | `hqn.chatSwipeLeft` | Done (Chats / Side Question / Threads / Off; no Browser option on Android) |
| Camera › Remember Flash Setting | toggle | `hqn.camera.rememberFlash` | Partial (stored; Android opens the system camera, which keeps its own flash) |
| Send While Replying (Auto / Steer / Queue) | choice | `hqn.sendWhileBusy` | Done (Auto joins the running reply like Steer; no helper hand-off on Android) |
| New Chat Asks for a Project | toggle | `hqn.newChatAsksProject` | Done |
| Largest Attachment | stepper page | `hqn.attachmentLimitMb` | Done |
| Side Button Bot | picker | `hqn.shortcutDefaultBot` | N/A (no side button / Shortcuts) |
| Keyboard Shortcuts › Dictate with Hermes | key recorder | `hqn.dictationShortcut` | N/A (a hardware-keyboard `UIKeyCommand`. Android phones rarely have one, and the composer is owned elsewhere) |
| Startup & Models › Reopen Last Chat on Launch | toggle | `display.resume_last_session` via `PUT /api/config`; cache `launchChat.resume.<account>`; chat `launchChat.chat.<account>` | Done (a chat left on screen when the last run ended in front isn't reopened, the iOS “on screen” marker). Partial: the chat reopens over the list it came from only for chats on the stack |
| Startup & Models › In-App Tips | toggle | `hqn.inAppTips` | Done |
| Favorites Wait for Models / Clear Favorite & Recent Models… | toggle / button | `hq.models.waitForCatalog`, ModelPrefs | Done (`models/ModelPrefs.kt`; favourites, recents and presets per gateway, synced over `/api/ui-preferences` by `models/UiPreferencesSync.kt`; presets re-applied on a model switch by `models/ModelPresets.kt` and `ChatSession.switchModel`) |
| Inline Embeds, Text Direction, Chat Font, Vibe Hearts | menu / toggle | local, `desktop.font_family` | Done (upstream rows from its desktop parity) |

## Sounds & Haptics, Notifications, Device Access

| Row | Control | Storage | Android |
|---|---|---|---|
| Completion Sound / Sound (14 presets) / Haptics | toggle / nav / toggle | `hqn.completionSound*`, `hqn.haptics` | Done |
| Power Saver | menu | local | Done |
| Notifications page | toggles | push add-on | Done (Android's own Stay Connected). With Show All Gateways Together, replies that finish on another gateway peek in the app or alert, named for that gateway; a tap switches there first (no Reply button on those alerts) |
| Device Access | rows | system permissions | Done |

## Gateway pages (ConfigCatalog)

The rows read and write through `/api/config`, `/schema` and `/defaults` with a debounced sparse `PUT /api/config {config}`. Models and Advanced are per bot (`?profile=`), as iOS `SettingsBotScope`, using `ProfileScopePicker`.

| Page › Row | Control | Wire key | Android |
|---|---|---|---|
| Models › Main Model (Model, Reasoning Effort, Fast Mode) | chooser / choice / switch | `/api/model/info`, `/api/model/set`, `agent.reasoning_effort`, `agent.service_tier` | Done, per bot |
| Chat › Thinking & Controls › Fast | switch | `config.set fast` (or a switch to the `-fast` twin), model catalog `capabilities.fast`, preset saved per model | Done (`ChatSession.setFast`, `ModelPresets.fastControl`; row dims with “Not on this model”) |
| Models › Context Window | page | `model_context_length` | Done, per bot |
| Models › Fallback Models | list | `fallback_providers` | Done, per bot |
| Models › Auxiliary Models | rows | `/api/model/auxiliary` | Done, per bot |
| Models › Mixture of Agents | editor | `GET/PUT /api/model/moa`, `/api/model/options?explicit_only=1` | Done (`MixtureOfAgents.kt`, per bot) |
| Models › Tile Model | page | app-side + cron | Done (`TileModelPage.kt`, `models/TileModels.kt`; Default and Fallback put on every tile job with `PUT /api/cron/jobs/<id>`, a tile’s own pick under Updates › Model with favourites, recents (the bot’s first six models of its current provider when there are none, kept ten minutes) and Other Model… (the bot’s catalog in a sheet); Tile Activity (`more/TilesV2.kt` `TileActivitySummary`: active tiles and model runs a day, failing / paused / script-only) with Pause All / Resume All Tile Updates; the choices sync per account as `hq.tileModels.*|{account}`) |
| Replies & Attachments › Personality, Time Zone, Reasoning Blocks, Question Timeout, Image Attachments | choice / switch / number | `display.personality`, `timezone`, `display.show_reasoning`, `agent.clarify_timeout`, `agent.image_input_mode` | Done |
| Memory › Persistent Memory (5 rows), Context & Compression (7 rows) | switch / number / choice / percent | `memory.*`, `context.engine`, `compression.*`, `auxiliary.compression.timeout` | Done |
| Workspace › Projects, Shell, Files | text / switch / list / choice / number | `terminal.cwd`, `desktop.repo_scan_*`, `terminal.persistent_shell`, `terminal.env_passthrough`, `code_execution.mode`, `file_read_max_chars` | Done |
| Workspace › Sessions (Auto-Archive, Archive After, Default Project Folder) | switch / number / text | `sessions.auto_archive*`, local folder | Done |
| Workspace › Tasks | switch | hermes-hq-push TasksHub | Done (`settings/TasksSwitch.kt`: the add-on’s `enabled` setting via `PUT /tasks/settings`; off hides Tasks in More) |
| Safety › Approvals, Privacy & Network, Checkpoints | choice / number / switch / list | `approvals.*`, `command_allowlist`, `security.*`, `checkpoints.*` | Done |
| Browser › Browser Profile, Local & Private URLs | switch | `browser.*` | Done |
| Browser › Browser Use Cloud | page | browser add-on API | Done (`settings/BrowserCloudPage.kt`, `browser/BrowserCloud.kt`: API Key, Remove API Key, Use for All Bots with its skipped bots, `GET`/`POST <add-on>/cloud`). Partial: with no browser add-on it offers “Ask <main> to Install It” rather than the add-on setup sheet; ported from the iOS wire format, not checked against a live add-on |
| Advanced › Agent Limits, Tool Access, Output Limits, Updates | number / list / choice | `agent.*`, `toolsets`, `tool_output.*`, `updates.*` | Done, per bot |
| Advanced › Terminal Backend | choice / number / text | `terminal.backend`, `terminal.timeout`, `terminal.*_image` | Done, per bot |
| Advanced › Subagents | page | `delegation.*` | Done, per bot |

## Providers, Keys, Billing

| Page › Row | Control | Wire | Android |
|---|---|---|---|
| Providers list (merged, On switch, Ready/Signed In) | list | `/api/env`, `/api/providers/oauth`, `/api/credentials/pool`, `/api/model/options` | Done (`Providers.kt`) |
| Provider › Accounts (pool), strategy, Add API Key | section | `/api/credentials/pool` | Done |
| Provider › Sign In (PKCE: start, poll, paste code, cancel) | sheet | `/api/providers/oauth/<id>/start`, `/poll/<session>`, `/submit`, `DELETE …/sessions/<id>` | Done |
| Provider › Sign In (Nous device code) | sheet | the same routes, device-code flow | Done |
| Provider › Sign Out / Disconnect | button | `DELETE /api/providers/oauth/<id>` | Done |
| Provider › Show in Model Menus, rename | switch / text | app-local (`ProviderPrefs`); your own endpoint renames on the gateway | Done. Settings model menus honour it; the chat model sheet (`ui/chat/ChatSheetsUi.kt`, the chat agent's) still needs `ProviderPrefs.apply` |
| Provider › Models (Show per model, Show All / Hide All, Search Models past 12) | switches | app-local `ProviderPrefs` hidden list, synced as `visible-models` over `/api/ui-preferences` | Done (`settings/ProviderModels.kt`; Rename Model and Add Model… too: names and added ids are `ProviderPrefs` `modelNames` / `extras` on this phone per gateway, shown by `ModelNames.displayName`; your own endpoint's Add Model… sends `models` with the endpoint save. Not yet synced to Hermes Desktop) |
| Providers › Add Provider (presets, custom endpoint editor), Select mode | chooser / form | `/api/providers/custom-endpoints` (+ `/validate`, `DELETE /{id}`), `/api/env` | Done (`CustomProviders.kt`: Popular, On Your Network, Other Service…, Built Into Hermes; editor with Test Connection, key, default model, Connection mode, context window, Remove Provider) |
| Provider › Sign In in Terminal | button | terminal | Done (Add Account… shows the command to copy and Sign In in Terminal, which opens More › Terminal in a new tab, runs it once the shell answers, and reads the accounts again on the way back; not offered on the demo gateway) |
| Keys (Tools, Providers; add, edit, delete, reveal) | rows | `/api/env`, `/api/env/reveal` | Done (masked; values never logged) |
| Billing | read-only | `billing.state` | Done |

## Proactivity (Beta) (ProactivityBetaPage + ProactivitySubpages)

| Page › Row | Control | Wire | Android |
|---|---|---|---|
| Bot picker, install/upgrade states, On/Paused, Pace presets | picker / switch / choice | `/api/plugins/hermes-hq-proactive` | Done (`Proactivity.kt`) |
| Morning, Quiet Hours, What It May Read, Where It Tells You, Watch For & Leave Alone, Advanced | sub-pages | the same route (PATCH, serial queue) | Done |
| Check In Now (+ poll) | button | the same route | Done (Open Chat afterwards) |
| Open Items & History | link | `<gateway>/proactive` | Done (opens the browser) |
| "Ask <main> to Restart Hermes", bot-in-chat install | button | sends a chat message | Done (`settings/MainBotRequest.kt`: queued in the main bot’s chat, sent once, then the chat opens; Proactivity’s restart, Watch Browser’s and Browser Use Cloud’s “Ask <main> to Install It”; not on Hermes Cloud). Partial: the chat shows the request’s full text where iOS shows a short title |

## Add-on install (AddOnReminder)

| Row | Control | Wire | Android |
|---|---|---|---|
| Install / Update the add-on (steps, endings) | page | `plugins.manage` install/update from the HQ plugins repository (`hermes-hq-push`) | Done (`PluginUpdates.kt` AddOnPage) |
| Owner-restart watch (3 s for 4 min, then 20 s up to 15 min) | status | `plugins.manage` list | Done |

## Backup & Reset, About, Diagnostics

| Row | Control | Wire | Android |
|---|---|---|---|
| Export / Import Settings… | button | `GET`/`PUT /api/config` | Done |
| Reset to Defaults… | button | `/api/config/defaults` → `PUT` | Done |
| Reset App Settings | button | local | Done (Android-only) |
| About › Version, Hermes on Your Gateway, Support, Privacy Policy | info / link | `/api/status` | Done |
| About › What’s New, Rate HQ, Open-Source Licenses | nav | bundled | Done (What’s New renders CHANGELOG.md, copied into the assets at build time; Rate HQ opens the GitHub page, as there is no Play listing; `AboutExtras.kt`) |
| Troubleshooting › Diagnostics | nav | local only | Partial (`Diagnostics.kt`: App, Gateway and Recent errors sections, Copy Diagnostics with the address hashed and the text redacted. Android records no startup, stability, smoothness or field metrics; Share Logs zips the redacted app log and crash records for the share sheet, `diagnostics/LogSharing.kt`) |
| Troubleshooting › Send Performance Logs, Detailed Logging, Mark a Slow Moment | toggle / button | `/api/plugins/hermes-hq-push/logs` | Done (`diagnostics/`: redacted log, per-gateway outbox, batched sends with back-off, crash records; redaction stricter than iOS: emails, IP addresses and phone numbers go too). Connection timings as iOS (`diagnostics/PerfEvents.kt`: each dial's wait, ticket, sign-in renewal, handshake and total, the return from the background, the link's state changes), sign-in renewals, history opens, sends and first replies, all by tag, count, duration and code only. Partial: no startup, stability or smoothness metrics |

## Bot Info (App/BotInfo/BotInfoSheet.swift) → `settings/bots/BotInfoFlow.kt`

| Section › Row | Control | Wire | Android |
|---|---|---|---|
| Header: face (opens Edit Head), name, role (only when it adds something), status line | header | roster, `sessions` | Done. The status line is live: Working… (tinted) while a chat runs, else Active now / N min / N hr / yesterday / N days ago; Offline when the gateway is down (`BotInfoStatus`). No presence "· Watch" link |
| Header tiles (Talk, Memo, Screen, Mute) | tiles | — | Done (`BotInfoTilesRow`; Talk and Memo show only where the caller wires them, Screen opens the screen viewer, Mute toggles Always/Off) |
| Tabs: About / Brain / Chats / Artifacts / Settings | seg | — | Done (`pages/artifacts/BotArtifacts.kt`: On Tiles, Pages & Pictures (up to 9), Files & Links (up to 5), All Artifacts opening Artifacts for this bot alone; an HTML page shows a globe tile, not a snapshot of the page) |
| About › About text, Handle | text | roster | Done |
| About › Skills, Connectors | nav | capabilities | Done |
| Brain › Default Model | nav | `/api/model/info?profile=`, falling back to the roster row, then to the gateway default `/api/model/info` | Done: shows the real model and says when it is inherited |
| Brain › Provider | info | same | Done |
| Brain › Context Window, Fallback Models, Auxiliary Models, Subagents | nav | per-bot config | Done |
| Brain › Skills, Instructions (SOUL) | nav | capabilities, SOUL | Done |
| Chats › Bot Chat, 3 recent, New Chat, Mark Bot Chat as Read | rows | `session.*`, unread store | Done, with "All Chats with <bot>" (the row menu's View Sessions) and Mark as Read / Mark as Unread |
| Settings › Notifications › Mute Notifications | menu | `AlertPrefs` per-bot mutes (the row menu's store) | Done (Off, 1 Hour, 8 Hours, 1 Week, Always; a timed mute shows "Until …"). On this phone only, kept per gateway as on iOS (a bot muted on one gateway is not muted on another; it also quiets that gateway's All Gateways Together alerts) |
| Settings › Talk › Voice | nav | per-bot `tts.*`, `voice.auto_tts` | Done (`BotVoice`: the bot's own config page with only the chosen provider's keys) |
| Settings › Bot colour | picker | `hqn.botMessageColour.*` | Done |
| Settings › Organize › Pinned, Show in Bots, Section (+ New Section…) | toggle / menu | `profiles.configure` ui_meta | Done |
| Settings › Organize › Duplicate Bot | button | Bot Profiles New (clone) | Done (`NewProfileSheet`, cloning this profile) |
| Settings › Rename Bot… | button | `ProfilesController.rename` | Done (Android extra, through `RenameProfileDialog`) |
| Settings › Delete Bot | destructive | `ProfilesController.delete` | Done (`DeleteProfileDialog`; not for the default bot) |
| Footer "Bot ID <id> · <gateway>" | text | — | Done |
| Edit Bot (title, description), Edit Head | sheet | `profiles.configure` | Done. Edit Head's themes: Shapes, Robot, Dots, Orb, Pixel and Emoji are Done (`ui/heads/ThemeHeadSvg.kt` + `SvgMini.kt`, drawn plain with blink and look-about motion; theme grid, per-theme parts, colours, Antenna/Ears/Tile/Eyes/Remix; saved to the profile config). Matrix is Missing (its LED renderer is not ported; a Matrix head shows the default Shapes head and opens as Shapes) |
| Bot Screen (row menu View / Watch Screen / Latest Screenshots, header tile) | page | `display.status`/`start`/`observe`, `/api/display/ws` (RFB 3.8), session messages | Done (`screen/`): live picture with pinch zoom, install / start / reconnect states, Latest Screenshots fallback; control via `display.lease.acquire`/`release` (Take Control, Give Back, End Their Control, trackpad pointer, two-finger wheel, keys and modifiers, paste); Tight (Fill, JPEG, Basic copy / palette / gradient, four zlib streams) and JPEG encodings; the Mac helper's input check (`/api/plugins/hermes-hq-screen/health`, legacy `dispatch-screen`: Take Control waits for `control` + `tcc.events`, locked and secure-input notes); a hold kept across relaunch (saved per gateway and bot for 24 h: "You were in control", Resume Control, Give Back by the saved id, reclaimed after a reconnect). Enable Screen Control (`screen/ScreenSetup.kt`, `ScreenSetupUi.kt`: the setup sheet and Set Up with Hermes card, the installer zip checked by size and SHA-256, `file.attach` then the setup prompt in the main bot's chat, Check Setup; ported from iOS's wire format, not yet tried against a live gateway) |
| Watch Browser (row menu More › Watch Browser) | page | `/api/plugins/hermes-hq-browser` (`/health`, `/activity`, `/bots`, `/sessions/<id>/watch`; legacy `dispatch-browser`) | Done (`browser/`): live page, why-no-browser states, Take Control / Give Back, trackpad, typing, back / forward / reload, copy / paste / select all, tabs and Follow, the bot's ask. address editing (Go: URL, bare host as https, else a web search), page dialogs and choices (alert / confirm / prompt / leave / account chooser / sign-in, answered with `answer`; watchers told), installing or updating the add-on (`plugins.manage install` on the main profile, then the owner restarts Hermes while `/health` is watched; the main bot's request to copy when Hermes won't take it; the popups update offered once per version). the main bot asked from its chat when Hermes won’t take the add-on or needs a restart (“Ask <main> to Install It / Restart Hermes”, `settings/MainBotRequest.kt`), or the request copied. Browser Use Cloud is in Settings › Browser |

## Capabilities (App/Capabilities, HermesKit/Store/CapabilitiesStore+More) → `settings/bots/Capabilities*.kt`

| Tab › Row | Control | Wire | Android |
|---|---|---|---|
| Tabs: Skills / Tools / Connectors / Plugins | seg | — | Done |
| Skills › Updates (Update All) | button | `/api/skills/hub/updates`, `/api/skills/hub/update` | Done |
| Skills › skill page (category, uses, On, Locked, SKILL.md, Uninstall) | page | `/api/skills/content`, `PUT /api/skills/lock`, `/api/skills/toggle` | Done (Lock only where the gateway reports it; Uninstall for hub skills) |
| Skills › Skills Hub search | field | `/api/skills/hub/search` | Done (hidden on a Hermes without it) |
| Tools › toolsets with use counts, Configuration Issues | switch / nav | `/api/tools/toolsets`, `/api/analytics/usage?days=365`, `/api/config/issues` | Done. iOS decodes `/api/config/issues` but shows it nowhere; Android shows it above the tools |
| Tools › tool page (provider, keys, one-time install, model, terminal backend) | page | `/api/tools/toolsets/<n>/config\|provider\|models\|model`, `/api/env`, post-setup action, `/api/tools/terminal/backend(s)` | Done. Key values are typed once and never shown |
| Tools › permission level (Auto-review / Needs approval) | menu | HQ add-on tool permissions | Done (`settings/bots/ConnectorToolLevels.kt`: Always allow / Auto-review / Needs approval / Blocked per tool and Set All, written as the connector’s `tools.permissions`; levels shown only where the add-on enforces them, `toolPermissions` on its status) |
| Connectors › Add a Connector (web address with OAuth or bearer token, or a command) | sheet | `mcp.servers.add` (`bearer_token` apart from the config), `reload.mcp` | Done |
| Connectors › connector page (state, On, Sign In, tools as rules, Remove) | page | `mcp.servers.list/status/test/remove`, `PUT /api/mcp/servers/<n>/tools` (remove-then-add fallback) | Done |
| Connectors › Sign In (OAuth) | flow | `mcp.servers.oauth.start/callback/poll/cancel`, loopback redirect | Done (Custom Tab + `LoopbackRelay`; a preferred port is not supported) |
| Connectors › Advanced (entry, logs) | page | `/api/config` `mcp_servers`, `/api/logs` (`mcp` / `agent`) | Done, credentials masked (`McpEntryMask`) |
| Connectors › catalog | list | MCP catalog | N/A (removed in Hermes v1.0.0) |
| Plugins › list with switches and update badge | switch / nav | `plugins.manage` list / toggle | Done |
| Plugins › plugin page (Update, settings, Uninstall) | page | `plugins.manage` update / settings / remove | Done (secret settings typed once, never shown) |
| Plugins › Install from Git (pin, inspect, consent) | sheet | `plugins.manage` inspect / install | Done |
| Plugins › Find Plugins | nav | Marketplace | Done (the More › Marketplace page) |

## Jobs and Status & Maintenance (App/Pages/Jobs, App/Pages/More/CommandCenter)

| Page › Row | Control | Wire | Android |
|---|---|---|---|
| Jobs › blueprints after the list, "Start from" form | rows / sheet | `GET /api/cron/blueprints`, `POST /api/cron/blueprints/instantiate` | Done (`pages/jobs/JobBlueprints.kt`, `JobTemplatesInbox.kt`; a separate form, not a picker inside the editor) |
| Jobs › Inbox (All / Unread, mark read) | page | `inbox.list`, `inbox.read` | Done (hidden on a gateway without it) |
| Jobs › job run history | list | REST `/api/cron/jobs/<id>/runs` | Done (`cron.runs` is OpenClaw-only) |
| Status & Maintenance › Update Channel | menu | `POST /api/hermes/update/channel` | Done |
| Status & Maintenance › Update (active work, force, cancel, escalate, receipt) | flow | `/api/hermes/update/active-work`, `/api/hermes/update`, `/cancel`, `/receipt` | Done (`ui/more/HermesUpdateSheet.kt`, `more/HermesUpdateFlow.kt`: Check, Wait for Bots, Install, Restart, Confirm, the version read back, Show Update Output, Copy Details; also from each saved gateway's row in Settings › Gateways, with its version and an Update button, and a Nous agent's page, where Nous reinstalls it and the version is read back; a run keeps going after its page closes, `ui/more/HermesUpdateCenter.kt`) |

## Voice › Live Words (App/Settings/Voice/VoiceSettingsPages.swift) → `ui/voice/VoiceSettingsScreen.kt`, `ui/voice/WordFixesScreen.kt`

| Page › Row | Control | Wire / storage | Android |
|---|---|---|---|
| Live Words › Language (this phone's words, shown only for Words From › This Phone) | menu | local `hq.voice.liveWordsLanguage` (tag, "" = Automatic); not synced on iOS either | Done (`LiveWordsLanguage`; Automatic names the language it means; the phone's languages first, then what the on-device recognizer offers; the tag goes to `SpeechRecognizer` as `EXTRA_LANGUAGE`; Hermes keeps its own Speech to Text language) |
| Live Words › Word Fixes (count) › list, swipe to delete, Add Word Fix…, Remove All Word Fixes… | nav / page | local `hq.voice.wordFixes` (iOS's JSON `[{heard, meant}]`, newest first, at most 200) | Done. Synced in the gateway "library" document as iOS does (`sync/SettingsSync.kt`) |
| Tidy (no "uh"/"um", the person's fixes, bot and app names) | behaviour | none | Done (`voice/LiveWordsTidy.kt`, iOS's rules and test vectors) |
| Fixing a memo's words in review (teaches Word Fixes) | tap the words | none | Done (`MemoController.reviseWords`, learned on send) |

## Settings sync (HermesKit/Settings/SettingsSync.swift, HermesKit/Store/GatewaySync.swift) → `sync/`

| What | Wire / storage | Android |
|---|---|---|
| "settings" and "library" documents | `ui_meta["hermes-hq-sync.settings"]` / `["hermes-hq-sync.library"]` on the default bot, `{v: 1, at, by, data}`, written with `profiles.configure` and `ui_meta_expected_revisions` | Done (`sync/GatewaySync.kt`: pull on each roster, push 600 ms after a change and on leaving the app, rebase on a conflict, six tries with backoff, 60 KB cap; kept per gateway account) |
| Each setting's time and value (`{at, v}`), the iPhone's tagged values (`b`, `n`, `s`, `d`, `a`, `o`) | as iOS | Done (`sync/SettingsSync.kt`, `sync/SyncedValue.kt`: the newer of each setting wins, the clock-skew guard, unstamped settings take the gateway's; favourites, folded providers, presets and recents merge three ways) |
| Which settings travel | `SyncedSettingKeys` | Done for every one Android has (`sync/SyncedSettings.kt`: Light or Dark, skin, chat bubbles, Working Ring, My Style, tips, greeting, Files button, Largest Attachment, reactions, tool calls, file changes, Thinking Bar, New Chat asks for a project, Send While Replying, message bar, Favorites Wait for Models, completion sound, the voice choices and Live Words; Prompts and Word Fixes; per account the model favourites, presets, recents, folded providers, Files folders, Default Project Folder, bot message colours and Tile Model choices). Settings only another device has are kept in the document untouched. `hqn.defaultProjectFolder.<account>.<bot>` and `hqn.botMessageColour.<account>.<bot>` now use the iPhone’s own key shape on this phone (older hashed keys are still read, then replaced on the next change) |

## Look and feel

- Rows are at least 44 dp with 17 sp body text.
- Grouped cards have a 26 dp corner radius (`CARD_CORNER`).
- Choices, alerts and confirmations in `settings/` use `HQAlert`, a rounded glass card, with the `ui/chat/GlassMenu.kt` rows. They no longer use Material `AlertDialog` or `DropdownMenu`.
- Settings still uses Material `TextButton`s and `OutlinedTextField`s inside those cards.
- `ProfileScopePicker` (in `ui/profiles`) still uses a Material `DropdownMenu`.
