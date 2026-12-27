# Share lifecycle (Google Maps → Share → Waypoint Nav → destination)

Status: 2026-12-27, branch `acc/lifecycle`. Swift compiled only in CI (no Mac here); nothing below is verified on
the real iPhone yet — see the checklist at the end.

Rider report: the first Google Maps share often fails ("no location"); sharing the same place again usually
works but sometimes lands on another road or business.

## Root causes (code as of 31733d9)

Evidence is file:line in commit 31733d9. The two bug reports on disk (`bug0`, `bug1`, 2026-12-19) have empty
`log.txt` files and are demo rides; the only share evidence in them is `state.json` of bug0:
`no place found for "H4PJ 5P2 CYA Industries …"` — the plus code's `+` had become a space on the way through
the `waypointnav://share?t=` link (fixed by escaping later, ShareViewController.swift:81-83), so the link path
did deliver the text then.

### Why the first share fails

1. **Nothing drives the script while the app is in the background without the dash.** GPS fixes reach
   navcore.js only inside `produceImage` (NativeNavSession.swift:580-582), which runs only while streaming to
   the dash or while the app is on screen (NativeNavSession.swift:687-701). The script's timers run only in
   `frame()`: network timeouts (`Online.tick`, Online.kt:123-130, called at PhoneNav.kt:958) and the 30 s wait
   for a fix (PhoneNav.kt:668-673, deadline at PhoneNav.kt:959-961). A share received in the background (the
   app cannot be brought forward by the extension) therefore had no position (`lastPos` null), its searches
   could not time out, and when the rider opened the app later the expired wait failed at once with
   **"No GPS position: go outside and share again"** — the "no location" message.
2. **The search waited for / depended on a fix.** `navigate()` (PhoneNav.kt:758-762) and
   `navigateDirect()` (PhoneNav.kt:678) park the request in `waitForFix` when there is no position. Commit
   01897f6 papered over this by passing the phone's last known position or a saved one (up to 6 h old,
   reported as ±1000 m; NativeNavSession.swift:276-284) as if it were the rider's position.
3. **The handoff file was read and deleted before anything could use it.** `handleShared` read and removed
   the single `navshare.txt` (NativeNavSession.swift:257-261) and only then queued `navigateShared`, which is a
   silent no-op while the script is not loaded (`nav?.invokeMethod`, ScriptEngine.swift:174-176): a failed or
   slow script load (`load(fetch: true)` downloads three files first, 10 s timeout each,
   ScriptEngine.swift:37-49 and :399) or the app being killed meanwhile lost the share for good.
4. **Darwin notifications are not delivered to a suspended or terminated app**, and the extension's
   `waypointnav://` open used an unsupported responder-chain call to `openURL:options:completionHandler:`
   (ShareViewController.swift:84, 89-101). It is not an API extensions may use (Apple allows opening the host
   app only from Today widgets and iMessage apps), it may do nothing on current iOS, and the card still said
   "Sent to Waypoint ✓ Check your dash" (ShareViewController.swift:85). Removed.
5. **Location permission state was never checked.** Authorization changes were only logged
   (NativeNavSession.swift:656-659); with access denied the rider got the GPS timeout text instead of
   "location is off". With Precise Location off, fixes are km-sized: `saveFix` never stores them
   (NativeNavSession.swift:635, < 500 m) and they steered the search like a real position.

### Why the second share can land somewhere else

6. **Position filtered and steered the search, and the position differs between the two shares** (none or a
   stale/saved one the first time, a fresh fix the second):
   - offline: with no position only tiles that happen to be loaded are searched (OfflinePlaces.kt:128 —
     right after launch that is none); with a position only tiles within 0.25° are searched
     (OfflinePlaces.kt:124-136, REACH_DEG at :23);
   - online: Photon is biased to the position (Online.kt:135), Nominatim gets a ±0.5° viewbox
     (Online.kt:164-167);
   - ShareResolver picks the **nearest of several** same-name places (ShareResolver.kt:219) and drops
     candidates more than 15 km away when some words are unchecked (ShareResolver.kt:231-234).
   So the same text gave different places for different positions. (JS side: the search/confidence agents
   own these; the contract now says proximity may only order candidates.)
7. **Nondeterministic share text.** The extension appended each item provider's result in completion order
   (ShareViewController.swift:52-60) and dropped lines contained in an earlier line (:68), so which line came
   first — the one navcore.js takes as the place name (PhoneNav.kt:544) — could change from share to
   share.
8. **Nominatim's 1 request/s guard answers "nothing"** (Online.kt:163) when a share searches twice within a
   second; that empty answer is treated like "not found" (JS side, reported to the search agent).

### Smaller ones

- A single overwritten `navshare.txt` (ShareViewController.swift:77): two quick shares → one lost.
- The URL text took precedence over, and deleted, the file (NativeNavSession.swift:259); identical text within
  5 s was dropped (:264), so re-sharing quickly after a failure did nothing.
- No timeout on item-provider loads (ShareViewController.swift:63): one provider that never answers kept the
  card up until the rider cancelled — and nothing was saved.
- `completeRequest` 0.9 s after the write (ShareViewController.swift:105) did **not** lose data: the file write
  was synchronous before it. It stays, after the request is on disk.

## Design (implemented)

```
Share sheet ─► NavShare extension
                 1. load every representation (attributed text, plain text, URL), ≤ 4 s, fixed order
                 2. ShareText.combine: links on their own lines at the end, duplicates removed
                 3. PendingQueue.save: <App Group>/requests/req-<ms>-<uuid>.json (temp file + rename)
                 4. Darwin notify "app.pillion.navshare"
                 5. card: "Saved to Waypoint ✓ — Open Waypoint to confirm the destination"
                    (nothing usable: "No place in this share")
App ─► drain the queue on: launch (also background relaunch) · app active · Darwin notify ·
       script engine loaded · every 1 s while a request waits or is in flight
       RequestPolicy.plan: newest live request only; older = superseded; processed ids skipped;
                           > 6 h old dropped; engine not ready → state initializing, wait
       submit: ScriptEngine.submitRequest(reqId, text, lat, lon, accuracyM, source)
               (lat/lon/accuracy = a fix ≤ 2 min old, else NaN — the search never waits for GPS)
               older script without submitRequest → navigateShared / navigateTo as before
       watch destinationInfo(): reqId + state + error.code → RequestPolicy.outcome
               accepted / non-recoverable error → file deleted, id remembered (processed.json)
               network_unavailable / initializing → kept, retried with backoff (5, 10, 20, 40, 60 s;
               initializing every 3 s), any rider "app active" retries at once
               4 failed attempts, or 10 min initializing → "request_failed" shown, dropped
       while in flight and nothing draws frames: feed queued GPS fixes + run one script frame per second
       (dash size, discarded) so timeouts and fix delivery work in the background (also for 90 s after
       handing a request to an older script via navigateShared); plus a
       UIApplication background task so the search can finish
```

Files: `iosApp/Shared/PendingRequests.swift` (Foundation only: `PendingRequest`, `ShareText`, `PendingQueue`,
`RequestPolicy`, `RequestErrors`; unit test `tools/swift/pendingqueue/main.swift`, CI step "Swift unit test
(share request queue)"), `iosApp/NavShare/ShareViewController.swift`, `iosApp/Shared/AppGroup.swift`
(`requestsDir`), `iosApp/iosApp/NativeNav/NativeNavSession.swift` (queue drain, submission, location state,
error publishing), `iosApp/iosApp/NativeNav/ScriptEngine.swift` (one hook: `submitRequest`).

Request file (JSON, sorted keys): `{"attempts":0,"id":"<UUID>","receivedAt":1798000000.123,
"source":"share|typed|url","state":"queued|initializing|submitted|retry","text":"Name\nAddress\nhttps://…",
"lastError":"network_unavailable","notBefore":1798000010}` (`lastError`/`notBefore` optional).
Legacy `navshare.txt` (older extension builds, the simulator test) is still read once and turned into a request.

Location rules on the Swift side: the fix passed to `submitRequest` is only a fresh one (≤ 120 s, accuracy
known) and is for ordering; the last-known / saved position is used only as the route origin for older scripts.
Swift never re-submits a request the script accepted, so a better fix cannot change a selected destination.
Authorization is published (`locationAccess`, `preciseLocation`, `locationNote`); a request submitted while
location is denied/restricted also sets `requestError` = `location_denied` (the search still runs).

### Shared links (wave 2, per docs/GOOGLE_SHARE_REVIEW.md §5)

- Only Google **short links** are fetched: `maps.app.goo.gl`, `goo.gl/maps…`, `g.co/kgs…` (`ShortLinks.isShort` in
  navcore, `ShareLinks.isShortLink` in Swift — both check, so an older script can't make the app fetch other URLs).
  Full `google.com/maps…`, `maps.google.com…` and `maps.apple.com…` links are parsed locally by MapLinks, never fetched.
- `ShortLinkResolver` (ScriptEngine.swift): one GET, ephemeral session, no cookies / cache / retries, User-Agent
  `Waypoint/1.0 (personal navigation; github.com/mattxslv/pillion)`. Redirects are followed only between short-link
  hosts (≤ 3 hops); at the first redirect elsewhere the target URL is taken from the redirect and the request is
  stopped (`completionHandler(nil)`), so the Maps page is not downloaded. A target that is not a Google Maps page
  (consent page, anything else) = "not opened"; no workaround.
- Switch: `NativeNavSession.resolveShortLinks` (UserDefaults `nativenav.script.resolveShortLinks`, "0" = off, default
  on), read by navcore as `Prefs.get("resolveShortLinks")`; plus the hot-reloadable kill switch
  `ShortLinks.ENABLED` in navcore.
- A share that is ONLY a short link which could not be (or may not be) opened ends with `missing_info`: "Couldn't
  open the shared link (no internet, or Google didn't answer). Type the place name or address." (the confirm
  screen's `missing_info` card offers "Type a destination"). With a name in the share text the search uses the
  name. Note: this is not retried automatically (it used to be `network_unavailable`).
- Logs: `ShareLinks.redact` / `ShortLinks.redact` drop `/@lat,lon,z`, `/data=…` (`!3d/!4d`), and every query
  parameter except textual `q`/`query`/`daddr` (so `ll=`, `sll=` go) before any URL is logged (Swift
  `shared place:` / `share: short link` lines, navcore `shared link ->`).

### Wave 3 fixes (review ../work-review/REVIEW.md)

- `NavHost.resolve` result convention: target URL string; `""` = opened but not a Google Maps place (consent page,
  404, another host) or short links turned off — permanent; `null` = no answer (offline, timeout) — retryable, and
  also returned for any non-short URL so older scripts keep parsing it locally.
- A pending request prepares the engine once per request id. It starts navigation only if the rider has not pressed
  Stop; after Stop the request is resolved in the script engine only (no dash stream, no navigation GPS), and
  `lastDashSeen` is never refreshed by requests, so the IDLE power fallback still applies.
- `setStreaming(true/false)` is called on the script (if it has it) when dash streaming starts / ends, so background
  keep-alive frames don't count for map-detail steering.
- Log redaction also removes coordinate pairs in path segments (`/maps/place/<lat>,<lon>`, `/search/<lat>,+<lon>`,
  `/dir/<lat>,<lon>/…`), `q=loc:…`, encoded pairs (`%2C`) and pairs in the share's text lines.

### API for the UI (NativeNavSession, all main thread)

| member | meaning |
|---|---|
| `@Published private(set) var requestError: RequestError?` | `RequestError { code, message, reqId, detail }`: `code` = contract ErrorCode or `request_failed`; `message` = Swift text (`RequestErrors.message(for:)`); `detail` = the script's own message, if any. Replaced when a newer request is submitted. |
| `func dismissRequestError()` | clear it |
| `func retryRequest()` | "Try again": drains a request still queued (network retry), otherwise queues `requestError.text` again (`RequestError` now also carries `text` and `source`) |
| `@Published private(set) var pendingRequests: Int` | requests on disk not yet accepted (waiting, retrying, in flight) |
| `@Published private(set) var requestPhase: String` | `idle` / `waiting` (engine or offline index not ready, or retry backoff) / `submitted` |
| `@Published private(set) var activeRequestId: String?` | reqId of the newest request handed to the script = `reqId` to use with `chooseCandidate`, `confirmDestination`, … |
| `@Published private(set) var locationAccess: String` | `not_determined` / `when_in_use` / `always` / `denied` / `restricted` / `unknown` |
| `@Published private(set) var preciseLocation: Bool` | false = Precise Location off |
| `@Published private(set) var locationNote: String?` | standing hint (denied, or reduced accuracy) |
| `func enqueueRequest(_ text: String, source: PendingRequest.Source)` | queue a request (`.typed`, `.share`, `.url`) |
| `func navigate(to:)` | typed destination → `enqueueRequest(…, .typed)` |
| `func handleShared(_ text: String?)` | `waypointnav://share?t=` text → `.url` request; nil = drain |
| `func drainRequests(_ why: String, force: Bool)` | process the queue now |
| `@Published var resolveShortLinks: Bool` | settable; follow Google short links (default on) |

## Physical iPhone test checklist

Record for each: iOS version, log lines `shared place:` / `request …:` (Settings → Share debug log), what the
phone and the dash showed. Use a real Google Maps place share (business), a dropped pin, and a shared route.

1. **App terminated** (swiped away): share → card says "Saved to Waypoint…" → open Waypoint → the place is
   searched at once (no "no location"), `request … submitRequest` in the log.
2. **App in the background, dash not connected**: share → (no app switch) → wait 30 s → open Waypoint: result
   already there or arriving; never "No GPS position".
3. **App in the background, connected to the dash**: share → the dash shows "Check destination on iPhone" /
   the result without opening the app.
4. **Cold launch with GPS** (outdoors) and **without GPS** (indoors, deep inside a building): the search
   starts immediately in both; without a fix distances are blank and the route starts after confirming and
   getting a fix (`gps_unavailable` text, not "no location").
5. **Location permission denied** (Settings → Waypoint → Location → Never): share → search still runs,
   "Location access is off…" shown; set it back to Always.
6. **Precise Location off**: note "Precise Location is off…" visible; the same share gives the same place as
   with precise on (order of branches may differ, the chosen one must not change by itself).
7. **Airplane mode**: share → "No internet connection. Your destination is saved…" → turn airplane mode off
   → open the app (or wait ≤ 60 s) → searched again automatically; after 4 failed tries "Couldn't process this
   destination after several tries".
8. **Phone locked right after sharing**: unlock 1 min later, open the app → request processed once.
9. **Two shares rapidly** (A then B within 3 s): only B becomes the destination; A is logged as superseded;
   A's late answer never replaces B.
10. **Same place shared twice** (after the first finished): same destination both times.
11. **Share while the app is connecting to the bike**: the dash connection is not disturbed (6 fps, no black
    frames), the request is processed once connected or from the phone.
12. **Share text with only a map view / nothing**: card says "No place in this share".
13. **Re-signed with a different App Group** (SideStore): share still arrives (`requests/` in the resolved
    group); if the group is missing the card says so instead of claiming success.
