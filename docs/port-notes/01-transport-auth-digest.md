# Hermes HQ: transport and auth digest for the Android port

**Sources.** I read `docs/spec/01-transport-auth.md` in full, plus `docs/spec/1x-questions.md` §0.2 and §2, which supersede 01's D1. I checked the Swift in `HermesKit/Net/` (GatewayAddress, GatewayAuth, SignInFlows, SignInService, NousProtocol, NousSignIn, AccountProbe, ClientHello, ClientActivity, RPCFrame, GatewayConnection, ConnectionSupport) and `HermesKit/Cloud/` (PortalAuth, HermesCloudClient). Where the Swift has moved past the spec, it says **[Swift]**.

**Gateway.** The gateway is `hermes serve`'s FastAPI server. It has REST under `/api/` and JSON-RPC on `/api/ws`. Every gateway a phone can reach is "gated" (`auth_required: true`).

---

## 0. Scope for the first Android release

| Item | First release? | Notes |
|---|---|---|
| A. Password / cookie session (`basic`) | **Required** | §4 |
| B. Sign in with Nous (native PKCE, loopback redirect) | **Required** | §5 |
| F. Own-login (self-hosted OIDC through the same native PKCE flow) | Optional, cheap | Same code as B with another `provider` |
| Token / bearer field | **No** (D2) | Gated gateways refuse the legacy token. §3 |
| Tailscale admission (block tailnet-only `http://` while Tailscale is off) | Required | §2.4 |
| The "Connect" path (`hermes-hq-connect` script → `hermes-hq-edge` behind Tailscale Funnel) | Required for compatibility | Not a separate auth mode. It is mode B through a filtering proxy. §6 |
| Hermes Cloud (Nous Portal OAuth + MCP agent management) | Optional, later | Signing in to a Cloud agent is plain mode B on its `dashboardUrl`. §7 |
| Cloudflare Access service-token headers, SSH tunnel | Later | §3 notes |
| QR / connect-link handling | Not in M1 (D5) | Format in §2.3 |
| Approval / clarify UI | Not in M1 | Follow the M1 rule in §11 until the UI exists |

---

## 1. Saved account model and persistence

- An account is **(gateway URL, username)**.
- **Account key:** `lowercase(scheme)://lowercase(host)[:port][path]`, with trailing `/` removed, then `"\n"`, then the username.
- **Fields:**
  - `url`: normalised. It may carry a reverse-proxy path prefix.
  - `username`:
    - Password accounts: the typed name.
    - Nous accounts: `"nous:" + user_id`. Show the user "Nous account", never the id.
  - `label`: optional, trimmed, at most 60 characters. Blank means show the host.
  - `provider`: password provider name, e.g. `"basic"`.
  - `cookies` (password accounts): list of `{name, value, domain, path, expires (epoch s, optional), secure, httpOnly?, sameSite?}`.
  - `nous` (Nous / own-login accounts): `{accessToken, refreshToken, expiresAt (epoch s, 0 = unknown), userId, obtainedAt (phone clock, epoch s, optional), provider (null = "nous")}`.
- **Password is never persisted.** It lives in memory for one login only.
- **Stored blob:** `SavedAccounts {current: key?, accounts: [Credentials]}`, most recent first. Delete the item when the list is empty.
- **Serialisation:** every read-modify-write goes through one serial executor.
- **Persistence errors:**
  - `keychain-locked`: storage unavailable before first unlock. Retry later; never treat it as a sign-out.
  - `keychain-unreadable`: the blob doesn't decode.
  - `keychain-unavailable`: anything else.
- **Signed-out flag:** `hqnative.vault.signedOut = true` when a sign-out's delete failed. Restore then treats the current account as signed out and retries the delete.
- **iOS-only, and the Android equivalent:**
  - iOS uses a Keychain item: service `ai.hermes.hqnative.gateway`, account `primary`, `WhenUnlockedThisDeviceOnly`. Nous rotations need `AfterFirstUnlock` so a background rotation is saved.
  - **On Android:** encrypt the JSON blob with an Android Keystore AES-GCM key (no user-auth requirement, so a background rotation can be written) and store it in DataStore or a file in `noBackupFilesDir`.
  - Exclude it from Auto Backup (`android:allowBackup` / `dataExtractionRules`), so a restored backup can never replay a spent refresh token.
  - Direct Boot is the analogue of "locked before first unlock". If you only use credential-encrypted storage, `keychain-locked` cannot occur.

---

## 2. Gateway address

### 2.1 Typed-text normalisation (`GatewayAddress.normalizeTyped`)

1. Trim the text.
2. If it starts with `^[A-Za-z][A-Za-z0-9+.-]*://`, lowercase **only the scheme**.
3. Otherwise extract the host: either `[...]`, or the text up to the first `/`, then up to the first `:`, then strip anything after `?` or `#`.
4. Prepend `http://` if `cleartextAllowed(host)`, else `https://`.

**Probe trigger** (when to run §8's probe): only when the text matches `^(https?://)?[^\s/]+\.[^\s/]+` (case-insensitive). Probe 600 ms after typing stops and immediately on blur. Apply an answer only if the field still holds exactly the text that was asked about.

### 2.2 Validation (`validated`, on every sign-in and probe)

- The URL must parse, with:
  - no userinfo, no query, no fragment;
  - a non-empty host;
  - scheme `http` or `https`, and the text literally begins with `scheme://`.
- Failure gives `invalid-url`.
- `http` is allowed only if `cleartextAllowed(host)`, else `insecure-url`.
- **Stored form:** `scheme://` + authority lowercased + path as typed, all trailing `/` trimmed.

**`cleartextAllowed(host)`** (lowercase, strip `[]` and a trailing `.`):

- IPv6:
  - `::1`
  - `fe80::/10` (first hextet `& 0xffc0 == 0xfe80`)
  - `fc00::/7` (first hextet `& 0xfe00 == 0xfc00`). This covers Tailscale `fd7a:115c:a1e0::/48`.
- IPv4 dotted-quad: `127/8`, `10/8`, `172.16/12`, `192.168/16`, `169.254/16`, `100.64/10` (second octet `& 0xc0 == 64`).
- Any other all-digits-and-dots text is **false**.
- Names: `localhost`, `*.local`, `*.ts.net`, `*.home.arpa`, `*.internal`, `*.lan`.
- Note: the spec also lists single-label names, but the Swift code does **not** allow them.

**Android:** set `network_security_config` to `cleartextTrafficPermitted="true"` and enforce the rule above in code. Like ATS, the config cannot express `100.64/10`.

### 2.3 Request URL builder (`endpoint(base, path, query)`)

- `path` must:
  - start with `/`, and not with `//`;
  - contain no `\`, CR, LF, or any scalar below 0x20.
- Result = `base + path`. Then check that:
  - host and port equal the base's;
  - there is no userinfo;
  - the standardised path starts with `base.path + "/"`, which keeps requests under a proxy prefix.
- Extra query items are appended, with **literal `+` re-encoded as `%2B`** (the gateway decodes `+` as a space).

**Connect link / QR (not handled in M1):**

- Format: `hermes://connect?url=<percent-encoded https URL>`.
- Accept only if:
  - the inner URL is `https`;
  - the host contains a `.`;
  - there is no userinfo, query or fragment;
  - the path is empty or `/`;
  - it is at most 300 characters.
- Store it as `https://<host lowercased>[:port]`. It **only prefills** the form and never signs in.
- Do not claim the `hermes` scheme. iOS uses `hermeshq-native`; pick an Android-specific scheme or App Link later.

### 2.4 Tailscale admission

- **Tailnet-only** means the URL is `http://` **and** the host is in `100.64/10`, in `fd7a:115c:a1e0::/48`, or ends in `.ts.net`.
- **Tailscale is up** when a tunnel interface holds a tailnet address. On iOS that is `utun*`; cellular `pdp_ip*` CGNAT addresses don't count.
- If the gateway is tailnet-only and Tailscale is not up, send **nothing** (no cookie, ticket or password). Fail with `tailscale-off`. For sockets also emit `{state:"socket-failed", reason:"tailscale-off"}`.
- HTTPS gateways are never blocked.
- **[Swift]** A dial re-checks every 300 ms for up to 3 s before calling it off, because the tunnel interface comes back a beat after the app does.
- **Android:** use `NetworkInterface.getNetworkInterfaces()`, looking for `tun*` with a 100.64/10 or fd7a:115c:a1e0:: address. Alternatively use `ConnectivityManager`: a network with `TRANSPORT_VPN` whose `LinkProperties` hold such an address.

---

## 3. Auth modes overview

| Mode | REST credential | WS credential |
|---|---|---|
| A. Password | Cookie jar (`hermes_session_at`, `hermes_session_rt`, `hermes_session_provider`) | `?ticket=` |
| B. Nous (and F own-login) | `Authorization: Bearer <access_token>`, cookies **off** | `?ticket=` (no bearer on the upgrade) |
| Legacy token (`X-Hermes-Session-Token`, `?token=`) | Only when `auth_required == false` (loopback only). Gated gateways reject it. | — |

- **D2:** no token field. If one is ever added:
  - `auth_required == false`: send `X-Hermes-Session-Token: <t>` on REST and `?token=<t>` on WS.
  - Otherwise refuse with "This gateway signs in with Nous or a password."
- **Server-side alternatives the client should NOT use:**
  - gated `?token=<access token>` on WS;
  - the ticket subprotocol `Sec-WebSocket-Protocol: hermes-gateway-v1, hermes-gateway-ticket.<t>`.
- **Public routes on a gated gateway:** `/api/health`, `/api/status`, `/api/auth/providers`, `/auth/native/{authorize,token,refresh}`, `/auth/password-login`, `/auth/logout`, among others. Behind the edge (§6) only `/api/health` and `/api/status` are public.
- **[later] Cloudflare Access:** send `CF-Access-Client-Id` and `CF-Access-Client-Secret` on **every** request and WS handshake to that gateway, and nowhere else.
  - The probe reads a 3xx to `*.cloudflareaccess.com` or to `/cdn-cgi/access/` as "behind Access".
  - Browser sign-in then needs an in-app WebView that injects the headers on main-frame requests to the gateway origin.
- **[later] SSH:** the address is a local forwarded port (`http://127.0.0.1:<19119+>`), and the bearer is the run token read from Hermes's page.

---

## 4. Mode A: password sign-in (cookies)

**Typed sign-in.** One attempt per tap, never auto-retried. Per-request timeout 15 s. Every call sends `Accept: application/json` and `Content-Type: application/json`, with no auto-refresh.

1. **Fresh transport.** New OkHttp client with an empty in-memory `CookieJar`; cancel everything in flight.
2. **`GET /api/auth/providers`.** Expect `{"providers":[{"name":"basic","display_name":"…","supports_password":true}, …]}` (`display_name` may be missing). Take the **first** entry with `supports_password: true`.
   - 404: `GET /api/status`. If it is 200 with a string `version`, fail `gateway-outdated`; else `not-hermes`.
   - No password provider: `no-password`.
3. **`POST /auth/password-login`** with body `{"provider":"basic","username":"…","password":"…"}`.
   - **200** `{"ok":true,"next":"/"}`. The body must be a JSON object; its contents are ignored. The response also sets cookies:
     - `hermes_session_at` (Max-Age = access TTL, 12 h default);
     - `hermes_session_rt` (30 days);
     - `hermes_session_provider`.
     - Naming: `__Host-<name>` over HTTPS at `/`, `__Secure-<name>` under a path prefix, bare over HTTP.
     - All are HttpOnly and SameSite=Lax, plus `Secure` on HTTPS.
   - **Errors:**
     - 401 `{"detail":"Invalid credentials"}`
     - 404 `Unknown provider`
     - 429 `{"detail":"Too many login attempts. Try again shortly."}` (10 per 60 s per peer IP)
     - 503 provider unreachable
     - 400 provider mismatch
4. **`GET /api/auth/me`.** Verified (D4) means **2xx whose body parses as a JSON object**. Read nothing inside it; decode all fields as optional.
   - Non-JSON 2xx: `not-hermes`.
   - JSON that isn't an object: `gateway-error`.
   - 401/403: refusal (see §10 [kept-session]).
   - 3xx is not followed and is reported as `Gateway HTTP 3xx`.
5. **Save** `{url, username, provider, cookies = jar cookies for url}` and drop the password. Then fetch an **early ws-ticket** (§9).

**Launch restore.** Whole budget **7 s**.

- Load the saved cookies into a fresh jar, then send exactly **one** `GET /api/auth/me` with no auto-refresh. The server renews an expired access cookie from the refresh cookie on that same request and answers with new `Set-Cookie` headers.
- Refused (Hermes-written 401/403): clear the jar and keep only `{url, username, provider}` for a prefilled form. Code `session-ended`.
- Network error or 5xx: show the offline screen with auto-retry and keep the credentials.
- **[Swift]** A successfully minted ws-ticket also counts as verification.

**Keeping the session alive.**

- The server rotates cookies itself: accept every `Set-Cookie`.
- Persist when a response carries `Set-Cookie` **and** the name+value set changed, and only for a verified, not-rejected session. That covers REST, downloads, the WS upgrade and the ticket. Also persist when the app goes to the background.
- **401 mid-session:** run `refreshCookies()` as a single flight per sign-in.
  1. `GET /api/auth/me` (no auto-refresh). 200 means the session is fine: persist and retry the request once.
  2. Network error: rethrow and forget nothing.
  3. Refused: if the stored cookies differ from the jar, install the stored ones and ask `/api/auth/me` once more.
  4. Still refused: **session ended**. Mark it rejected (later refreshes fail fast), strip cookies from storage but keep url and username, and emit `auth-rejected`.
- A request is retried at most once after a 401. `/api/auth/providers` and the restore's `/api/auth/me` are never retried.

**Sign-out.**

- Within 6 s in total: push unregister, then `POST /auth/logout {}` (5 s timeout).
- Real Hermes answers 302 (not followed), so `revoked=false`. That is fine: `basic` sessions are stateless.
- Then wipe the account locally. The next most recent account becomes current.

---

## 5. Mode B: Sign in with Nous (RFC 8252 native PKCE through the gateway)

The gateway is the authorization server for the app and the OAuth client towards Nous Portal. **The app never talks to Portal for gateway sign-in.**

**Sequence.** Use a fresh cookieless client with a 15 s per-request timeout.

1. **Admission check** (§2.4).
2. **`GET /api/status`.** It must be 200 JSON containing an `auth_required` key.
   - 429: `rate-limited`.
   - 400 with `Invalid Host header`: `host-rejected`.
   - Anything else: `not-hermes`.
   - Choosing the provider:
     - `auth_providers ∋ "nous"` **and** `auth_flows ∋ "native_pkce"`: provider `"nous"`.
     - Otherwise, if `auth_flows ∋ "native_pkce"`: `GET /api/auth/providers` and take the first entry whose `name` is not `nous` and whose `supports_password` is not true. That is own-login.
     - Otherwise `nous-unavailable`.
3. **PKCE**, new for each attempt:
   - verifier = base64url(64 random bytes), no padding (86 chars);
   - challenge = base64url(SHA-256(ASCII verifier)), no padding;
   - `state` = base64url(32 random bytes).
4. **Start the loopback listener first**, then start waiting on it, and only then open the browser. The redirect is `redirect_uri = "http://127.0.0.1:<port>/callback"`.
   - Use the IPv4 literal. **Never `localhost`** (Hermes rejects it). `http://[::1]:port/…` is also accepted by the server.
5. **Open the browser** at:
   `<url>/auth/native/authorize?provider=nous&code_challenge=<C>&code_challenge_method=S256&redirect_uri=<R>&state=<S>`
   - **[Swift] Strict query encoding:** names and values keep only `A-Za-z0-9-._~` and everything else is percent-encoded, so `redirect_uri` is fully `%3A%2F%2F`-encoded. Reason: proxies' exploit filters refuse `=http://`, and the gateway reads `+` as a space.
   - Always send `provider` (own-login sends its own name).
   - Share the system browser's cookies (not ephemeral), so an existing Portal login is reused.
6. **Server checks** (for diagnosis):
   - method must be `S256`;
   - `redirect_uri` must be canonical `http://127.0.0.1[:port]/…` or `http://[::1][:port]/…`;
   - pending TTL 600 s; at most 8 pending per IP and 256 globally, else 503;
   - the server sets PKCE cookie `hermes_session_pkce` and 302s to Portal.
   - After Portal it 302s to `http://127.0.0.1:<port>/callback?code=<gw_code>&state=<S>`. The one-time code lives 120 s.
7. **Listener receives the callback.** It answers an HTML "Signed in" page and settles with `{code, error, iss, state}` from the query. Compare `state` in **constant time**: a mismatch or absence is `nous-failed`.
   - User closed the browser before settling: `nous-cancelled` (empty message).
   - Wait timeout of 600 s: `timeout`.
8. **`POST /auth/native/token`** with `{"code":"<gw_code>","code_verifier":"<V>"}`.
   - 200: `{"access_token":"…","refresh_token":"…","token_type":"Bearer","expires_at":<epoch s>,"provider":"nous","user_id":"…"}`.
   - Any failure is 400 `{"detail":"Invalid or expired authorization code."}`. The code is consumed on every path.
9. **Parse the answer** (`NousGatewayProtocol.answer`):
   - **200:** requires a non-empty `access_token`, a `user_id` (string or number, non-empty), and `provider` equal to the requested provider.
     - Nous requires a non-empty `refresh_token`. Own-login may have an empty, null or missing one; then `canRenew = false`.
     - `expires_at`: a number in [0, 1e12], else 0.
     - `obtainedAt = now`.
     - Any other 200 shape is treated as `unavailable(502)`.
   - **400/401/403 that Hermes wrote** (§10): `refused(error ?? (403 ? "not_authorized" : "session_expired"))`.
     - `not_authorized` maps to `not-owner` ("This Nous account isn't allowed…").
     - Any other refusal maps to `nous-failed`.
   - **400/401/403 not written by Hermes:** `blocked`.
   - **429:** `rate-limited`.
   - **Anything else:** `gateway-error`.
10. **Account:** `{url, username: "nous:"+user_id, nous: tokens}`. Renew if due (§5.2), then `GET /api/auth/me` with the bearer (D4 rule), save, and fetch an early ticket.

**Request decoration.**

- Every REST request, upload, download and ticket call gets `Authorization: Bearer <accessToken>` and **no cookies**, applied at send time so a retry carries the renewed token.
- The **WebSocket upgrade carries no bearer**: the ticket is the only WS credential.
- Hermes's answers to watch for:
  - Invalid bearer: 401 `{"error":"session_expired","detail":"Unauthorized","reason":"invalid_or_expired_session","login_url":"/login"}`.
  - IdP outage: 503 `{"detail":"Auth provider 'nous' unreachable"}`.
- Nous has no revocation endpoint and no logout call: sign-out is local only.

### 5.1 Loopback listener (iOS `LoopbackRelay` / `DispatchOAuthRelay`)

- **Binding:** TCP, bound to **127.0.0.1 only**, OS-chosen port.
- **Limits:**
  - at most 8 listeners at once;
  - each listener self-closes after 900 s;
  - at most **4** accepted connections per sign-in;
  - each connection must deliver its request head (`\r\n\r\n`, ≤ 8 KiB) within **10 s**.
- **Every connection** (including `/favicon.ico`) gets `HTTP/1.1 200 OK`, `Content-Type: text/html; charset=utf-8`, `Cache-Control: no-store`, `Connection: close`, and a small page: "✓ Signed in — Return to Hermes HQ to finish connecting."
- **Settling:** only `GET /callback?…` with `code` or `error` in the query settles. Settling closes the listener and its connections and wakes waiters. If `code` or `state` is present it also closes the browser.
- **iOS uses** `ASWebAuthenticationSession` with callback scheme `hermeshq-native` (it never fires), `prefersEphemeralWebBrowserSession=false`, and `session.cancel()` when the relay settles.
- **Android equivalent:**
  - Use a **Custom Tab** (`androidx.browser`), not a WebView, so Chrome's Portal cookies are shared.
  - Run the listener as a `ServerSocket(port 0, backlog, InetAddress.getByName("127.0.0.1"))` on a coroutine.
  - When it settles, bring your Activity back to the front (`FLAG_ACTIVITY_SINGLE_TOP | REORDER_TO_FRONT`, or `startActivity` on the existing task); that closes the Custom Tab.
  - Treat "the Activity resumed without the listener having settled" as the user's cancel. Debounce that check, because the relay can land just after the resume.
  - The app is backgrounded while the tab is open. Keep the listener in a process that survives a few minutes. Verify on device that Chrome allows the top-level redirect to `http://127.0.0.1` (expected to work, untested).

### 5.2 Nous renewal (replay of a spent refresh token = whole session revoked)

**Refresh request.** `POST /auth/native/refresh` with `Content-Type` and `Accept: application/json`, cookies off, timeout **[Swift] 30 s**, body `{"refresh_token":"<current>","provider":"nous"}` (own-login uses its provider).

| Answer | Meaning |
|---|---|
| 200 | Same payload as `/token`; both tokens are new |
| 401 `{"error":"session_expired",…}` | Refresh token expired or invalid; start a new sign-in |
| 503 `{"detail":"Auth provider 'nous' unreachable"}` | Provider down |
| **[Swift]** 503 `{"error":"refresh_pending"}` + `Retry-After` | Portal is still rotating: retry **the same pair** after `Retry-After` (default 2 s, clamp 1–10 s, up to 4 times) to collect the rotated pair |
| Edge 403 `{"error":"not_authorized"}` | Non-owner account |
| Edge 429 `{"error":"rate_limited"}` + `Retry-After` | Too many renewals |
| 200 with a different `user_id` | **Refused**: never adopt another account's session |

**When to renew (D6).**

```
lifetime  = expiresAt − obtainedAt
renewAt   = obtainedAt + max(lifetime − 60, lifetime / 2)
proactive = lifetime > 0 && now ≥ renewAt            → the request WAITS for the renewal
alongside = obtainedAt known && expiresAt > 0 && lifetime > 0
            && now ≥ obtainedAt + lifetime/2 && !proactive
                                                    → start the single flight unawaited and send now with the current token
```

- If `obtainedAt` is missing, use `expiresAt − now < 60`.
- If `expiresAt` is 0 or `lifetime ≤ 0`, there is no proactive renewal; only the 401 path renews.
- A failed alongside renewal rests **30 s** before the next alongside attempt.
- A proactive renewal that fails **without a refusal** sends anyway with the current token. **[Swift]** Exception: if the token is already more than 5 s past `expiresAt`, fail the request.
- **401 on an `/api/` route (Hermes-written):** renew, then retry **once**. If the token after the refresh equals the one that got the 401, don't retry; fail as `unavailable` and keep the session.
- **[Swift]** Refresh rest ladder: after an unfinished refresh of the same pair (503, timeout, 429, blocked), further refreshes of that pair wait **5, 15, 30, then 60 s** (or the `Retry-After`, clamped 1–60 s). Requests in that window fail immediately with the same error.
- **[Swift]** Keepalive: renew a saved Nous pair that is ≥ **4 h** old, because Portal's refresh token idles out after 24 h. On Android use WorkManager.
- Log the measured `lifetime` (a number only) after each sign-in and renewal.

**Hard rules.**

1. **Single flight per account key**, shared by every client in the process.
2. **Successor map:** for the app's lifetime remember `spent refresh token → rotated pair` (chains up to 16). A caller holding an older pair gets the newest pair instead of sending the spent token.
3. **Persist before use:** write the rotated pair (memory and storage) before the retried request goes out. **[Swift]** Hold background execution from the POST until the write lands (Android: run it in a short expedited WorkManager job or keep the process foreground).
4. **Compare-and-swap:** write the rotated pair only into an account that still holds the exact pair the renewal started from.
5. **Storage locked:** keep the rotation in an in-memory `unsaved` map and retry the write on unlock or background, and at the top of every refresh.
6. **Another process rotated** (e.g. a share target): re-read storage before renewing. If it holds a different, not-spent pair for the same `userId`, adopt it.
7. **Outcomes:**
   - Refused (Hermes-written 400/401/403): session ended. Strip the tokens, keep url and username, emit `auth-rejected`, and fail all later refreshes fast.
   - 503, 5xx, 429, network failure: keep the session and fail only this request.
8. The server caches a successful rotation for 30 s, so a duplicate within 30 s gets the same pair. **Do not rely on this.** The test fixture lacks the cache and revokes the whole family on a duplicate.
9. Being killed between Portal's rotation and the local write means the next launch replays the old token and must sign in again. This is unavoidable; never "repair" it by retrying.

---

## 6. The "Connect" path: `hermes-hq-edge` behind Tailscale Funnel

- The setup script (`connect.sh` / `hermes-hq-connect.mjs`) publishes `https://<machine>.<tailnet>.ts.net[:443|8443|10000]`. Funnel forwards to `hermes-hq-edge` on `127.0.0.1:9139`, which forwards to `hermes serve`.
- **No Tailscale is needed on the phone.** `--private` uses `tailscale serve` instead, and then the phone does need Tailscale.
- **What the client must tolerate:**
  - `GET /api/status` (no query string ever) is rewritten to `auth_providers:["nous"]`, `auth_flows:["native_pkce"]`. Only `/api/health` and `/api/status` are public.
  - Upstream gate off: everything answers 503 `{"error":"gateway_auth_gate_off"}` with `Retry-After: 5`.
  - `/auth/native/authorize` with a `provider` other than `nous`: 403 `{"error":"provider_not_allowed"}`. Limit: 12 per IP per 10 min (429 with `Retry-After`).
  - `/auth/native/token` and `/refresh`: 20 per IP per route per minute.
    - Non-owner: **403** `{"error":"not_authorized","detail":"This Nous account isn't allowed on this gateway."}` (`not-owner`).
    - Hermes non-200: `{error, detail?}`, where `error` is `session_expired` for a 401 and `refused` otherwise.
  - Every other route needs a bearer:
    - none: 401 `{"error":"unauthenticated"}`;
    - non-owner: 403 `{"error":"not_authorized"}`;
    - auth backend down: 503 `{"error":"auth_unavailable"}`.
    - Rate limits: no bearer or an expired one, 60 per minute; bad bearers, 30 per minute; both 429 with `Retry-After: 30`.
  - **Password login and cookies are unusable** through the edge: it strips `Set-Cookie` and refuses `/auth/logout`.
  - WebSocket: the path must be `/api/ws` (and a few others), with `ticket` in the query.
    - `token` or `internal` in the query: 401.
    - Missing ticket: 401.
    - Path not allowed: 404.
  - Upstream errors:
    - 503 `{"error":"gateway_unavailable"}`;
    - 502 `{"error":"upstream_unreachable"}`;
    - 504 `{"error":"upstream_timeout"}` (60 s for reads, 300 s otherwise).
- **UI text:** `{"error":"gateway_unavailable"}` → "Hermes isn't answering right now…"; `{"error":"rate_limited"}` → "Your gateway is busy…".

---

## 7. Hermes Cloud (optional; Nous Portal's own OAuth plus MCP)

The phone signs in to Portal itself, independent of any gateway. Portal values:

- Base: `https://portal.nousresearch.com`
- Scope: `mcp:manage_agents`
- Resource: `https://portal.nousresearch.com/mcp`

**Sign-in.** Each attempt uses its own loopback port and registers its own client.

1. **Register** (RFC 7591): `POST /api/oauth/register` (JSON):
   `{"client_name":"HQ","redirect_uris":["http://127.0.0.1:<port>/callback"],"grant_types":["authorization_code","refresh_token"],"response_types":["code"],"token_endpoint_auth_method":"none","scope":"mcp:manage_agents"}`
   The answer contains `client_id`.
2. **Browser:** `GET /oauth/authorize?response_type=code&client_id=…&redirect_uri=…&code_challenge=…&code_challenge_method=S256&state=…&scope=mcp:manage_agents&resource=https://portal.nousresearch.com/mcp` (strict encoding as in §5). Use the same loopback listener.
3. **Redeem:** `POST /api/oauth/token` (`application/x-www-form-urlencoded`, `+` encoded as `%2B`):
   `grant_type=authorization_code&code&redirect_uri&client_id&code_verifier&resource`
   The answer has `access_token`, `refresh_token`, `expires_in`.
4. **Renew:** the same endpoint with `grant_type=refresh_token&refresh_token&client_id&resource`.
   - If no new refresh token comes back, keep the old one.
   - Renew when `now ≥ expiresAt − 60`.
   - Single flight; persist before use; keep an `unsaved` copy when storage is locked.
   - Only a Portal JSON refusal (`error` or `detail`, no `cloudflare_error`) with 400/401/403 signs out. HTML, empty bodies and proxy pages keep the login.
5. **Persist:** a separate item (iOS service `<bundleId>.portal`, account `primary`) holding `{clientId, accessToken, refreshToken?, expiresAt (0 = unknown), obtainedAt}`.
6. **Session settings:** no cookies, no redirects, request timeout 30 s, resource timeout 60 s (330 s for create).

**Agent management.** MCP streamable HTTP: `POST https://portal.nousresearch.com/mcp`.

- **Headers:** `Authorization: Bearer`, `Content-Type: application/json`, `Accept: application/json, text/event-stream`, `MCP-Protocol-Version: 2025-06-18`, and `Mcp-Session-Id` (echo the one the server returned).
- **Initialize:** `initialize {protocolVersion:"2025-06-18", capabilities:{}, clientInfo:{name:"hermes-hq", version:<build>}}`, then the notification `notifications/initialized`.
- **Calls:** `tools/list`, then `tools/call {name:"agents"|"agent"|"team_gateway", arguments:{<actionKey>: action, …}}`. Read argument names from each tool's `inputSchema`.
- **Answer:** `structuredContent`, else parse the text content as JSON. `isError:true` means failure. An event-stream body uses its last `data:` event that holds a `result` or `error`.
- **Status handling:**
  - 401 that isn't a proxy wall: force one renewal and retry; a second 401 signs out.
  - 404 with a session id: the session was lost; re-initialize and resend once.
  - 403: no Cloud access.
  - 429: busy.
- **Never retry an agent `create`** that timed out; a second create bills a second agent. Look for the name in the list instead.
- **Signing in to a Cloud agent:** take the agent row's `dashboardUrl` (https) and run normal **mode B** against it. Portal's "relay" (Team Gateway) is an agent feature, not a transport the app speaks.

---

## 8. Public probe: `GET /api/status` and the sign-in form

- **Request:** unauthenticated, **no query string**, `Accept: application/json`, cookies off, 5 s timeout, 1 MiB body cap. Only after `validated()` and admission pass.
- **Result:**
  - Any transport error, non-200, non-JSON, or a missing `auth_providers` array: `known:false`.
  - Otherwise `known:true, nous: providers∋"nous" && flows∋"native_pkce", password: providers∋"basic"`. Note `password` tests the **name** `basic`.
  - **[Swift]** If not `nous`, `native_pkce` is offered, and some provider other than `basic` exists: also `GET /api/auth/providers` to find own-login (button "Sign in with <display_name>", or "Sign in with Single Sign-On" when the provider is `self-hosted`, the name is empty, or it is longer than 24 characters).
- **Which buttons to show:**
  - unknown: both;
  - browser only: Nous button only (Return in the address field signs in);
  - password only: username and password only;
  - else both.
  - A saved Nous account whose gateway doesn't answer stays on Nous-only.
- **Real `/api/status` fields used:** `auth_required` (bool), `auth_providers` ([str]), `auth_flows` (`["cookie"]`, plus `"native_pkce"`), `version` (string; **never compare versions**), `release_date` (`"YYYY.M.D"`), `can_update_hermes`.
- **Post-sign-in compatibility check** (typed sign-ins only, never on restore): an authenticated `GET /api/status` with a 4 s cap. The gateway is outdated if `release_date < "2026.9.21"` (`CONTRACT_RELEASES[8]`). Then show "Update Hermes on Your Gateway" with Check Again / Continue Anyway. Never block the sign-in.

---

## 9. Authenticated REST conventions and the WebSocket ticket

**OkHttp clients.**

- **Control pool** for `/auth/*` and `/api/auth/*`: sign-in, me, refresh, logout. Resource timeout 15 s; retry on connectivity is OK.
- **Bulk pool** for everything else: fails fast, 30 s default timeout. Caller timeouts are clamped to 1–120 s.
- Both pools share one per-account cookie jar and use `followRedirects(false)` and `followSslRedirects(false)`. A 3xx is returned as the response and credentials never go to a redirected host.
- `Cache` is null.

**Headers.**

- `Content-Type: application/json` on every request, including GET.
- Nous accounts: `Authorization: Bearer …`.
- No `Origin`, no browser headers.
- `Accept: application/json` on probe, sign-in and auth calls.

**Body caps.**

- 1 MiB for `/api/auth/*`, `/auth/*` and the ticket; 32 MiB otherwise; error bodies 1 MiB.
- Over the cap: `response-too-large`.
- A 2xx body must be JSON (a UTF-8 BOM is refused), else `not-hermes`.

**Profile scoping.** Append `?profile=<p>` when the caller names a profile and the path has none. "All profiles" reads send `?profile=all` themselves.

**Generation fence.** Drop any answer that completes after an account switch or sign-out ("Connection changed").

**Status handling.**

| Status | Action |
|---|---|
| 2xx | Return the data |
| 401 on an `/api/` path, first attempt, Hermes-written | Refresh (cookies §4 / Nous §5.2), then retry once |
| 401/403 after that | `auth-rejected` ("Authentication expired or rejected. Sign in again.") |
| 400 with body containing `Invalid Host header` | `host-rejected` |
| 429 | `rate-limited`; honour `Retry-After` on self-initiated retries; never auto-retry a login |
| Other 4xx/5xx | Return `{status, body}` to generic callers; auth/control calls throw `Gateway HTTP <n>` |

**Transport error codes:**

| Code | Errors |
|---|---|
| `timeout` | Socket or read timeout |
| `tls` | SSL errors |
| `insecure-url` | Cleartext refused |
| `invalid-url` | Malformed URL |
| `unreachable` | Unknown host, connect refused/reset, no network, connection lost |
| `gateway-error` | Anything else |

**[Swift]** A ticket request that fails with "connection lost on a reused pooled connection" is retried once immediately.

**WebSocket ticket.**

- **Request:** `POST /api/auth/ws-ticket`, body `{}`, authenticated like any REST call (cookies or bearer).
- **Answer:** 200 `{"ticket":"<43 base64url chars>","ttl_seconds":30}`. Read only `ticket` (non-empty string). The TTL may be absent or named `expires_in`.
  - 401: refresh once, then `auth-rejected` (stop reconnecting and show "Sign in again").
  - 403: `auth-rejected`.
  - **[Swift]** 404/405: not Hermes or too old.
  - 429: `rate-limited` with `Retry-After`.
- **Server-side facts:** the ticket is single use, expires 30 s after minting, and is consumed on the first upgrade attempt whether or not it succeeds.
- **Rules:**
  - One ticket per socket. Mint immediately before dialing; never cache; never reuse after a failed dial.
  - Only one `/api/ws` ticket request in flight; later dials queue FIFO. A dial abandoned while waiting creates no socket.
  - Ticket timeout ladder after consecutive timeouts: **8 s → 15 s → 20 s**. Reset on success or on a non-timeout failure.
  - **Early ticket:** after a verified sign-in and on every foreground that closed sockets, mint one in the background. Use it only if it is from the same sign-in generation and socket epoch and was **requested < 20 s ago**.
  - Backgrounded past the grace period: no socket may open; fail with `paused` (show no notice).

---

## 10. Who wrote a refusal ([kept-session])

A 400/401/403 counts as a session refusal **only if Hermes wrote it**. That means the body is a JSON object with a string `error` **or** any `detail`, **and no `cloudflare_error`**.

Anything else (an HTML page, plain text, an empty body, Cloudflare JSON) means:

- code `blocked`;
- keep the session; do not run a refresh on that 401;
- a Nous refresh that gets such an answer counts as *unavailable*;
- keep reconnecting.

This applies to REST, the ticket, `/api/auth/me`, sign-in calls and refresh.

| Where | Result |
|---|---|
| REST `/api/*` 401 (first time) | Refresh, retry once |
| REST 401/403 after the retry | `auth-rejected` |
| Restore `/api/auth/me` refused | Password: `session-ended`; Nous: `auth-rejected`. Prefilled form; storage keeps url + username |
| Refresh refused | Session ended: tokens/cookies removed, `auth-rejected`, later refreshes fail fast |
| ws-ticket 401 | Refresh, retry once, then `auth-rejected`; the reconnect loop stops |
| WS upgrade refused (HTTP 403 from Hermes, 401 from the edge) | Handshake failure, treated as close 1006. Normal back-off with a new ticket each time. **Never a sign-out.** (Hermes's 4401/4403 are pre-accept closes, seen as HTTP 403) |
| 503 / network | Keep the session |

**Rejection codes** (go to sign-in; never retried offline): `auth-rejected`, `no-password`, `signed-out`, `session-ended`.

**Full error vocabulary:** `auth-rejected`, `no-password`, `signed-out`, `session-ended`, `insecure-url`, `invalid-url`, `missing-fields`, `unreachable`, `timeout`, `tls`, `not-hermes`, `blocked`, `rate-limited`, `keychain-locked`, `keychain-unreadable`, `keychain-unavailable`, `gateway-error`, `tailscale-off`, `gateway-outdated`, `host-rejected`, `nous-unavailable`, `nous-cancelled`, `nous-failed`, `not-owner`, `paused`, `socket-dead`, `response-too-large`, `account-missing`, `account-current`.

---

## 11. `/api/ws` URL, handshake and close codes

**URL:** `<ws|wss>://<host>[:port][basePath]/api/ws?profile=<urlencoded profile>&ticket=<ticket>`

- `wss` if and only if the base URL is `https`.
- `ticket` goes **last**; `+` is encoded as `%2B`.
- The server ignores `profile` (RPCs carry their profile), but keep sending it.
- **One `/api/ws` socket per signed-in account**, serving all profiles.
- Never put `token` or userinfo in the URL.

**Handshake:**

- Use the account's own OkHttp client, so a password account's cookies ride along, and persist any `Set-Cookie` from the 101 response.
- **No `Authorization`, no `Origin`, no subprotocol.**
- Connect timeout **15 s**. **[Swift]** Wait at most 60 s for `gateway.ready`.
- Max inbound message on iOS: 64 MiB. Too large: close with 1009 and say "Message too large" once. OkHttp has no inbound cap; enforce one yourself if needed.
- Only **text** frames are used on `/api/ws`.
- After the 101, the **first frame** is the `gateway.ready` event. Requests may be sent as soon as the socket opens; the server reads ahead up to 256 frames.

**Close codes:**

| Code | Who / meaning | Client action |
|---|---|---|
| 1000 | Client normal close | — |
| 1001 | Client "going away" (background, path change) | Reconnect later |
| 1006 | Synthesised: link died, ping failure, handshake failed | Reconnect |
| 1009 | Inbound frame too large | Notify once; drop replay cursors (don't loop) |
| 1011 | Server: send deadline exceeded (peer not draining for 30 s) or fanout overflow | Reconnect and replay |
| Other | Server code + reason | Reason truncated to 123 chars |

**Android:** use OkHttp `WebSocket`. When the dial fails, inspect `Response.code` in `onFailure` to tell 401/403/404/429/503 from network errors: 429 goes to `rate-limited` with `Retry-After`, ≥500 to `unavailable`, everything else to `socket-dead`.

---

## 12. JSON-RPC 2.0 on the socket

**Framing.** One JSON object per text frame, UTF-8, no trailing newline. A parse error from the server looks like `{"jsonrpc":"2.0","error":{"code":-32700,"message":"parse error"},"id":null}`.

**Client → server request:**

```json
{"jsonrpc":"2.0","id":17,"method":"session.list","params":{"limit":1}}
```

- `params` is **always an object**.
- Ids are **incrementing integers from 1** per socket client. Heartbeats use the string ids `"heartbeat-<n>"`.
- The client sends no notifications.
- **[1x-questions]** Hermes rejects **unknown params keys** with code `4000` ("…Extra inputs are not permitted…"). Send only documented keys.
- **Client-side timeouts:**

| Call | Timeout |
|---|---|
| Default | 30 s |
| Boot burst reads | 60 s |
| `prompt.submit` | 1,800 s |
| `approval.respond` | 300 s (330 s plus one retry on timeout, in 1x-questions) |
| `session.events.since` | 10 s |
| Wake `ping` | 5 s |

- Timeout text: `request timed out after <s>s: <method>`. Aborting a call drops it locally only.

**Classifying an inbound frame (`RPCFrame.parse`):**

| Shape | Kind |
|---|---|
| `method == "event"` | Event. `params = {type, session_id, payload?, seq?}`, plus optional `admission_id` and `execution_generation` |
| `method` is a string ≠ `"event"` and `id` is a **string** (`"srq-<12 hex>"`) | Server → client request |
| No `method`, integer `id` | Response: `result` or `error {code, message, data?}`. Match against the pending map; ignore unknown ids |
| No `method`, string `id` | Answer to our `heartbeat-<n>` |
| `id: null` with `error` | Orphan error (log only) |

**Error codes seen:** -32700, -32600, -32602, -32601 (method not found), -32603, 5032 (agent still starting), 4404, 4000/4001/4002, and method-specific codes. If `error.message` is missing, use "Hermes RPC failed".

**Events:**

- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"<sid>","payload":{"text":"Hel"},"seq":42}}`
- `seq` is a per-session monotonic counter. Session-less broadcasts (`sessions.changed`, `skin.changed`…) have `session_id: ""`.
- Ignore unknown `type`s.
- `message.delta`, `reasoning.delta` and `thinking.delta` are coalesced by the server on a 33 ms timer, but order is preserved.

**First frame, `gateway.ready`:**

```json
{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"skin":{…},"change_events":true,"heartbeat":true,"replay_epoch":"<opaque>"}}}
```

- **[Swift]** Newer gateways add `resumed_handshake`, `session_authority`, `skin_etag`, `skin_profile`, `profile_skins`.
- On ready:
  1. Start the heartbeat if and only if `payload.heartbeat === true`.
  2. Adopt `replay_epoch`.
  3. Send the capabilities or hello (see below).

**Subscribe semantics.** There is **no subscribe RPC**. A socket receives a session's events once it has called `session.create`, `session.resume` or `session.activate` for it; several clients can mirror one session. Global broadcasts go to every live socket after a successful ready. On disconnect the server detaches the socket, so **after every reconnect, re-attach every session on screen** (resume/activate) and replay (§13).

**Capabilities and client identification.** There are two modes.

- **01 spec, M1 rule (D1). Use this until Android has approval/clarify UI:**
  - **Never send `client.capabilities`.**
  - **Never answer** a server→client request or an `open_requests` entry, not even with an error. Answering `-32601` would settle a question another client (desktop or web) is showing.
  - With no advertising client attached, Hermes fails questions fast:
    - `approval` is withdrawn;
    - `clarify` gets `{"answers":{},"outcome":"undelivered"}`;
    - value prompts get `""`;
    - `setup_choose` gets None.
  - `request.cancel` events (`payload {id, method, reason}`) need no reply.
  - The UI may show a passive "Answer this on your computer…" line, cleared by `request.cancel` with the same id or by the next event for that session.
  - Never send 4404 for `approval`: it reads as a denial.
- **What the current iOS app does ([Swift] / 1x-questions Q1, which replaced D1). Use this once the UI exists:**
  - If `gateway.ready.payload.resumed_handshake == true`, send **`client.hello`** as the first frame (10 s timeout). If it fails or returns -32601, fall back to the legacy path on the same socket. Params:

    ```json
    {"capabilities":{"server_requests":true,"client":{"name":"…","kind":"mobile","version":"…"}},
     "replay_epoch":"<adopted>","watermarks":{"<sid>":<lastSeq>},"session_epochs":{"<sid>":"<epoch>"},"session_profiles":{"<sid>":"<profile>"}}
    ```

    (`replay_epoch` is omitted when empty.)

    The result `{capabilities_result:{server_requests:[…],declines_not_shown,…}, skin_etag?, per_session_replay:[{session_id, events, latest_seq, epoch|replay_epoch, truncated, snapshot_required, error?}], open_requests:[{id,method,params}]}` replaces the separate replay.
  - Otherwise send two calls back to back as the first frames:
    1. `{"jsonrpc":"2.0","id":1,"method":"client.capabilities","params":{"server_requests":true}}`. The only allowed key is `server_requests`; `profile` is rejected with 4000. The result is `{"server_requests":[…],"declines_not_shown":true}`. -32601 is fine.
    2. `{"…","method":"client.capabilities","params":{"client":{"name","kind","version"}}}`, sent separately because older gateways reject `client`.
  - Fire and forget (10 s); don't hold the "ready" state for the answer. Re-advertise after **every** `gateway.ready`; the server forgets it on disconnect.
  - **Identity rules:**
    - `name` matches `[a-z0-9][a-z0-9._-]{0,63}`. iOS uses `"hermes-hq-ios"`; Android would use something like `"hermes-hq-android"`. Server acceptance of a new name is **unverified**.
    - `kind` is `"mobile"`.
    - `version` is 1–64 printable ASCII with no spaces (iOS sends `"<short>+<build>"`).
    - iOS never sends `device`.
    - In D1 mode iOS sends **neither** call, identity included.
  - **Answers** (exactly once, on the **current** socket, as a response frame with the srq id and no `method`):
    - `approval`: `{"result":{"choice":"once"|"session"|"always"|"deny"}}`.
    - `clarify`: answer each question via the RPC `clarify.lock {request_id, question_id, answer|null, profile?}`. Skip all with `{"result":{}}`.
    - `sudo`, `secret`, `vault.*`: `{"result":{"value":"<text>"}}`; `""` declines. `vault.save_login`'s value is a JSON string.
    - `terminal.read`, `preview.read`, `window.read`, `preview.act`, `tour`: error `4404` "This window is not showing the session." only when `declines_not_shown`; otherwise send nothing.
    - `setup_choose`, `display.install.sudo`, unknown methods: `-32601` "no handler for server request: <method>".
    - A handler crash: `-32603`.
  - **Re-delivery:** `open_requests` on `session.resume`, `session.activate` and `session.events.since` results (a missing key means none). Deliver them, tagged `replayed`, **before** resolving the caller.

---

## 13. Keepalive, reconnect and replay

**Keepalive layers:**

1. **Server WebSocket ping.** uvicorn pings every 20 s and drops after 20 s without a pong. OkHttp answers pings automatically.
2. **`gateway.ping` heartbeat** (only if `heartbeat:true`):
   - every **15 s** send `{"jsonrpc":"2.0","id":"heartbeat-<n>","method":"gateway.ping","params":{}}`; the answer is `{"result":{"ok":true},"id":"heartbeat-<n>"}`;
   - liveness = **any inbound frame**; if nothing arrives for **45 s**, kill the socket and reconnect;
   - keep at most 8 outstanding ids.
   - **[Swift]** In power-saving mode stretch to ≥45 s interval and ≥120 s silence.
3. **Streaming-turn liveness**, while any turn streams:
   - A turn starts or refreshes on `message.start|delta|interim`, `thinking.delta`, `reasoning.delta`, `reasoning.available`, `tool.*`.
   - It ends on `message.complete`, `session.reclaimed`, `error`. `subagent.*` only refreshes a turn already watched. A turn silent for 180 s is dropped.
   - Every 1 s: if there has been no inbound frame for **5 s**, send a WS ping with a **7 s** pong timeout (any frame counts as the answer). **3 misses in a row** fail the socket (1006).
   - **Android:** OkHttp has no manual ping API. Either use `pingInterval(5s)` on a per-socket client, or substitute a `gateway.ping` RPC with a 7 s timeout. That substitute is an adaptation, not in the spec.
4. **Wake probe.** On app foreground or network back, if the socket is still open, send `{"method":"ping","params":{}}` (5 s); the answer is `{"pong":true}`.
   - `-32601` means an old backend that is healthy.
   - On failure while a session is working, re-probe after 3 s and close only after 2 failures. On failure while nothing is working, close now.

**Reconnect:**

- Full-jitter back-off: `delay = random() * min(cap, base * 2^attempt)`.
  - After the first ready: base **0.3 s**, cap **15 s**.
  - Before the first ready: base **2 s**, cap 15 s, retry forever.
- The ladder resets only if the previous socket stayed open **≥ 5 s**.
- After any failed dial the next dial waits **≥ 1 s** (`minRedialSeconds`).
  - **[Swift]** Exception, once per moment: a dial within 3 s of becoming active, a path change, or the connection starting, that fails `unreachable` within 1 s, is redialed after **200 ms**.
- Never run two `/api/ws` dials at once.
- Each attempt: a fresh ticket, then a dial (15 s connect timeout). After open:
  - keep session bindings if `replay_epoch` is unchanged, else drop them;
  - re-attach sessions;
  - refresh once.
  - Bound each step by 20 s.
- After **300 s** of failing, show one "Reconnect now" warning.
- `auth-rejected` stops the loop.
- Honour 429 `Retry-After`.
- **Wake signals:**
  - App visible: reset back-off and dial now, or wake-probe if open.
  - Network back: forced reconnect, at most once per **15 s**.
- **Banner:** show nothing for **4 s** ("Reconnecting…" in the header), then name the cause only once an attempt has failed.
- **Offline screen** (restore failed): auto-retry after **3, 6, 12, 24, 30, 30…** s, and immediately on foreground or network back.

**Lifecycle (Android: `ProcessLifecycleOwner` + `ConnectivityManager.NetworkCallback`):**

- **Background:** persist the session and retry unsaved rotations. After a grace period (**spec 20 s, [Swift] 25 s**) close all sockets with 1001, flushing ≤ 1 s. While closed in the background, no socket may open (`paused`).
- **Foreground:**
  - Back within the grace with sockets open: keep them.
  - Otherwise close leftovers, mint an early ticket and reconnect.
  - **[Swift]** A dial still running after 40 s was frozen with the app: drop it and redial.
- **Network path changes** take effect after the signature (satisfied + interface types) has been stable for **2 s**:

| Change | Action |
|---|---|
| Lost | Close all; emit `reachable:false` |
| Replaced (no interface in common) | Close all; redial now |
| Kept one interface (e.g. a VPN) | Ping every socket with a 10 s timeout; drop the dead ones (1001) |
| Restored | Redial |

**Lossless replay (`session.events.since`):**

- Keep `lastSeenSeq[session_id]`, the highest `seq` seen. Keep at most **8** cursors (least recently active dropped).
- On every open, unless `client.hello` already returned `per_session_replay`: for each cursor, most recent first, **2 at a time**, with an overall 10 s deadline, send:

  ```json
  {"session_id":"<sid>","last_seen":41[,"profile":"<p>"]}
  ```

  The result is `{"events":[…],"latest_seq":57,"truncated":false,"count":16,"epoch":"<replay_epoch>","open_requests":[]}`.
- While a session's replay is in flight, **park** its live seq'd frames. Then dispatch the replayed and parked frames whose `seq > lastSeenSeq` (dedupe), tagged `replayed`. A history read for a held session waits on that session's barrier.
- **[Swift]** A live frame whose `seq` jumps past the cursor triggers the same park-and-replay for that session.
- **Budget:** more than **2048** parked frames or **4 MiB** parked: kill the socket and replay again from the untouched watermark.
- `truncated:true` (or `snapshot_required`): flush, delete that session's cursor, and raise a local `session.replay.truncated` so the chat re-reads its history over REST.
- **Epoch:** if a later `gateway.ready.replay_epoch` or `events.since.epoch` differs from the adopted one, the server restarted. Clear all cursors, release parked frames, and treat REST as authoritative.
- Server ring: 512 events / 4 MiB per session, 64 sessions.
- Replay failures are swallowed (best effort).
- **Cheap probe for open requests only:** `last_seen: 2147483647`.

---

## 14. Rate-limit discipline (mandatory)

- Never auto-retry a login (password or Nous), never loop, never log in once per concurrent request. One tap = at most one `/auth/password-login`. A past incident: 10 logins plus 369 rate-limited attempts in 36 s.
- One session per account, shared by all requests. Refresh as a single flight.
- 429 means "busy, try later". Honour `Retry-After` on any retry the app starts itself.
