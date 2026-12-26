# Review: "Share from Google Maps / Apple Maps to Waypoint" against Google's and Apple's terms

Engineering assessment, **not legal advice**. No case law or Google guidance found speaks directly to a
third-party app receiving a user's share. Terms were read on **2026-12-27**:

- Google Maps/Google Earth Additional Terms of Service (consumer), "Last Modified: January 27, 2026":
  <https://www.google.com/help/terms_maps/>
- Google Terms of Service (Philippines version, effective July 30, 2026): <https://policies.google.com/terms>
- Google Maps Platform Terms of Service (last modified August 26, 2026): <https://cloud.google.com/maps-platform/terms>
- Google Geo Guidelines: <https://about.google/brand-resource-center/products-and-services/geo-guidelines/>
- `https://www.google.com/robots.txt`, `https://maps.google.com/robots.txt`, `https://maps.app.goo.gl/robots.txt`
- Apple Maps Terms of Use (Last Updated July 24, 2024): <https://www.apple.com/legal/internet-services/maps/terms-en.html>
- Apple Developer Program License Agreement, Attachment 6 (MapKit), as quoted in `docs/SEARCH.md`

## 1. What the code does today

| Step | Where | Network? |
|---|---|---|
| The user taps Share in Google Maps and picks "Waypoint Nav". The extension collects `attributedContentText` plus URL/plain-text attachments, de-duplicates them, writes `navshare.txt`, posts a Darwin notification and opens `waypointnav://share?t=…` | `iosApp/NavShare/ShareViewController.swift` | **none** |
| `navigateShared(text)`: picks the first URL (`https?://` or `geo:`). The other lines become the name/address. Wording like "Check out … on Google Maps" is stripped. Plus codes in the text are used directly | `PhoneNav.kt` l.534–562 | none |
| If there is a URL that is not `geo:`: `NavHost.resolve(url)` | `PhoneNav.kt` l.597 | **yes** |
| `resolve`: one `URLSession.dataTask` GET with `User-Agent: Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)` (a browser UA, not Waypoint's). URLSession follows **every** redirect and **downloads the final page body** (discarded), then returns the final URL | `ScriptEngine.swift` l.121–131 | **yes, to Google (or Apple, or any host)** |
| `MapLinks.parse(finalUrl)`: from Google URLs it takes only text: `/maps/place/<name>`, `?q=<name, address>`, `/maps/search/<words>`, `/maps/dir/…` stops, `api=1` `query`/`destination`. It **never** reads `!3d…!4d…`, `@lat,lon`, `ftid`, `cid`, `geocode=`. It uses coordinates only when the place text itself is coordinates (a dropped pin the user chose) | `MapLinks.kt` l.166–201 | none |
| Name/address queries go to the offline Overture pack, Nominatim and Photon. The result is routed by Valhalla on OSM | `ShareResolver.kt`, `Online.kt` | open-data services only |
| Log line `nav: shared link -> <final URL>` writes the full resolved Google URL, including Google's coordinates, to the app log | `PhoneNav.kt` l.566 | none |

So: **yes, the app makes an automated HTTP request to Google for every shared Google link.** For a full
(non-short) Google or Apple link the request is not even needed, because the text is already in the URL.

What arrives in practice (per the research brief and `tools/search/share_eval.js`): the Google Maps app on
iOS shares `"<Name>\n<https://maps.app.goo.gl/…>"`, the name and a short link, **without the address**. The
address (and Google's coordinates, which we drop) are only in the URL the short link redirects to.

## 2. Which terms apply

1. **Google Maps Platform Terms do not bind Waypoint.** They apply to a "Customer" who "clicks to accept
   the Agreement" and "must have an Account" (preamble, §1.2). Waypoint calls no Maps Platform API and has
   no key. `docs/SEARCH.md` and `MapLinks.kt` cite GMP §3.2.3(e)/(f) as the reason for not using Google
   coordinates. That remains a sound **design rule** (and would bind us if we ever used a GMP API, e.g. the
   Maps URL Resolution API), but it is not the contract that governs the share flow. §3.2.3(a)(iii) ("copy
   and save business names, addresses") would forbid saving Google-sourced names/addresses *if* we were a
   GMP customer. We are not, but we still avoid saving them (see §5).
2. **Google Terms of Service + Maps Additional Terms bind the user** (the rider who uses the Google Maps
   app). Arguably they also cover Waypoint's request, which acts as the user's client. The relevant clauses:
   - ToS, "Don't abuse our services": no "using automated means to access content from any of our services
     in violation of the machine-readable instructions on our web pages (for example, robots.txt files that
     disallow crawling, training, or other activities)".
   - Maps Additional Terms §2.2: don't "copy the content" unless the geo-permissions page or IP law
     (incl. "fair use") allows it.
   - §2.3: don't "mass download or create bulk feeds of the content".
   - §2.4: don't "use Google Maps to create or augment any other mapping-related dataset (including a
     mapping or navigation dataset, business listings database …) for use in a service that is a substitute
     for, or a substantially similar service to, Google Maps".
   - **§2.5: don't "use any part of Google Maps with other people's products or services for or in
     connection with real-time navigation or autonomous vehicle control, except through a specific
     Google-provided feature such as Android Auto".** This is the clause that matters most.
3. **Apple**: the Apple Maps Terms of Use bind the user. DPLA Attachment 6 binds developers who use MapKit
   or Apple Maps services. Waypoint no longer does (MapKit was removed).

## 3. Is using the user-shared name/address text permitted?

Assessment: **probably yes, with a small residual risk under §2.5.**

- A business's name and street address are facts about the world. They are usually supplied by the
  business itself and are not Google's creative expression. The rider could read them off a sign or type
  them in. Copying one name/address per user action is far from "mass download" (§2.3). Waypoint stores
  nothing from Google, so it builds no "business listings database" (§2.4).
- Google built the Share action to hand this text to any app the user picks, through the iOS share sheet.
  The user chooses to send it. Waypoint is a recipient, not an extractor.
- **Residual risk, §2.5:** a strict reading treats a Google listing's name/address as "part of Google Maps"
  used "with other people's products … in connection with real-time navigation". That reading would also
  forbid sharing a place into Waze, OsmAnd, Organic Maps or Magic Earth, which the share sheet routinely
  offers and which we are not aware of Google ever objecting to. Google coordinates, Place IDs, tiles or
  directions are clearly "part of Google Maps", and Waypoint uses none of them. Shared text is the
  weakest possible case. The clause binds the user, not Waypoint, and enforcement would be against the
  user's Google account (loss of licence), not a damages claim against a personal app. We are aware of no
  case or published guidance either way.

## 4. Is following the short link permitted?

Assessment: **defensible as implemented in spirit (one request per user action), but the current
implementation does more than it needs to and should be narrowed.**

Arguments that it is acceptable:
- It is one request per share, triggered by the user, the same request iOS makes when the user taps the
  link. It is not crawling, bulk access or scraping in the usual sense (§2.3 is not triggered).
- robots.txt (2026-12-27): `maps.app.goo.gl/robots.txt` is not a robots file (it returns a Firebase "Invalid
  Dynamic Link" page), so nothing is disallowed there. On `www.google.com/robots.txt`, for `User-agent: *`,
  the resolved place URLs are explicitly **allowed**: `Allow: /maps/place/`, `Allow: /maps?q=`,
  `Allow: /maps/search/`, `Allow: /maps/dir/` (while `Disallow: /maps/` and `Disallow: /maps?` cover the
  rest). `maps.google.com/robots.txt` disallows only `/search`. So the ToS automated-access clause, which
  is tied to robots.txt, is not violated for the normal place URLs. Edge case: a redirect to
  `www.google.com/maps?<other param first>` (e.g. `?cid=`) falls under `Disallow: /maps?`. Reading the
  `Location` header instead of fetching the final page (below) sidesteps that.

Weak points in the current code:
1. **A browser User-Agent is spoofed** (`Mozilla/5.0 (iPhone…)`). It is not prohibited by Google's terms,
   but it looks like evasion and undercuts the "transparent, user-initiated client" argument. (FOSSGIS
   explicitly blocks UA impersonation, which shows how operators view the practice.)
2. **The final Google Maps page is downloaded** (URLSession loads the body of the last hop). Waypoint needs
   only the redirect target URL, not Google's page content.
3. **Every shared URL is fetched**, including full `google.com/maps/place/...` links and `maps.apple.com`
   links that already contain the name/address. These are needless requests to Google/Apple.
4. **The resolved URL, including Google's coordinates and feature IDs, is written to the app log.** This
   probably isn't a terms problem (nothing is used), but it is Google content kept on the device for no
   reason.
5. The text extracted from the resolved URL (the address) is Google listing content that the user did not
   see in the share text. Under §2.5 it carries the same residual risk as §3, slightly higher because
   Waypoint, not the user, fetched it.

## 5. Recommendation

**Keep short-link resolution, but narrow it to a header-only, honest, single-purpose step. Fall back to
asking the user (not fetching) when there is nothing else.** Concretely (for the owners of `PhoneNav.kt` /
`ScriptEngine.swift`; not changed here):

1. **Resolve only short links**: hosts `maps.app.goo.gl` and `goo.gl/maps` (and `g.co/kgs/…` if seen).
   Never fetch `google.com/maps…`, `maps.google.com…` or `maps.apple.com…`. Parse those locally (`MapLinks`
   already can).
2. **Read the `Location` header, don't load the page**: use a `URLSessionTaskDelegate` whose
   `willPerformHTTPRedirection` records `request.url` and calls `completionHandler(nil)` once the target is
   a `google.com/maps` URL (allow at most 3 hops on `goo.gl`/`app.goo.gl` hosts), or send `HEAD`. No body
   download, no cookies (`ephemeral` session), no retries.
3. **Honest User-Agent**: send the app's own UA (`WaypointNMAX/<ver> (+https://github.com/mattxslv/pillion)`)
   instead of a browser UA. If Google then serves a consent/interstitial page instead of a redirect, treat
   it as "couldn't open link" and use the fallback (point 5). Don't work around it.
4. **Use only text from the target URL** (as now): `/place/<name>`, `?q=<name, address>`. Never use
   coordinates, `ftid`/`cid`, `@camera` (as now). **Redact the logged URL** to its path text only
   (drop `/@…`, `/data=…` and the query except `q`).
5. **No-text fallback**: if the share holds only a link and resolution fails or is turned off, show
   "Type the place name or address" prefilled with whatever words were in the share, instead of failing.
   The confirmation screen ("Is this the place?") already makes the rider confirm before the route starts.
6. **Kill switch**: put short-link resolution behind a flag in the hot-reloadable `navcore.js` (e.g.
   `Online.resolveShortLinks = true`). If Google objects or the risk view changes, it can be turned off
   without an app rebuild. With it off, shares become name-only (from the share text) plus point 5.

**Why not drop resolution entirely?** Without it, a Google Maps iOS share carries only the place name.
Chains ("Jollibee", "SM") and generic names then lose the town/street words that the strict matcher uses to
avoid wrong pins (research brief §3b: wrong-without-warning was the worst failure class). The extra legal
exposure of reading the address from the redirect `Location` header is small compared with using the
shared name at all, and both rest on the same §2.5 reading. **If the rider prefers zero requests to
Google**, ship with the kill switch off: the flow still works with name + the "type the address" fallback.
In that case the accuracy cost should first be measured with `share_eval.js` (run the `text` mode with the
link left unresolved). That has not been measured.

**Residual risk (honest statement):** (a) Google could read §2.5 as covering any use of its listing text in
another navigation app. That would hit the user's Google licence and applies to the shared name as much as
to the redirect. (b) Google could rate-limit or block non-browser requests to `maps.app.goo.gl`, which is
an availability issue, handled by the fallback. (c) No authority has confirmed any of this. Use stays
personal, low-volume, and never stores Google content.

## 6. Developer tooling (tools/, not the app)

- `tools/search/share_links.tsv` in the **public** repo stores 61 resolved Google URLs with Google's
  coordinates and feature IDs, used as the benchmark oracle. Using them privately to *measure* our own
  open-data results is low risk (fair-use-style evaluation, nothing flows into the app or data). But
  republishing a file of Google coordinates publicly is the one place the project redistributes Google
  content (§2.2 "copy the content"; GMP-style "store/reshare" if read broadly). **Suggest**: keep only the
  short-link IDs (+ the shared name) in the repo and resolve the oracle locally into a git-ignored file at
  benchmark time. Or keep the TSV out of the public repo. The rule "never hardcode benchmark answers"
  already keeps the coordinates out of the app.
- Keep benchmark runs rare and slow (the brief already limits full runs). They are automated requests to
  Google short links, even if few.

## 7. Apple Maps shares

- An Apple Maps share contains a `maps.apple.com` URL whose query already holds `q`/`name` and `address`
  (often also in the share text). No resolution is needed.
- `MapLinks.parseApple` uses `q`/`name`/`address` text. It uses `ll`/`coordinate`/`sll` **only** for a bare
  dropped pin (no name, address, `auid` or `place-id`), and `daddr` as directions text. This matches the
  conservative reading of DPLA Attachment 6 §2.4 (Apple map data only on an Apple map). DPLA applies only to
  MapKit/Apple Maps service users, which Waypoint no longer is.
- Apple Maps Terms of Use §1.3: no "copy, extract, scrape or reutilize any portion of the Service …
  creation of any databases", no unauthorized caching. Apple has no clause like Google §2.5 on real-time
  navigation with other products. Using the user-shared name/address once, without storing it, is low
  risk.
- **Gap:** `navigateShared` currently calls `NavHost.resolve` on Apple URLs too (anything not `geo:`), which
  sends a needless GET with a browser UA to `maps.apple.com`. Recommendation 5.1 (resolve only Google short
  links) fixes it.

## 8. Summary for the coordinator

| Question | Answer |
|---|---|
| Does the app fetch Google? | Yes. `NavHost.resolve` (Swift URLSession GET, spoofed browser UA, follows all redirects, downloads the final page) for every non-`geo:` shared URL. The share extension itself makes no network calls |
| Uses Google coordinates/IDs? | No (verified in `MapLinks.parseGoogle`). Only a user-dropped pin's coordinates, which the user chose. Resolved URL with coordinates is logged (redact) |
| Shared name/address text OK? | Probably yes. Small residual risk under Maps Additional Terms §2.5. GMP Terms don't apply (no GMP account/API) |
| Short-link redirect OK? | Defensible: user-initiated, one request, target paths allowed in robots.txt. **Narrow it**: short-link hosts only, read the `Location` header (no page download), honest UA, ephemeral session, kill switch, "type the place" fallback |
| Apple | Text from the URL is fine. Stop fetching Apple URLs |
| Tools | Move resolved Google URLs (with coordinates) out of the public repo |
