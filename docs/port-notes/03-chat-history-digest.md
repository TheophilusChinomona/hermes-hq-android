# Hermes HQ: Chat open and history, an implementer's digest for Android

Source: upstream `docs/spec/03-chat-history.md`, which I read in full. I checked it against `HermesKit/Chat/HistoryAPI.swift`, `Hydration.swift` and `ToolPresentation.swift`. Where the Swift code differs from the spec, the difference is marked **[iOS impl]**. The iOS code is what ships, so follow it.

---

## 1. Identifiers

| Name | What | Example |
|---|---|---|
| **stored session id** | Durable `sessions.id` in the profile's `state.db`. Used by lists, REST paths and cache keys. | `20260929_120000_aabbcc01` |
| **runtime session id** | Live gateway session returned by `session.resume` (reply `session_id`). Used for RPCs and socket events only. | `5f0c2a1e` |
| **row id** | Durable `messages.id` integer, unique within one profile DB. REST calls it **`id`**, while RPC rows and every fixture call it **`row_id`**. Read `row_id ?? id` and accept only positive ints. | `42` |
| **profile** | The Hermes profile that owns the chat. Every read is routed by `?profile=`. | `default`, `ivy` |

- The REST route resolves the requested id through the compression chain. The response's top-level `session_id` can therefore differ from the requested id. Record tail state under **both** ids.
- Rows can carry a `session_id` from an ancestor segment. That is normal.
- **Resume reply stored id:** read `session_key ?: resumed`. `stored_session_id` is optional and is missing on deferred replies.
  - If that id differs from the REST page's `session_id`, do not trust the REST paint.

---

## 2. REST history

**Transport rules**
- Base URL is the gateway dashboard origin, the same one as `/api/ws`.
- Request timeout is 30 s.
- Response cap is 32 MiB for `/api/*`, and 1 MiB for auth and ws-ticket.
- A path must start with `/api/`, must not start with `/api/auth/`, and must not contain `\`, CR or LF.
- If a request has a routing profile and no `?profile=`, append `profile=<owner>`.
- Coalesce identical in-flight GETs into one network read. Run prefetch and backfill at background priority, behind foreground reads.

### 2.1 `GET /api/sessions/{storedId}/messages`

Percent-encode the id as one path segment, so `/`, `?` and `#` are encoded.

Query parameters, in the order iOS sends them:

| Param | Value | Notes |
|---|---|---|
| `profile` | owner profile | Always send it. |
| `limit` | int | Server clamps to `min(limit, 500)`. If omitted, the server returns 500 rows, newest. |
| `offset` | int | Sent only when > 0. With `order=latest` it counts **back from the newest row**. With `oldest` it counts forward. |
| `order` | `latest` \| `oldest` | **Always send it.** If `limit` is given and `order` is omitted, the server returns the **oldest** page. Any other value returns 400 `{"detail":"order must be one of: oldest, latest"}`. |
| `include_compacted` | `true` | **Always send it.** Without it the transcript stops at the compaction boundary. |
| `inline_images` | omit | The server default is `true`. Send `false` only in the too-large fallback (§6.6 below). |
| `before_cursor` | string | **[iOS impl, v1.0.0]** Used instead of `offset` when the server gave `pagination.next_cursor`. `order` is then forced to `latest`. |

- A `latest` page still comes back in **chronological order** (oldest first).
- Rows are ordered by id, never by timestamp.

Response 200:
```json
{"session_id":"<resolved stored id>","profile":"default",
 "messages":[ SessionMessage… ],
 "pagination":{"limit":24,"offset":0,"order":"latest","returned":24}}
```

Other fields iOS also reads:
- Pagination may contain `has_more`, `next_offset`, `total` and `next_cursor`. These come from fixtures, the plugin or newer Hermes versions.
- Top level may contain `fork_after_row_id`.

**Is there older history?** Check in this order (iOS `possiblyTruncated`):
1. `has_more`, if present.
2. Else, if `total` is present: `offset + returned < total`.
3. Else **[iOS impl]**: `returned > 0 && returned*2 >= limit`. The spec says `returned >= limit`, but Hermes drops hidden rows after counting, so a page of 121 stored rows can come back as 114. iOS uses the half-full rule for that reason.

**Next offset** = `next_offset ?: (pagination.offset + rows.count)`.

**When a page counts as a tail:** only when `pagination.order == "latest"` is echoed back.
- iOS also accepts a missing `order` or a missing `pagination`.
- If an older backend ignores `order`, it returns the oldest rows. The web then reads the whole transcript with `order=oldest` in 500-row pages, up to a 32,000,000-char safety cap.

**Legacy shape (fixtures):** `{"messages":[…],"total":1,"has_more":false}` with no `pagination`. Treat it as the complete transcript, with nothing older.

**Errors**
- 404 `{"detail":"Session not found"}`.
- 400 for a bad `order`.
- 503 when the DB is corrupt.

**What the server already applies to rows**
- Adds `tool_call_labels`.
- Gives untyped failed turns `display_kind:"failed_turn"`.
- Gives `[System: …]` user rows `display_kind:"hidden"`.
- Gives steer rows `display_content` = the user's own words.
- Gives compaction summaries a display projection or `hidden`.
- Never returns model-only rows.

### 2.2 `SessionMessage` row

| Field | Type | Notes |
|---|---|---|
| `id` | int | Durable row id. Fixtures and RPC use `row_id` instead. |
| `session_id` | string | The segment that owns the row; may be an ancestor. |
| `role` | `user`\|`assistant`\|`tool`\|`system` | |
| `content` | string \| array \| object \| null | Usually a string. Multimodal user rows are an array, e.g. `[{"type":"text","text":"…"},{"type":"image_url","image_url":{"url":"data:image/png;base64,…"}}]`. Tool rows usually hold a JSON **string** such as `{"stdout":…,"exit_code":0}`. |
| `display_content` | any | When present, replaces `content` for display. |
| `tool_calls` | array\|null | `[{"id","type":"function","function":{"name","arguments":"<JSON string>"}}]` |
| `tool_call_id` | string\|null | On `tool` rows: the call this row answers. |
| `tool_name` | string\|null | On `tool` rows. Missing in fixtures. |
| `tool_call_labels` | object | `{callId: [ToolLabel]}` |
| `reasoning`, `reasoning_content` | string\|null | Assistant thinking. |
| `reasoning_details` | string or JSON | Third fallback for reasoning; used only if it is a string. |
| `display_reasoning` | string | Overrides all the reasoning fields above. |
| `codex_message_items`, `codex_reasoning_items`, `display_commentary` | various | Responses-API sidecars. The final text in `codex_message_items` is the reply when `content` is empty. |
| `display_kind` | string | `hidden`, `model_switch`, `auto_continue`, `personality_switch`, `async_delegation_complete`, `process_complete`, `failed_turn`, `steer`. **[iOS impl]** also handles `scheduled_wake`, `loop_wakeup`, `plugin_card`, `content_refused`. |
| `display_metadata` | object **or JSON string** | Parse defensively; older backends send a string. Keys: `reactions`, `task_count`, `display_text`, `tool_result_metadata{inline_diff,error}`, `model`, `error`, `error_surface`, `title`, `text`. |
| `display_payload_ref` | object | Plugin only (§2.3). |
| `timestamp` | number | Unix **seconds**, fractional. |
| `finish_reason`, `token_count`, `active`, `compacted`, `platform_message_id`, `observed`, `effect_disposition`, `message_uid`, `absorbed_message_uids`, `tool_call_uids`, `tool_call_uid`, `api_content` | ignore | Not used for display. |

### 2.3 Performance plugin route (optional)

**How it is advertised:** inside the `gateway.ready` event payload.
```json
"performance":{"version":1,"roster_summary":1,"history_display":1,"history_cursor":1,
 "history_path":"hermes-hq-performance.v1","history_tool_refs":1,"history_locator":1,
 "history_before":1,"history_tool_preview":1,"media_thumbnail":1,"media_waveform":1}
```

**Accepting the advertisement**
- Require `version == 1`, and treat a flag as on only when it equals `1`.
- `history_path` must match `^(hermes-hq|dispatch)-performance\.v1$`.
- Route name = `history_path` without the trailing `.v1`.
- If neither `history_display` nor `history_path` is on, treat the plugin as absent.

**Rewriting a history request**
- Path: `/api/plugins/{routeName}/sessions/{id}/messages`, when `history_path` is on.
- Add `projection=display.v1&max_bytes=65536` when `history_display` is on.
- Add `tool_refs=content.v1` when both `history_path` and `history_tool_refs` are on.
- **[iOS impl]** M1 pages by offset only and never sends the plugin's `cursor`. The web sends `cursor=<next_cursor>` per `(path, profile, order, include_compacted)` key.
  - If you add cursors: a 400 on a cursor request means `history-snapshot-expired`. Show "History changed while paging. Return to latest and try again." and never continue silently by offset.

**Plugin parameters**
- `limit` 1–500.
- `max_bytes` 1024–1048576.
- `before_offset` requires `order=oldest` and cannot be combined with `cursor`.

**Plugin response pagination**
```json
{"limit":24,"offset":0,"order":"latest","returned":24,"has_more":true,"next_offset":24,
 "cursor_schema":"history.cursor.v1","next_cursor":"…","oversize":true,"has_older":true,"has_newer":false,"legacy_offset":true}
```
- `has_more` and `next_offset` are **authoritative**. A page with fewer rows than `limit` because of the byte cap can still have more.
- Fail if `next_offset` does not advance.
- At least one row always comes back. If that single row is over budget, `oversize:true` is set.

**Tool refs:** a tool row larger than `min(16384, max_bytes/2)` bytes comes back shortened.
- `content` = the first 1500 chars + `"\n[Open details to load full tool output]"`.
- It also carries `display_payload_ref: {"schema":"tool.content.v1","row_id","profile","session_id","bytes"}`.
- If the row failed, it also carries `display_metadata.tool_result_metadata.error = true`.

**Fallback to the core route**
- If the plugin answers 400, 404 or 422 to a request without a cursor, retry the core route once.
- If the core route then succeeds, turn the plugin route off for that account until the next `replay_epoch`.
- Never fall back this way on an auth failure.
- A new `replay_epoch` clears cursors. An account change resets everything.

**Helper routes**

| Route | Response |
|---|---|
| `…/messages/locate?row_id=N&profile=` | `{"schema":"history.locator.v1",session_id,profile,row_id,offset,total}`. 404 if the row is unknown; 409 on a legacy store. |
| `…/messages/{row_id}/content?profile=` | `{"schema":"tool.content.v1",…,"content"}`. 413 `tool_content_too_large`; the limit is 8 MiB. |
| `…/messages/{row_id}/content/preview?profile=&offset=&max_chars=1..20000` | `{"schema":"tool.preview.v1",content,offset,total_chars,has_more,next_offset}`. Offsets are **Unicode codepoints**. Client page = 20000. |

### 2.4 Core jump and timeline routes
- `GET /api/sessions/{sid}/messages/around?row_id=N&limit=1..120&profile=`
  - The page **starts at** that prompt row; it is not centered on it.
  - Pagination: `{row_id,limit,returned,order:"oldest",offset,total,has_older,has_newer}`.
  - 404 `"Prompt not found"`.
- `GET /api/sessions/{sid}/timeline?limit=1..500&after_row_id=0&profile=`
  - Returns `{entries:[{row_id,preview,timestamp}],pagination:{limit,after_row_id,returned,total,has_more,next_cursor}}`.

### 2.5 Session record: `GET /api/sessions/{id}?profile=P`
- Gives the chat's model, title and owner. It is large (about 137 KB for a bot chat).
- Start the messages read and `session.resume` **before** this call. **Never block the paint on it.**

---

## 3. JSON-RPC over `/api/ws`

### 3.1 `session.resume`: one canonical param set
Use this exact set for **every** resume: open, warm-miss fallback, 4001/4007 recovery, pre-send rebind and tile.
```json
{"jsonrpc":"2.0","id":7,"method":"session.resume","params":{
 "session_id":"<stored id>","cols":96,"source":"desktop",
 "defer_history":true,"omit_messages":true,"profile":"<owner profile>"}}
```
- **Always send `omit_messages:true`.** Without it the reply carries the full history, with every image inline as a `data:` URI. REST is the authority for the transcript.
- **Never send `inline_images`.** It has no effect when `omit_messages` is set.
- **Send `defer_history:true` everywhere.** The reply then returns before the agent build. The web's recovery path omits it; native deviates on purpose.
- Keep `source:"desktop"`. Together with `omit_messages`, it makes the server load model history only.
- Always send `profile`.
- Single-flight concurrent resumes per stored id. For a bot chat, the resume can start at the very beginning of the open; reuse that flight if it is under 8 s old and has the same owner.

**Timeouts**

| Case | Timeout | Error shown |
|---|---|---|
| Active profile's chat | 30 s | "The computer running Hermes didn't answer in time." |
| Bot chat, or owner profile ≠ active profile ("waking") | 120 s, plus **one quiet retry** on timeout | "This chat is still starting on the computer running Hermes." |

The REST transcript stays on screen meanwhile.

**Deferred cold reply (the real shape)**
```json
{"session_id":"<runtime id>","resumed":"<stored>","session_key":"<stored>","message_count":N,
 "messages":[],"hydrating":true,"info":{…},"inflight":null,"running":false,
 "started_at":<ts>,"status":"resuming","todo_state":{…}}
```
- `status:"resuming"` means **not running**. Only `running` and `inflight` say a turn is live.
- There is no `messages_omitted` and no `stored_session_id`.

**Reuse reply (the chat is already live in the gateway)**
- Carries `messages_omitted:true`, `hydrating`, `running`, `turn_started_at` and `status`.
- Optionally carries `inflight`, `queued`, `pending_approval`, `open_requests` and `pending_connection`.
- The fixtures always send this shape, plus `stored_session_id`.

**Fields the open uses**
- `session_id` (the runtime id) and `session_key || resumed`.
- `running` and `turn_started_at`.
- `inflight {user, assistant, streaming, corrections, correction_offsets, display_kind, error, recoverable, status}`.
- `queued {user}`, `pending_approval`, `open_requests`, `todo_state`.
- `info {model, provider, cwd, title, tools, skills, mcp_servers, lazy, running, stored_session_id, profile_name, desktop_contract}`.

**Progress events (for the runtime id)**
- `session.resume_progress {phase:"history", status:"loading"}`.
- Then `{…, status:"complete", message_count}` or `{…, status:"failed", message}`.
- On `failed`: drop the runtime id and resume again on the next send.

**Later timeouts the client does not need to time itself**
- `prompt.submit` ack: 1800 s. A deferred submit acks `{"status":"streaming"}` immediately.
- Transcript hydration on the gateway: 300 s.
- Agent build on the gateway: 600 s.
- After 30 s of agent build: `notification.show {key:"agent-build-slow", level:"info", kind:"agent", ttl_ms:null, text:"Still starting the agent (tool discovery / model setup) — your message will be sent as soon as it's ready."}`, cleared later by `notification.clear {key:"agent-build-slow"}`.
- On failure: a turn error with `error_surface {layer:"runtime", code:"agent_init_failed", retryable:true}`. Treat it as retryable.
- A non-prompt RPC that needs the agent can fail fast with JSON-RPC code 5032 "Hermes is still starting this session…".

### 3.2 `session.activate` (warm reopen in the same app run)
```json
{"session_id":"<runtime id>","cols":96,"omit_messages":true}
```
1. Paint the in-memory cache first, then send this.
2. On "session not found": drop the warm entry and do a cold resume.
3. On a transport error: keep the warm cache on screen.
4. After activate succeeds, run the probe-first tail refresh (§7.6 below).

---

## 4. Open sequence

**0. Warming before the tap (optional)**
- **Finger-down warm:** a finger resting still on a bot row for 100 ms starts the 24-row read. Moving more than 10 px, lifting or scrolling cancels it. The open reuses this flight if it started after the chat's last activity and is under 8 s old, or if it landed under 1 s ago.
- **Stale-refresh pass, after roster changes**
  - Runs at most twice a minute, at least 2 s after the roster settles.
  - Up to 4 stale tails per pass, newest activity first, one at a time, background priority, skipped while the app is backgrounded.
  - Reads 12 rows (`TAIL_REFRESH_ROWS`) and splices them onto the saved tail. If they don't join, reads 24.

**1. Provisional paint from disk**
- Load the saved tail for `(scope, storedId)`, then apply `openWindow` to it:
  - Keep the newest messages whose summed `serverRowSpan` is ≤ 24.
  - If that window starts mid-turn, move its start to the first non-assistant message, as long as at least 12 rows are still kept.
  - If nothing fits, keep only the last message.
- This paint is display-only. It is never merged; it is replaced wholesale. A scope change clears it. An unknown owner never reads an unscoped entry.

**2. Stale hold**
- A tail is stale when `savedAt + 1000 < last_active(ms)`. `last_active` may be in seconds or ms; normalise it.
- Hold a stale tail up to `STALE_HOLD_MS = 300` ms. If fresh rows land first, paint those. If the reconcile comes first, paint the held tail then.

**3. Parallel reads, started together**
- (a) `GET …/messages?profile=P&limit=24&order=latest&include_compacted=true`. `OPEN_PAGE_ROWS = 24`.
- (b) `session.resume`.
- (c) The session record. Do not await it.

**4. `atTurn` cut on the first page**
- Applies only when `limit < 120` and the page came back full (`returned >= pagination.limit` and `returned >= requested limit`).
- Drop leading assistant and tool rows up to the first user or system row, if at least half the page is kept.
- Then rewrite pagination: `returned = limit = kept`, `next_offset = offset + kept`, `has_more = true`.

**5. REST lands**
1. Convert the rows (§6).
2. **Save to the disk cache immediately.**
3. If the screen shows the provisional paint or nothing, replace it.
4. If the page starts after everything on screen, read older pages until they overlap (at most 4, `REFRESH_OVERLAP_PAGE_LIMIT`), then graft (§7.5).
5. If a socket redial's replay is pending, drop the REST result.

**6. Resume lands**
- If it has `inflight` or `queued`: graft the live turn after the REST transcript. Dedupe the in-flight user prompt against a persisted copy.
- Otherwise: keep the REST snapshot untouched.
- Then save the final transcript to disk, minus any pending clarify projections.
- Refuse older-page merges until the open settles.

**7. Failure**
- Nothing painted: show an error state with Retry, and keep the composer.
- A cached paint on screen: fail quietly.
- If REST fails but resume succeeds, the open still counts as working.

**8. After the open**
- Run the background older page (§5).
- Stream live events into the last assistant message.
- A turn's end read waits 1200 ms. A read made since the turn ended is reused for 12 s.

**9. External turns** (another bot, Telegram, or a cron job running the chat)
- Resume shows `running:false`. Check who is working with `GET /api/plugins/hermes-hq-push/sessions/working?profile=P`, which returns `{"sessions":[{profile,id,status,kind}]}`.
- On 404, use a heuristic. The turn counts as still running when either:
  - the newest stored row ends on a tool call or reasoning, and that newest row is under 10 min old; or
  - there is an unanswered prompt under 2 min old.
- While it holds: every 3 s, run a probe tail read and check the ledger again. The header shows "Working…".

---

## 5. Paging older history

**Tail bookkeeping**
- Per `(connectionId, profile, storedId)` keep `{nextOffset, possiblyTruncated}`, in an LRU of 256.
- **Offsets count backend rows**, not converted messages. Use `serverRowSpan` to translate.
- A transient zero-row read never clears a tail already known to be truncated.

**Background completion to 120 rows** (`FULL_PAGE_ROWS = 120`)
- Runs after the open settles, or as soon as the user scrolls up.
- Condition: the tail is truncated and `nextOffset < 120`.
- Read `limit=(120-nextOffset)+1&offset=nextOffset-1&order=latest&include_compacted=true` at background priority.
- The extra row is the **join**: the first page's oldest row.
  - Keep the rows strictly before the join row.
  - If the join row is missing, discard the page (there is a gap).
- Merge with `mergeOlderTranscriptPage`. Skip it if the store already holds older rows.
- Limits: one older page per chat, at most 2 chats, expires 120 s after landing, dropped on memory pressure.

**History-page mode** (scrolling past what is in memory). Each step **replaces** the page; nothing is appended.
1. Take the first message that has a `rowId`.
2. With `history_locator`:
   - Call `locate?row_id=N`.
   - If `offset > 0`, read `order=oldest&offset=max(0,offset-120)&limit=120&include_compacted=true`.
   - Add `&before_offset=offset` if `history_before` is advertised.
3. Without the locator:
   - Read `/messages/around?row_id=<first user row>&limit=120`.
   - If its `offset` is 0, show it. Otherwise read the oldest-order page that ends at that offset.
4. Moving up reads `offset=max(0,page.offset-120)`. Moving down reads `offset=page.nextOffset`.
5. Show "Show newer" (when newer rows exist) and "Return to latest" pills.

**Page validation**
- Reject a page with more than 120 messages, or one whose offset does not advance.
- `olderAvailable = has_older ?: offset > 0`.
- `newerAvailable = has_newer ?: has_more ?: (total ? next<total : returned>=120)`.
- Auto-paging: only a deliberate upward gesture at the top spends a page, and a page's arrival consumes that gesture, so scroll momentum cannot chain pages.

**Live-store bounding**
- Release rows older than the window plus one page of slack, if they have a `rowId`. Rewind `nextOffset` by the backend rows released.
- Never release rows without a `rowId`.
- Window budget weight 1200, minimum 30 messages.

---

## 6. Message model (rows → `ChatMessage`)

```
ChatMessage { id; role: user|assistant|system; parts: [Part]; timestamp? (unix s, earliest);
  rowId?; serverRowSpan? (absent=1); durableComplete? (assistant reached a final text row);
  systemNotice?; asyncResult?; asyncResultKind?("process"); attachmentRefs?: [String];
  reactions?: [{emoji, author:"agent"|"user", at}]; pending?/error?/interim?/hidden?/recovered? (live-only) }
Part = Text{text, timestamp?, sourceRowId?} | Reasoning{text, timestamp?}
     | ToolCall{toolCallId, toolName, args:Map, argsText, result?, isError, timestamp?, completedAt?,
                toolResultMetadata?{inline_diff?, error?, display_payload_ref?},
                unpairedStoredToolResult?, storedResultToolName?}
```
History never produces image or file parts. Images arrive as `attachmentRefs`, inline `data:` parts, or `MEDIA:` links.

### 6.1 Message ids
- `stored-row-{N}-{kind}`, where `N = row_id ?: id` and `kind` is one of `user`, `assistant`, `system`, or `tools`.
  - `tools` is for a tools-only fold, keyed by its first tool row.
- A row with no durable id gets `history-page-{pageSeq}-{index}-{kind}`. These are page-local and never matched across pages.
- Duplicate `toolCallId`s within one message are renamed `"{id}-{messageId}-{index}"`.
- **An assistant turn's id comes from its first assistant row.** The worked example below shows that this is the row that creates the message, i.e. the first row with prose. In the example the tool-only rows are absorbed into the later text row.

### 6.2 The fold, in row order
State: `pendingToolParts`, `pendingToolRows`, `activeAssistantIndex`.

**1. `tool` row**
- A todo result that does not pair with the nearest preceding assistant call: keep it as an unpaired part.
- Otherwise, pair it with the first **unresolved** tool-call part in `pendingToolParts` that has a matching `tool_call_id`. If the row has no id, match on `tool_name`.
  - Set `result = parse(content)`: objects as-is, strings JSON-parsed when possible, otherwise the raw string; blank becomes `""`.
  - Set `completedAt = row.timestamp`.
  - Set `toolResultMetadata` from `display_metadata.tool_result_metadata` plus `display_payload_ref`.
  - Set `storedResultToolName = tool_name ?: "tool"`.
  - Set `isError = display_payload_ref != null && metadata.error`.
- Otherwise, pair it with the newest already-emitted assistant message that has an unresolved matching part, and add 1 to that message's `serverRowSpan`.
- Otherwise it is an orphan: create a tool-call part with `unpairedStoredToolResult=true`.
- Tool ids repeat across turns, so only unresolved parts can take a result.

**2. Other roles**
- Text = `display_content ?: content || text || context || name`.
- `textFromUnknown`: a string is used as-is; an array is concatenated; an object uses `text ?: output_text ?: content ?: message`, otherwise it is JSON-stringified.
- **User text cleanup**
  - Strip the Discord triggering note.
  - Collapse a stored `/skill` expansion back to its invocation.
  - Cut at `--- Attached Context ---`, hoisting any missing `@file:/@folder:/@url:/@image:/@tool:/@terminal:` refs.
  - Drop the `--- Context Warnings ---` tail.
- **Dropped rows:** `display_kind:"hidden"`, and legacy `[Background process … heartbeat #N` user rows.
- **Notice kinds** become `role:"system", systemNotice:true`. The kinds are `model_switch`, `async_delegation_complete`, `process_complete`, `auto_continue`, `personality_switch` and `failed_turn`; iOS adds `scheduled_wake`, `loop_wakeup` and `plugin_card`.

  | Kind | iOS wording |
  |---|---|
  | `model_switch` | "Model changed to {display name}" (fallback "Model changed"). The web says "model changed". |
  | `auto_continue` | "resumed interrupted turn" (iOS draws nothing for it). |
  | `personality_switch` | "personality changed" |
  | `async_delegation_complete` | `display_text`, else "{n} helper(s) finished" from `task_count`, else "Helpers finished". |
  | `process_complete` | Headline from the note, else `display_text`, else "background process finished". |
  | `failed_turn` | The fixed sentence plus the reason from `display_metadata.error` / `error_surface`. |
  | `scheduled_wake` / `loop_wakeup` | `display_text` or `title`, else "Scheduled check" / "Loop wakeup". |
  | `plugin_card` | `display_text` or `text`. |

  An assistant row that is a silent run reads "Nothing to report — this run was silent".
- **User rows**
  - Lift lines matching `^@image:[^\n]*\n?` into `attachmentRefs`, and remove the `[screenshot]` placeholder line.
  - Also lift a leading block of attachment-ref lines (`@file:` etc.).
- **Assistant parts, in order**
  1. `reasoning` = `display_reasoning ?: reasoning || reasoning_content || reasoning_details` (only if it is a string).
  2. Commentary texts, unless equal to the reply.
  3. The reply text, after `MEDIA:` conversion (§9).
  4. One tool-call part per `tool_calls` entry:
     - id = `id || tool_call_id || "stored-tool-{i}"`.
     - name = `name || tool_name || function.name || "tool"`.
     - args = the first non-empty object among `function.arguments` (parsed from its JSON string), `arguments`, `args`, `input`.
     - Attach `hermes_tool_labels` from `tool_call_labels[id]`.
- Text parts get `sourceRowId = rowId`. A row with no parts and no refs is skipped.

**3. Folding**
- An assistant row with **only** tool calls goes to `pendingToolParts` (`pendingToolRows++`).
- The next assistant row with prose:
  - If there is an active assistant message, append the pending tools to it.
  - Otherwise prepend them to this row's parts, with `serverRowSpan = absorbed + 1`.
- If an active assistant message exists, and either it or this row has tool calls, append this row's parts to it: `serverRowSpan++`, timestamp = earliest.
- A user or system row flushes pending tools (into the active assistant message, or a new `…-tools` message) and ends the turn.
- Result: **one assistant ChatMessage per turn**, with parts in the form `[reasoning?, text?, tool…, text?, tool…, text]`.

**4. Post-pass**
- Dedupe generated-image echoes and repeated assistant text.
- Drop empty messages.
- Make tool ids unique.

### 6.3 Worked example
Rows:
```json
[{"role":"user","content":"Run two steps","row_id":40,"timestamp":1790852460},
 {"role":"assistant","content":"","row_id":41,"timestamp":1790852461,"tool_calls":[{"id":"performance-tool-0","type":"function","function":{"name":"terminal","arguments":"{\"command\": \"printf synthetic-step-0\", \"timeout\": 5}"}}]},
 {"role":"tool","content":"{\"stdout\": \"synthetic output\\n…\", \"stderr\": \"\", \"exit_code\": 0}","row_id":42,"timestamp":1790852461,"tool_call_id":"performance-tool-0"},
 {"role":"assistant","content":"Synthetic performance reply.","row_id":43,"timestamp":1790852462}]
```
Messages:
```json
[{"id":"stored-row-40-user","role":"user","rowId":40,"timestamp":1790852460,
  "parts":[{"type":"text","text":"Run two steps","timestamp":1790852460,"sourceRowId":40}]},
 {"id":"stored-row-43-assistant","role":"assistant","rowId":43,"serverRowSpan":3,"durableComplete":true,"timestamp":1790852461,
  "parts":[{"type":"tool-call","toolCallId":"performance-tool-0","toolName":"terminal",
     "args":{"command":"printf synthetic-step-0","timeout":5},"argsText":"{\"command\":\"printf synthetic-step-0\",\"timeout\":5}",
     "timestamp":1790852461,"completedAt":1790852461,"storedResultToolName":"tool",
     "result":{"stdout":"synthetic output\n…","stderr":"","exit_code":0},"isError":false},
    {"type":"text","text":"Synthetic performance reply.","timestamp":1790852462,"sourceRowId":43}]}]
```
Replay fixture: a user row `"…Reply with the single word OK.\n@image:/dispatch-replay-fixture/qa-image.png\n[screenshot]"` becomes text "…Reply with the single word OK." with `attachmentRefs:["@image:/dispatch-replay-fixture/qa-image.png"]`.

### 6.4 System rows and deliveries
- `systemNotice` messages draw as centered timeline rows with no bubble. They never count as authored content.
- `asyncResult` is parsed from `[IMPORTANT: …]` and `[ASYNC DELEGATION …]` envelopes.
- User-role rows from other senders:
  - `Message from <Name> (@handle):` or `[Message from agent 'x']` → a delivery bubble from that bot, with the prefix stripped.
  - `[Cron delivery: Job]`, `Cronjob Response: Job` or `[Cronjob "Job" output …]` → a cron delivery, with the wrapper and footer stripped.
  - `[IMPORTANT:` → a notice.
  - No "Not read yet" label.

### 6.5 Images in history (native M1)
- **`@image:<path>` refs**
  1. Draw a placeholder tile first.
  2. When the row is within one screen of the viewport, lazily and cancellably call `GET /api/fs/download?path=<enc>&profile=<owner>&session_id=<storedId>` at background priority.
  3. Downsample off the main thread to 512 px × density.
  4. Show inline at most 192 dp tall, aspect-fit, corner radius 12. Tap opens a full-screen viewer.
  - Optional: when `media_thumbnail == 1`, use `GET /api/plugins/hermes-hq-performance/media/thumbnail?path=&session_id=&profile=&max_side=480` instead, falling back to download on 415, 422 or 501.
  - On failure, show a tile reading "Couldn't load photo" / "Tap to retry" / the file name. It also retries automatically on reconnect, on return to foreground, and when scrolled back into view.
- **Inline `data:` parts:** parse the parts array (text parts → text, `image_url.url` → image). Decode the base64 off the main thread into a media cache file, and keep only `{mediaKey, width, height}`. A `data:` URI must never enter the transcript cache, the message text or the markdown pipeline.
- **Media cache**
  - Keys: `(gatewayIdentity, profile, path)` for refs, and `(gatewayIdentity, profile, storedId, rowId, partIndex)` for inline parts.
  - LRU, 256 MiB, purged together with the transcript cache.
- **Response too large (over 32 MiB)**
  1. Retry with `limit` halved, down to 1. **[iOS impl]** If `limit` was absent, retry with 60.
  2. If a 1-row page is still too large, retry it with `inline_images=false` and show a "Photo too large to load" tile.

---

## 7. Caches, merges, change broadcasts

### 7.1 In-memory warm cache
- 4 chats or 4 MB of transcript; the visible chat is exempt.
- Prune on memory pressure and when the app is backgrounded.
- A warm hit paints instantly, then sends `session.activate`.
- Provenance `(storedId, scope, lineageRoot)` must match. Otherwise hold the cached prefix back until the refresh lands.

### 7.2 Disk tail cache (native M1)
- **Path:** `files/transcripts/<accountKey>/<profile>/<storedId>.json`. `accountKey` = hash of `(gateway origin+path, username)`. The web key equivalent is `[connectionId="ios-direct", profile||"default", storedId]`.
- **Contents:** the newest **40** messages, as `{messages, savedAt(ms), partial?, stale?}`. Entry cap **256 KiB**.
- **If an entry is over the cap:** step down to 40 → 8 → 3 → 1 messages. If even 1 does not fit, store a `partial` copy:
  - Newest ≤3 messages.
  - Text capped at 8000 chars, halved down to 250, each cut ending with `"\n\n… _Shortened offline copy. Reconnect to load the rest._"`.
  - Tool calls kept without args or result; result becomes `"Output left out of the offline copy."`.
  - At most 24 parts.
  - Used only to restore after an offline cold launch.
- A newer tail that cannot be stored never deletes the older one; the older one is marked `stale`.
- **Store only backend-truth messages.** Reduce tool results to the collapsed projection (≤64 nodes / 8192 chars) plus `display_payload_ref`. **No image bytes.**
- **Capacity:** 64 entries, 16 MiB total. LRU by read or write. Never evict the chat on screen. Keep the 8 most recent entries decoded in memory.
- **Writes:** debounced 100 ms, coalesced per chat, atomic replace, off the main thread, flushed when the app is backgrounded.
- **When to write:** after every authoritative REST page lands, after the final reconcile, and after a stale or warm refresh.
- **On read:** rename duplicate `toolCallId`s.
- **Invalidation**

  | Event | Action |
  |---|---|
  | Session deleted | Drop every scope's entry for that id. |
  | Failed resume / not found | Drop that scope's entry only. |
  | Profile renamed | Re-key the entries. |
  | Sign-out | Purge; a reset flag is set first. |
  | Gateway removed | Delete that owner's entries. |
  | `savedAt + 1000 < last_active(ms)` | Mark stale (the entry is not deleted). |

- **Cold-launch restore** applies only if `/api/config` `display.resume_last_session == true`, the last screen was that chat, the owner and profile match, there is no deep link and no auth rejection, and the entry holds 1–40 valid messages. It is read-only until live data arrives.

### 7.3 Merge algorithms (normative)

**`spliceTail(saved, fresh)`**
- Find the first fresh message whose `rowId` exists in `saved` with the **same** `serverRowSpan`.
- Result = `saved[0 until thatIndex] + fresh[joinIndex..]`.
- Return null when:
  - there is no join; or
  - the saved rows before the join cover fewer backend rows than the fresh rows before it; or
  - any kept saved message is `pending`.

**`mergeOlderTranscriptPage(existing, older)`**
- For each older message, anchor it in `existing` by `rowId`, then by `id`.
- Insert non-anchored messages before the next anchor, or after the last anchor, or at the start.
- Return the **same reference** when nothing is new. Never merge into an empty store.

**`graftRefreshedTailOntoBackfill(fresh, previous)`**
- anchor = the first fresh message with a `rowId`. Then, in order:
  1. If the anchor is `previous[0]`, take fresh.
  2. If every previous row before the anchor has a smaller `rowId`, keep that prefix + fresh, minus any page-local unstored rows the page emits again.
  3. If fresh covers every on-screen row, take fresh.
  4. Otherwise merge by ascending `rowId`, with fresh winning. Unstored rows travel with the next stored row; trailing unstored rows go last.
- If the page shares no `rowId` with the screen (a compaction rewrite or a different session), replace the screen with it.
- Then run `retainCompletedTurnTools`: keep finished tool parts of the last turn that a text-only refresh left out.

**Reference preservation**
- If the result is equivalent to what is shown, keep the old list and objects, so nothing recomposes.
- In Compose, use stable keys = message id.

### 7.4 Refresh probe for an open chat (`readChangedTail`)
1. If the last sync left exactly what is shown now, or it was under 5 s ago with the same newest row:
   - Read `limit=1&order=latest&include_compacted=true`.
   - If `order` echoes `latest` and the newest row's signature is unchanged, **stop**.
   - Signature = `"{rowId}:{utf8 length of JSON}:{FNV-1a of JSON}"`.
2. Otherwise read `limit=24` (`SMALL_TAIL_ROWS`). Accept it if fewer than 24 rows came back, or if any row id is already held. Otherwise read the 120-row page.
3. Keep this sync memo for at most 64 chats.

### 7.5 Change broadcasts
Wire:
```json
{"jsonrpc":"2.0","method":"event","params":{"type":"sessions.changed","session_id":"","payload":{}}}
{"jsonrpc":"2.0","method":"event","params":{"type":"cron.changed","session_id":"","payload":{}}}
```
- The payload says **nothing** about which chat or profile changed.
- `sessions.changed` fires at most every 2 s (a server-side trailing floor), including while any served profile streams.
- `cron.changed` follows the jobs-file mtime, which also moves on every scheduler tick.
- `gateway.ready.change_events: true` means the gateway broadcasts these. Without it, poll instead: the open chat every 10 s while on screen.

**Native hub.** Each `sessions.changed` marks three throttles dirty. Every throttle works the same way: run at once if its gap has passed, otherwise one trailing run at `lastRun + gap`; never stack runs.

| Throttle | Gap | Rules |
|---|---|---|
| Open chat | 10 s | Only while the chat is on screen and the app is in the foreground. Not while its own turn runs; that read happens 1200 ms after the turn ends, and a read since the turn ended is reused for 12 s. Pause during a typing burst (1.5 s quiet). Runs `readChangedTail`. |
| Sessions list | 10 s on screen (full read) / 45 s off screen | Off screen, probe first (`recents_limit=1&cron_limit=1&messaging_limit=1`) and read in full only if the fingerprint changed. Nothing while backgrounded. |
| Live statuses (`session.active_list {}`) | 5 s while a turn runs on this device, else 15 s | One request in flight at a time. |

- The bots roster does **not** refresh on ticks; it keeps its own poll.
- Chats that are not open: nothing happens on a tick. The stale-refresh pass covers them.
- `cron.changed`: refetch only while a cron surface is visible; otherwise mark it dirty and refetch on show. Backstop poll every 5 min.
- Coalesce identical in-flight GETs, with a 3 s share window for reconnect refreshes.

---

## 8. Tool calls: compact display

**Device-local settings**
- Tool Call Style: `rows` (default), `bubbles`, or `header` ("In Header").
- Tool Calls After Reply: `show` (default, "Keep") or `hide` ("Hide"). This setting is hidden when the style is In Header.

### 8.1 Classes (iOS `ToolPresentation`)
- **Card tools** draw their own block in place and are never part of a run:
  - `clarify`, `delegate_task`, `image_generate`, `manage_catalog`, `manage_connections`.
  - File edits: `edit_file`, `patch`, `write_file`.
- **Silent tools:** `react_to_message`, `todo`, `todo_list`.
- **Run tools:** everything else. These are the **steps**.
- **Reasoning parts with text** are steps too (the Thinking/Thought row) when `display.show_reasoning` is on (default true).
- A **run** is a sequence of consecutive run-tool parts. Runs separated only by silent parts (empty text, hidden reasoning) chain into one run.
- Keep turn order. "read, edit, read" draws a run row, then the edit card, then a second run row.

### 8.2 Run summary wording
Categories:

| Tools | Category |
|---|---|
| `read_file`, `search_files`, `list_files` | explore |
| `terminal`, `execute_code` | run |
| `web_search`, `session_search_recall` | search |
| `web_extract` | read |
| `browser_navigate` | browse |
| other `browser_*` | interact |
| `vision_analyze` | analyze |
| `delegate_task` | delegate |
| file edits | edit |
| anything else | other |

| Category | Past / Present | Noun |
|---|---|---|
| edit | Edited / Editing | file(s) |
| explore | Explored / Exploring | file(s) |
| search | Searched / Searching | query/queries |
| read | Read / Reading | page(s) |
| browse | Opened / Opening | page(s) |
| interact | Performed / Performing | browser action(s) |
| analyze | Analyzed / Analyzing | image(s) |
| run | Ran / Running | command(s) |
| delegate | Delegated / Delegating | task(s) |
| other | Used / Using | tool(s) |

Rules:
- One clause per category, in the table order above.
- **A single item names its target:** a file basename, `“query”` in curly quotes, a host, or the command (the command only while live). Otherwise use a count, e.g. "Ran 3 commands".
- Join clauses with ", " and lower-case every clause after the first.
- Failures add "N tool call(s) failed".
- While live, the pending call's category uses the present tense.
- Format: `"{summary} · {N}s"` when a duration is known. That is live turns only; history has no durations.
- **Failure test:** `isError`, `success==false`, `ok==false`, or an error message in the result — unless `success` or `ok` is true.

### 8.3 Rows style (default)
- One quiet row per run: glyph (thinking / terminal / file / explore / other) + summary + chevron.
- Tapping expands an inset with one row per call.
  - A run of one opens the step sheet directly.
  - A failed step shows the trailing meta **`Failed`**.
  - Running steps shimmer and are disabled.
  - No `+A −R` counts on file rows. You may compute them from the diff as an improvement.
- **Reasoning row label:**
  - "Thinking" while live.
  - "Thought for {elapsed}" when timed.
  - "Thought briefly" if under 1 s.
  - "Thought" when there is no duration, i.e. in history.

**Bubbles style**
- One bot bubble per run, one line per call: emoji + words.
- A terminal or code command shows in a code block headed "Shell" or "Python".
- Only the latest 8 lines show, with a "⋯ N earlier steps" line to reveal the rest.

**In Header style**
- No steps in the transcript. The status line under the bot name shows the current step; tapping it lists the steps.
- No Thought rows at all.

**After Reply = Hide**
- `stepsState`:
  - `working` while the turn runs.
  - else `failed` if the last failed call has no non-empty text after it.
  - else `done`.
- When `done`, hide the step blocks unless the user picked **Show Steps** from the reply's long-press menu. This choice lasts for the session only.
- A failed step stays visible.
- Animation for steps seen working: fade 200 ms (opacity 1→0, scale 1→0.97), then remove them all in one layout change, and slide the remaining content over 380 ms with `cubic-bezier(.3,.1,.2,1)`.
- History that loads already done is hidden with no animation.

**Step sheet sections, in order**
1. Command (terminal), or Input (non-file tools with non-empty args).
2. Output / Error output (stdout / stderr), or Output / Error (detail).
3. Exit code (only if non-zero).
- With a `display_payload_ref`, page the content through `/content/preview` 20000 codepoints at a time. Copy uses `/content`.
- Collapsed rows read only a bounded projection: results ≤64 nodes / 8192 chars, args ≤32 nodes / 4096 chars.

### 8.4 Card tools
- **Settled without a result** (`result == null && completedAt != null`): every card falls back to the **generic step**.

**Dispatch order for each tool part**
1. `todo` / `todo_list` → see §8.5.
2. `terminal` running `hermes -p <agent> chat … -q "Message from…"` → a "Messaging/Messaged <agent>" notice.
3. A successful `react_to_message` → nothing.
4. A card tool → its card.
5. Otherwise → the generic step.

**File edits** (`edit_file` / `patch` / `write_file`)
- A standalone step row with the file glyph. Title: "Editing app.ts" → "Edited app.ts", using the basename of `path` / `file` / `filepath`.
- Show the row even when there is no diff.
- **Details sheet:** title = the step title; subtitle = the full path if it differs. Show the diff if it is ≤20000 chars; otherwise a "Changes" plain-text section paged 20000 chars at a time.
- **Where the diff comes from**
  - History: `display_metadata.tool_result_metadata.inline_diff`.
  - Live: `tool.complete` payload `inline_diff`.
  - Fallback: `result.inline_diff ?: result.diff`.
- **Diff cleanup**
  1. Strip ANSI escapes and a leading `┊ review diff` line, then trim.
  2. Drop everything before the first `@@`: blank lines, `diff --git`, `index `, `--- `, `+++ `, `similarity `, `rename `, `new file`, `deleted file`, and the `a/path → b/path` line.
  3. A line starting with `+` (not `+++`) is added; `-` (not `---`) is removed; anything else is context. Strip the one-character marker.
  4. Draw added lines on a green tint and removed lines on a red tint, monospace, horizontal scroll, no wrapping.

**`clarify`**
- Answered: a Q&A card. For each response, the question ("?" glyph) then the answer ("A" glyph).
  - Multi-select answers are joined with ", ".
  - A blank answer reads *No answer* if `status:"unanswered"`, else *Skipped*.
- Falls back to the generic step if the result has no `responses` array.

**`delegate_task`**
- One row per task.
- Goal: `args.tasks[].goal`, else `args.goal`, else `"Task N"`.
- From `result.results[i]`:
  - `status` of `""`, `ok` or `completed` → done (check mark); anything else → failed.
  - `summary` is the activity line; also show `model` and `duration_seconds`.
- `result.status:"dispatched"` with `result.goals[]` → parked rows (grey dot).
- Falls back to the generic step on `isError`.

**`image_generate`**
- Live: a frame at the requested aspect. `args.aspect_ratio` is `landscape` 16:9 (default), `square`, or `portrait` 9:16. Show a placeholder labelled "Rendering image".
- Settled: the image from `result.host_image ?: result.image`, sized from `result.pixel_size` `"WxH"`.
- A failed generation → the failed generic step.
- If a good path fails to load → the link "Open image: <name>".

**`manage_catalog` / `manage_connections`** → the generic step in M1.

### 8.5 Silent tools (native M1)
- A successful silent call is **dropped from runs entirely**. It does not count in the summary, and a run left empty draws nothing.
- A failed silent call (**including todo**) draws the failed generic step:
  - Glyph *other*.
  - Title "Used 1 tool, 1 tool call failed".
  - Meta `Failed`.
  - Sheet shows Input + Error.
  - Inside a run, it becomes a step row and the run header gains ", 1 tool call failed".

---

## 9. Markdown (M1 subset; Android equivalent of cmark-gfm)

### 9.1 Preprocessing
Applies to prose only; never inside code fences or inline code.
1. **Strip reasoning-tag blocks:** `<think>`, `<thinking>`, `<reasoning>`, `<thought>`, `<reasoning_scratchpad>`, `<scratchpad>`, `<analysis>`, at block boundaries.
   - An unclosed opening tag hides the rest only while streaming (when it sits on its own line), or once settled when it opens the reply.
   - Copy, Share and accessibility also leave these blocks out.
   - A text part that is only thinking draws no bubble.
2. **Strip `[Preview:…](#preview…)` markers.**
3. **Clean up fences:** normalise fences and **drop empty fences**.
4. **Convert `MEDIA:` directives:** `MEDIA:/path/file.ext` (bare, or quoted with `` ` `` `"` `'`) becomes `[Kind: name](#media:<encodeURIComponent(path)>)`.
   - Bare matches shed trailing `.,;:!?`.
   - Only plausible paths convert: one with a separator, or a dot followed by content.
   - Kind comes from the extension: image, video, audio or file.
5. **Repair unclosed markdown at the tail** while streaming.
6. **Disable smart punctuation** (`--` and quotes stay exactly as typed).

### 9.2 Rendering rules

| Feature | Rule |
|---|---|
| **Single newline in prose** | **Hard line break** in paragraphs, list items and blockquotes; never inside code. |
| Paragraph spacing | Paragraph gap between blocks; none above the first block or below the last. |
| Emphasis, strong, strikethrough | Supported (GFM). |
| Inline code | Monospace 0.9em, radius 6, forced LTR. Tap to copy, in user bubbles. |
| Fenced or indented code | Card with a language label and Copy. **No syntax highlighting in M1.** Horizontal scroll, no wrapping. |
| Headings | h1 1.25em, h2 1.125em, h3–h6 1.0625em of the 17sp body. Weight 600, line height 1.3, letter-spacing −0.01em, 1.1em above (not on the first block), 0.35em below. |
| Lists | Nested lists, ordered lists with a start number, read-only task checkboxes. |
| **Bare URL autolink** | Applied after parsing, to text nodes only, not inside links or code. Regex: `` https?://[^\s<>"'`*]+[^\s<>"'`*.,;:!?] ``. Also peel off a trailing `)` or `]` the URL did not open. Full-width punctuation `。，、；：！？（）「」『』【】《》〈〉` ends a URL. Escape `_` and `~` inside bare URLs before parsing. |
| Links | Open externally. |
| `#media:` links and filesystem hrefs (`/…`, `file://`, `~/`, `C:\`) | Image kinds → inline image. Others → a file chip that downloads via `/api/fs/download`. |
| Blockquote | 2dp leading bar, secondary colour, italic. |
| GFM alerts | A blockquote starting `[!note\|tip\|important\|warning\|caution]` (case-insensitive) plus one newline becomes a callout. Radius 8, with a 13sp semibold title: Note (blue), Tip (green), Important (violet), Warning (amber), Caution (red). |
| Tables | Horizontal scroll. Muted header, 13sp cells, 6×10 padding. An "Expand Table" sheet when it overflows. Copy as TSV. |
| `---` | **12dp of empty space, no rule.** |
| `![alt](src)` | `https:` or `data:` → inline zoomable image, max 192dp tall. A file path → media fetch. `alt` is the accessibility label. |
| Out of M1 | Math: `$$` / `\[` blocks show their TeX source in monospace, and `$x$` stays literal. Mermaid and SVG fences render as plain code. Artifact cards → plain code. Raw HTML is literal text, except `<br>` variants become a line break. Footnotes are literal text. Session refs are plain text. |

**Limits**
- Text over 200,000 chars → plain text, chunked by 200 lines.
- These shapes also fall back to plain text:
  - nesting deeper than 32;
  - list indent over 128;
  - more than 500 emphasis delimiters, or more than 1000 `[` or `<`, in one paragraph;
  - a run of one character longer than 1000 (`*` or `_` longer than 256 outside fences).
- A render error → plain text for that message only.

### 9.3 User bubbles
- Inline markdown only: bold, italic, strikethrough, inline code, links, bare https links, and fenced code as a code card.
- **Line-level constructs stay exactly as typed**: headings, lists, quotes, tables, rules, HTML, indented code. Escape their markers and turn leading spaces into no-break spaces.
- Shortcut: text with none of `*`, `_`, `~`, a backtick, `[` or `http` is drawn as plain text.
- `@file:` and `@url:` refs → chips. `@image:` refs → the thumbnail row.

### 9.4 Bubble essentials
- **Day break** before the first timed message, on a local date change, or after a gap of 30 min or more. Labels: "Today 9:14 AM", "Yesterday …", "Sep 26 9:14 AM" (year added when not this year).
- **Runs** = the same sender, each message ≤300 s after the previous one.
- **Time is shown only on the bubble that ends a run.** Each prose bubble carries its own text part's timestamp.
- Each prose text part of a reply is its **own** bot bubble.
- Only the newest reply gets the action row: Copy · Read Aloud · Regenerate · More.
