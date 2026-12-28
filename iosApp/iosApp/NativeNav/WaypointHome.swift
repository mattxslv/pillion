import SwiftUI

/// The app's main screen, ported 1:1 from the browser design copy `phonejs/home.html`: the map fills the screen
/// (MapLibre, HomeMap), a floating search bar with live suggestions, round map buttons, and a bottom sheet (three
/// heights, follows the finger) with the trip / destination card, greeting + weather, place chips, Nearby and
/// Recent; search results and place cards in the sheet; the navigation view after Start. Settings (gear) holds
/// everything else; screen mirroring (the original Pillion UI) is under Settings › Screen mirroring.
struct WaypointHome: View {
    @ObservedObject private var session = NativeNavSession.shared
    @ObservedObject private var dest = DestinationController.shared
    @ObservedObject private var model = HomeModel.shared
    @ObservedObject private var homeMap = HomeMap.shared
    @StateObject private var bridge = BroadcastBridge()
    @State private var showSettings = false
    @State private var showMirroring = false
    @State private var showConfirm = false
    /// The request/state the confirmation screen last opened for by itself (it opens once per request and state).
    @State private var autoOpenedFor = ""
    @State private var sheetH: CGFloat = 250
    @State private var contentH: CGFloat = 0
    @State private var fitKey = ""
    @State private var scrollTop = 0
    @AppStorage("waypoint.appearance") private var appearance = "auto"
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    @FocusState private var typing: Bool
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    static let peek: CGFloat = 250
    static let mid: CGFloat = 470

    private var tripVisible: Bool { HomeTripCard.visible(dest.info, model) }
    private var tripMode: Bool { HomeTripCard.isTrip(dest.info, model) && tripVisible }
    /// Sheet sized to its content (results, place card, trip card); the home cards use the rider's height.
    private var fitMode: Bool { model.panel != .home || tripMode }

    var body: some View {
        NavigationView {
            GeometryReader { geo in
                ZStack(alignment: .top) {
                    HomeMapContainer(dark: scheme == .dark, onTouch: { typing = false })
                        .ignoresSafeArea()
                    if model.navMode {
                        HomeNavOverlay(model: model, onEnd: { endTrip() })
                    } else if let k = model.mapPick {
                        HomeMapPickOverlay(model: model, kind: k)
                    } else {
                        mapButtons
                        HomeSheet(height: $sheetH, contentHeight: $contentH, maxHeight: sheetMax(geo.size.height - 70),
                                  scrollTo: model.resultSel, scrollTopToken: scrollTop, scrollWhenTaller: model.panel == .results) { sheetContent }
                            .ignoresSafeArea(.keyboard)
                            .sheet(item: $model.editSaved) { p in SavedPlaceEditor(model: model, place: p) }
                        if typing { Color(.systemBackground).ignoresSafeArea() }
                        VStack(spacing: 8) {
                            HomeSearchBar(model: model, session: session, typing: $typing, onSettings: { showSettings = true })
                            // searching: a full-screen page (Home / Work / Saved, recents, live suggestions)
                            if typing { HomeSearchPage(model: model, session: session, typing: $typing).padding(.horizontal, -12) }
                        }
                        .padding(.horizontal, 12).padding(.top, 6)
                    }
                }
                .sheet(item: $model.picker) { k in HomePlacePicker(model: model, kind: k) }   // (own view: one sheet per view)
                // the check screen hangs here, not in the sheet, so it can open in every mode
                .fullScreenCover(isPresented: $showConfirm) { DestinationConfirmView(onChangeDestination: changeDestination) }
            }
            .navigationBarHidden(true)
            .toolbar { ToolbarItemGroup(placement: .keyboard) { Spacer(); Button("Done") { typing = false } } }
            .onAppear {
                session.preloadPlaces()
                dest.setHomeVisible(true)
                dest.setDark(scheme == .dark)
                PhoneMap.setSheetHeight(sheetH)
                // dragging / zooming the map lowers the sheet (like the design copy)
                PhoneMap.setOnGesture { if !model.navMode && sheetH > Self.peek + 1 && model.panel == .home && !tripMode {
                    withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { sheetH = Self.peek } } }
                model.refreshWeather(force: true)
                #if DEBUG
                if dest.startDemoIfRequested() { showConfirm = true }
                HomeTour.start()
                #endif
            }
            #if DEBUG
            .onReceive(NotificationCenter.default.publisher(for: HomeTour.focusNote)) { _ in typing = true }
            .onReceive(NotificationCenter.default.publisher(for: HomeTour.settingsNote)) { _ in showSettings = true }
            .onReceive(NotificationCenter.default.publisher(for: HomeTour.closeSettingsNote)) { _ in showSettings = false }
            #endif
            .onDisappear { dest.setHomeVisible(false); dest.setMapVisible(false) }
            .onChange(of: scheme) { dest.setDark($0 == .dark) }
            .onChange(of: typing) { model.searchFocused = $0; if $0 { session.updateSuggestions(model.query) } }
            // search / place card / directions / picker / navigation started from code: close the keyboard and suggestions
            .onChange(of: model.searchFocused) { if !$0 && typing { typing = false } }
            .onChange(of: model.navMode) { if $0 { typing = false } }
            .onChange(of: showConfirm) { open in
                if !open && PhoneMap.ownMapShown { DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { dest.setMapVisible(true, browsing: true) } }
            }
            .onChange(of: sheetH) { PhoneMap.setSheetHeight($0) }
            .onChange(of: contentH) { _ in fitSheet() }
            .onChange(of: model.panel) { p in if p == .home && !tripMode { withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { sheetH = Self.peek } }; fitSheet() }
            .onChange(of: tripMode) { _ in if !tripMode && model.panel == .home { withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { sheetH = Self.peek } }; fitSheet() }
            // a destination card appears: it is the first thing in the sheet, scrolled into view
            .onChange(of: tripVisible) { v in if v { scrollTop += 1 } }
            // Once a second: route overlay + destination; the map renders itself (MapLibre).
            .onReceive(tick) { _ in
                session.pollShareChoices(); dest.poll()
                // (also with our own map as fallback: the route state comes from the overlay poll)
                if !showConfirm { if PhoneMap.ownMapShown { dest.requestRender() }; PhoneMap.poll() }
                model.refreshWeather()
            }
            // A destination needs the rider (branch choice, check): show the check screen.
            .onChange(of: attentionKey) { _ in autoOpenConfirm() }
            .onChange(of: dest.info) { _ in pinSharedIfReady() }
            .onChange(of: scenePhase) { ph in if ph == .active { autoOpenConfirm(); PhoneMap.retryIfFailed() } }
            .sheet(isPresented: $showSettings, onDismiss: {
                // Settings asked for the Home / Work picker: open it now that the Settings sheet is gone
                if let k = model.pickAfterSettings { model.pickAfterSettings = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { model.openPicker(k) } }
            }) { WaypointSettings(showMirroring: $showMirroring) }
            .fullScreenCover(isPresented: $showMirroring) { MirroringScreen(bridge: bridge) }
        }
        .navigationViewStyle(.stack)
        .preferredColorScheme(appearance == "light" ? .light : appearance == "dark" ? .dark : nil)
    }

    /// Results / place card / trip card: the sheet just tall enough for its content (up to the middle; a place card
    /// may go higher so it is never cut off).
    /// Fully open never goes past the content (no empty space under the last row); results, place and trip
    /// cards keep the whole height (fitSheet sizes them).
    private func sheetMax(_ screenMax: CGFloat) -> CGFloat {
        guard !fitMode, contentH > 10 else { return screenMax }
        return min(screenMax, max(Self.peek, contentH + 26))
    }

    private func fitSheet() {
        if !fitMode && contentH > 10 && sheetH > max(Self.peek, contentH + 26) + 2 {
            withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { sheetH = max(Self.peek, contentH + 26) }
            return
        }
        guard fitMode, contentH > 10 else { return }
        // content height already has its bottom padding; + the handle. Results: at least the low height.
        let cap = model.panel == .place ? UIScreen.main.bounds.height - 120 : Self.mid
        let floor: CGFloat = model.panel == .results ? Self.peek : (model.panel == .place ? 150 : 110)
        let h = min(cap, max(floor, contentH + 26))
        if abs(h - sheetH) > 2 { withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { sheetH = h } }
    }

    // MARK: sheet content

    @ViewBuilder private var sheetContent: some View {
        VStack(alignment: .leading, spacing: 14) {
            switch model.panel {
            case .results:
                HomeResultsList(model: model)
            case .place:
                if let p = model.place { HomePlaceCard(model: model, place: p) }
            case .home:
                if tripVisible {
                    HomeTripCard(model: model, dest: dest, onCheck: { showConfirm = true }, onEnd: { endTrip() },
                                 onNotThis: { if model.routeActive { endTrip() } else { dest.cancel(); model.pendingTrip = nil; DispatchQueue.main.async { typing = true } } },
                                 onSearchAgain: { t in dest.cancel(); model.pendingTrip = nil; model.submitSearch(t) })
                }
                if !tripMode {
                    requestStatus
                    HomeHello(model: model, session: session)
                    HomeChips(model: model, session: session)
                    HomeNearby { q in model.query = q; DispatchQueue.main.async { typing = true }; session.updateSuggestions(q) }
                    HomeRecent(model: model, session: session)
                }
            }
        }
    }

    /// End route / cancel the route choice: back to the rider, search cleared, sheet down.
    private func endTrip() {
        let wasRoute = model.routeActive || model.pendingTrip != nil
        model.endRoute()
        if wasRoute {
            model.query = ""
            withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { sheetH = Self.peek }
            if !model.navMode { PhoneMap.centerOnMe() }
        }
    }

    /// Round map buttons on the right, just above the sheet (hidden when the sheet is pulled high).
    private var mapButtons: some View {
        VStack(spacing: 12) {
            Spacer()
            if tripVisible || model.routeActive {
                roundButton("point.topleft.down.curvedto.point.bottomright.up", "Show the route") { PhoneMap.showRoute() }
            }
            roundButton("scope", "Show my position") { PhoneMap.centerOnMe() }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
        .padding(.trailing, 14)
        .padding(.bottom, sheetH + 14)
        .opacity(sheetH > Self.mid ? 0 : 1)
        .ignoresSafeArea(edges: .bottom)
        .animation(.spring(response: 0.35, dampingFraction: 0.86), value: sheetH)
    }

    private func roundButton(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 19, weight: .semibold))
                .frame(width: 52, height: 52)
                .background(Circle().fill(Color(.systemBackground)).shadow(color: .black.opacity(0.25), radius: 5, y: 2))
        }
        .accessibilityLabel(label)
    }

    // MARK: check screen

    private var attentionKey: String {
        guard let i = dest.info, ["needs_choice", "needs_confirmation"].contains(i.state) || (!i.isContract && i.state == "choosing") else { return "" }
        let how = i.how ?? ""
        if how.range(of: "picked|saved|personal", options: [.regularExpression, .caseInsensitive]) != nil { return "" }
        return "\(i.reqId ?? i.label ?? "")|\(i.state)"
    }

    /// A shared place (Google Maps share / link) resolved by the script: show it as a pin with its place card
    /// instead of routing straight away; the rider taps Directions. Places that needed the check screen keep
    /// the normal flow (the rider already confirmed there).
    private func pinSharedIfReady() {
        guard let i = dest.info, let id = i.reqId, session.sharePinIds.contains(id) else { return }
        if i.needsAttention { session.sharePinIds.remove(id); return }
        guard i.state == "confirmed" else { return }
        let c = i.selectedCandidate
        guard let lat = c?.lat ?? i.arrival?.lat, let lon = c?.lon ?? i.arrival?.lon else { return }
        session.sharePinIds.remove(id)
        let name = i.displayName
        navLog("shared place pinned on the home screen (request \(id.prefix(8))): waiting for Directions")
        dest.cancel(); model.pendingTrip = nil
        model.query = name
        model.openPlace(lat: lat, lon: lon, name: name, category: c?.category ?? "", address: i.query?.address ?? "")
    }

    private func autoOpenConfirm() {
        let key = attentionKey
        guard !key.isEmpty, scenePhase == .active, key != autoOpenedFor, !showSettings, !showMirroring, model.picker == nil else { return }
        autoOpenedFor = key
        showConfirm = true
    }

    /// Wrong place / change destination (from the check screen): put the name back in the search bar.
    private func changeDestination() {
        showConfirm = false
        let label = dest.info?.query?.name ?? dest.info?.label ?? ""
        if !label.isEmpty { model.query = label; session.updateSuggestions(label) }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { typing = true }
    }

    // MARK: request status (NativeNavSession's durable request queue, lifecycle agent)

    /// Saved shares not resolved yet, the newest request's error (when the destination card does not already
    /// show it), and the standing location note. Each has its own words and action.
    @ViewBuilder private var requestStatus: some View {
        if session.pendingRequests > 0 && session.requestPhase != "idle" {
            HStack(spacing: 10) {
                if session.requestPhase == "submitted" { ProgressView() } else { Image(systemName: "tray.and.arrow.down.fill").foregroundColor(.accentColor) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(session.requestPhase == "submitted" ? "Looking up your destination…"
                         : (session.pendingRequests == 1 ? "Destination saved" : "\(session.pendingRequests) destinations saved"))
                        .font(.subheadline.weight(.semibold))
                    Text(session.requestPhase == "submitted" ? "You'll be asked to check it here before the route starts."
                         : "Waiting for the map or a connection; it is searched by itself. Nothing is lost if you close the app.")
                        .font(.caption).foregroundColor(.secondary)
                }
                Spacer()
                if session.requestPhase == "waiting" {
                    Button("Retry") { session.drainRequests("rider retry", force: true) }.buttonStyle(.bordered)
                }
            }
            .padding(12)
            .background(Color(.secondarySystemGroupedBackground))
            .cornerRadius(14)
        }
        if let e = session.requestError, e.reqId == nil || e.reqId != dest.info?.reqId || dest.info?.error == nil {
            requestErrorCard(e)
        }
        if let note = session.locationNote {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: session.preciseLocation ? "location.slash.fill" : "location.circle").foregroundColor(.orange)
                VStack(alignment: .leading, spacing: 6) {
                    Text(note).font(.caption).fixedSize(horizontal: false, vertical: true)
                    Button("Open Settings") { openSettings() }.font(.caption.weight(.semibold))
                }
                Spacer(minLength: 0)
            }
            .padding(12)
            .background(Color.orange.opacity(0.12))
            .cornerRadius(14)
        }
    }

    private func requestErrorCard(_ e: NativeNavSession.RequestError) -> some View {
        let symbol: String
        switch e.code {
        case "missing_info": symbol = "doc.text.magnifyingglass"
        case "not_found": symbol = "magnifyingglass"
        case "gps_unavailable": symbol = "location.slash"
        case "location_denied": symbol = "location.slash.fill"
        case "network_unavailable": symbol = "wifi.slash"
        case "initializing": symbol = "hourglass"
        case "ambiguous": symbol = "list.number"
        case "unverified": symbol = "questionmark.diamond"
        case "routing_failed": symbol = "arrow.triangle.turn.up.right.diamond"
        default: symbol = "exclamationmark.circle"
        }
        let detail = (e.detail ?? "").trimmingCharacters(in: .whitespaces)
        return HStack(alignment: .top, spacing: 10) {
            Image(systemName: symbol).font(.title3).foregroundColor(e.code == "initializing" || e.code == "gps_unavailable" ? .blue : .orange)
            VStack(alignment: .leading, spacing: 6) {
                Text(e.message).font(.subheadline).fixedSize(horizontal: false, vertical: true)
                if !detail.isEmpty && detail != e.message {
                    Text(detail.prefix(1).uppercased() + detail.dropFirst()).font(.caption).foregroundColor(.secondary)
                }
                HStack(spacing: 10) {
                    switch e.code {
                    case "location_denied":
                        Button("Open Settings") { openSettings() }.buttonStyle(.borderedProminent)
                    case "network_unavailable", "request_failed", "routing_failed":
                        // [lifecycle wave 3, review #8] re-queues the request text when it is no longer in the queue
                        Button("Try again") { session.retryRequest() }.buttonStyle(.bordered)
                    case "ambiguous", "unverified", "not_found":
                        if dest.info != nil { Button("Open the map") { showConfirm = true }.buttonStyle(.bordered) }
                    default:
                        EmptyView()
                    }
                }
                .font(.caption)
            }
            Spacer(minLength: 0)
            Button { session.dismissRequestError() } label: { Image(systemName: "xmark.circle.fill").foregroundColor(.secondary) }
                .accessibilityLabel("Dismiss")
        }
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground))
        .cornerRadius(14)
    }

    private func openSettings() {
        if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
    }

}

/// Settings: the options a rider changes, grouped; the full test panel stays reachable under Advanced.
struct WaypointSettings: View {
    @Binding var showMirroring: Bool
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var session = NativeNavSession.shared
    @ObservedObject private var model = HomeModel.shared
    @AppStorage("waypoint.appearance") private var appearance = "auto"
    @State private var mapStatus = ""
    /// Offline download progress 0...1 from the script (downloadProgress), or -1 when nothing is downloading.
    @State private var dlProgress: Double = -1
    @ObservedObject private var mapChoice = PhoneMapChoice.shared
    @State private var bugNote = ""
    /// Result of "Home = here" / "Office = here", shown under the buttons.
    @State private var placeNote = ""
    /// When the pending map-status question was sent to the script engine (nil = none pending).
    @State private var statusAskedAt: Date?
    /// Read by the script as Prefs "googleKey" (ScriptEngine getPref).
    @AppStorage("nativenav.script.googleKey") private var googleKey = ""
    @State private var keyDraft = ""
    @State private var keyStatus = ""
    @State private var keyOK: Bool? = nil

    /// Save: stores the key, then checks it with one Google lookup and says what works.
    private func saveKey() {
        let k = keyDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        keyDraft = k
        googleKey = k
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        if k.isEmpty { keyOK = nil; keyStatus = "Key removed. Waypoint uses its free routing and map."; return }
        keyOK = nil; keyStatus = "Saved. Checking the key with Google…"
        var c = URLComponents(string: "https://maps.googleapis.com/maps/api/geocode/json")!
        c.queryItems = [URLQueryItem(name: "address", value: "Quezon Memorial Circle, Quezon City"), URLQueryItem(name: "key", value: k)]
        URLSession.shared.dataTask(with: c.url!) { data, _, err in
            var ok: Bool? = false
            var msg = "Saved. Couldn't check it now (no connection)."
            if err == nil, let data = data, let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
                let st = j["status"] as? String ?? ""
                if st == "OK" { ok = true; msg = "Saved. Key works: Google routes and exact pins for shares." }
                else if st == "REQUEST_DENIED" { msg = "Saved, but Google refused it: " + ((j["error_message"] as? String) ?? "check the key") }
                else { msg = "Saved. Google answered \(st)." }
            } else { ok = nil }
            DispatchQueue.main.async { if googleKey == k { keyOK = ok; keyStatus = msg } }
        }.resume()
    }
    /// PhoneMapChoice: "google" (default) or "ours".
    @AppStorage("nativenav.phoneMap") private var phoneMap = "google"
    @AppStorage(WebUI.enabledKey) private var webUI = true
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationView {
            Form {
                Section {
                    Toggle("New screens (update without reinstalling)", isOn: $webUI)
                } header: { Text("Screens") } footer: { Text("On: Waypoint's screens come from the internet like the navigation script, so fixes arrive without a new install. Off: the screens built into this install.") }
                Section {
                    HStack(spacing: 12) {
                        Circle().fill(navColor).frame(width: 12, height: 12)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(session.running ? "Navigation on" : "Navigation off").font(.body.weight(.semibold))
                            Text(session.status).font(.caption.monospaced()).foregroundColor(.secondary).lineLimit(2)
                        }
                        Spacer()
                        Button(session.running ? "Stop" : "Start") { session.running ? session.stop() : session.start() }
                            .buttonStyle(.borderedProminent).tint(session.running ? .red : .green)
                    }
                    Toggle("Start by itself when the bike connects", isOn: $session.autoStart)
                    Toggle("Avoid tolls", isOn: $session.avoidTolls)
                    Toggle("Avoid expressways (Skyway, NLEX, SLEX…)", isOn: $session.avoidHighways)
                    Toggle("Notice the bike while the app is closed", isOn: $session.wakeForBike)
                    Toggle("Location pill in the Dynamic Island", isOn: $session.showLocationPill)
                    Picker("Mode", selection: $session.mode) {
                        ForEach(NativeNavSession.Mode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                    }
                } header: { Text("Navigation") } footer: { Text("Motorcycles under 400 cc may not use expressways, so routes avoid them and tolls unless you turn this off. In the background with no bike and no route, Waypoint turns its location off and sleeps, like Google Maps. \"Notice the bike\" uses iOS's low-power wake-ups when you move (needs Location: Always); off = open Waypoint when you get on the bike. Live GPS guides you for real; Demo ride simulates a trip (parked test).") }
                Section {
                    HStack {
                        SecureField("Paste your Google API key", text: $keyDraft)
                            .autocapitalization(.none).disableAutocorrection(true)
                            .onSubmit { saveKey() }
                            .onChange(of: keyDraft) { _ in if keyDraft != googleKey { keyStatus = "" } }
                        Button("Save") { saveKey() }
                            .buttonStyle(.borderedProminent)
                    }
                    .onAppear { if keyDraft.isEmpty { keyDraft = googleKey } }
                    if !keyStatus.isEmpty {
                        Label(keyStatus, systemImage: keyOK == true ? "checkmark.circle.fill" : keyOK == false ? "exclamationmark.triangle.fill" : "hourglass")
                            .foregroundColor(keyOK == true ? .green : keyOK == false ? .orange : .secondary)
                            .font(.footnote)
                    }
                } header: { Text("Google routing") } footer: { Text("With a key, routes come from Google's motorcycle routing with live traffic, like the Google Maps motorcycle tab. Without one, or if Google fails, Waypoint uses its free routing. The key stays on this phone.") }
                Section {
                    Picker("Phone map", selection: $phoneMap) {
                        Text("Google").tag("google"); Text("Waypoint").tag("ours")
                    }
                    .pickerStyle(.segmented)
                    if !mapChoice.reason.isEmpty {
                        Label(mapChoice.reason, systemImage: mapChoice.useGoogle ? "checkmark.circle.fill" : "info.circle")
                            .font(.footnote).foregroundColor(mapChoice.useGoogle ? .green : .orange)
                    }
                } header: { Text("Phone map") } footer: { Text("Google's map needs your key and a connection. Without either, or with Waypoint chosen, the phone uses Waypoint's own map, which also works offline.") }
                Section {
                    Picker("Appearance", selection: $appearance) {
                        Text("Automatic").tag("auto"); Text("Light").tag("light"); Text("Dark").tag("dark")
                    }
                    .pickerStyle(.segmented)
                } header: { Text("Appearance") } footer: { Text("The app and the phone map. Automatic follows the iPhone setting.") }
                Section {
                    Picker("Colours", selection: $session.themeMode) {
                        Text("Auto (sunset)").tag("auto"); Text("Day").tag("day"); Text("Night").tag("night")
                    }
                    Toggle("Full-screen map (no left panel)", isOn: $session.fullMap)
                    Picker("Text strip", selection: $session.stripMode) {
                        Text("Blank").tag(0); Text("Auto (time · km · arrival)").tag(1); Text("Original").tag(2)
                    }
                    Picker("+/− buttons", selection: $session.hideZoomMode) {
                        Text("Show").tag(0); Text("Hide while moving").tag(1); Text("Always hide").tag(2)
                    }
                    Picker("Frame size", selection: $session.jpegTargetKB) {
                        Text("Fast 4.5 KB").tag(4.5); Text("Balanced 7.5 KB").tag(7.5); Text("Sharp 9 KB").tag(9.0)
                    }
                    Picker("Pacing", selection: $session.fpsCap) {
                        Text("6 fps (default)").tag(6); Text("5 fps").tag(5); Text("8 fps (flickered)").tag(8)
                        Text("10 fps (flickered)").tag(10); Text("No limit (flickered)").tag(0)
                    }
                } header: { Text("Dash picture") } footer: { Text("The NMAX dash flashes black when pictures arrive faster than it can show them; 6 fps is the safe setting.") }
                Section("Home and work") {
                    placeRow(.home, "house.fill", "Home", session.home.isEmpty ? "" : model.homeLabel)
                    placeRow(.work, "briefcase.fill", "Work", session.work.isEmpty ? "" : model.workLabel)
                }
                Section {
                    if model.saved.isEmpty { Text("No saved places yet: tap Add on the home screen.").font(.caption).foregroundColor(.secondary) }
                    ForEach(model.saved) { p in
                        NavigationLink(destination: SavedPlaceRowForm(model: model, place: p)) {
                            HStack(spacing: 12) {
                                Image(systemName: "heart.fill").foregroundColor(Color(red: 0.91, green: 0.12, blue: 0.39))
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(p.name)
                                    Text(p.note.isEmpty ? p.label : p.note).font(.caption).foregroundColor(.secondary)
                                }
                            }
                        }
                    }
                    .onDelete { idx in idx.map { model.saved[$0] }.forEach { model.deleteSaved($0) } }
                } header: { Text("Saved places") } footer: { Text("Tap a place to rename it or add a note; swipe left to delete.") }
                Section {
                    NavigationLink(destination: PersonalPlacesView()) {
                        Label("Your checked places (\(PersonalPlacesStore.shared.places.count))", systemImage: "checkmark.seal")
                    }
                } header: { Text("Verified destinations") } footer: { Text("Places you confirmed on the destination check screen. Search uses them first; Waypoint never adds places by itself.") }
                Section {
                    Text(mapStatus.isEmpty ? "Checking…" : mapStatus).font(.caption.monospaced())
                    if dlProgress >= 0 {
                        VStack(alignment: .leading, spacing: 4) {
                            ProgressView(value: dlProgress).progressViewStyle(.linear)
                            Text("\(Int(dlProgress * 100)) % downloaded").font(.caption.monospacedDigit()).foregroundColor(.secondary)
                        }
                    }
                    Button(dlProgress >= 0 ? "Downloading…" : "Download / update map") {
                        mapStatus = "Starting the download…"; dlProgress = 0
                        NativeNavPanel.onScript { $0.downloadMap() }
                    }
                    .disabled(dlProgress >= 0)
                    Button("Delete map", role: .destructive) { mapStatus = "Deleting…"; NativeNavPanel.onScript { $0.deleteMap() } }
                } header: { Text("Offline map and places") } footer: { Text("Downloads once over Wi-Fi (the map and the Philippine places list); afterwards everything works with no signal. Keep the app open while it downloads.") }
                Section {
                    Button { dismiss(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { showMirroring = true } } label: {
                        Label("Open screen mirroring (original Pillion)", systemImage: "rectangle.on.rectangle")
                    }
                } header: { Text("Screen mirroring") } footer: { Text("Mirrors the phone screen to the dash instead of drawing the map. Stop navigation first; only one can use the dash.") }
                Section("Updates") {
                    Text(session.scriptInfo).font(.caption.monospaced()).foregroundColor(.secondary)
                    Button {
                        ScriptEngine.shared.baseURL = ScriptEngine.defaultBase
                        session.reloadScript()
                    } label: {
                        HStack {
                            Text("Update navigation script (GitHub)")
                            if session.scriptUpdate == "Downloading…" { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(session.scriptUpdate == "Downloading…")
                    if !session.scriptUpdate.isEmpty { Text(session.scriptUpdate).font(.caption).foregroundColor(.secondary) }
                }
                Section {
                    TextField("What went wrong? (optional)", text: $bugNote)
                    Button("Report a bug (last 5 min of the dash + log)") { session.reportBug(note: bugNote); bugNote = "" }
                    Button("Share log") { DebugLogShare.present() }
                } header: { Text("Help") } footer: { Text("The report is saved in the app's folder in Files (BugReports) and opens the share sheet.") }
                Section {
                    NavigationLink(destination: DataLicencesView()) {
                        Label("Data licences and credits", systemImage: "doc.text")
                    }
                } header: { Text("About") } footer: { Text("Google map and routes © Google · Map data © OpenStreetMap contributors (ODbL) · map tiles OpenFreeMap / OpenMapTiles · Places © Overture Maps Foundation · Weather data by Open-Meteo.com (CC BY 4.0)") }
                Section("Advanced") {
                    NavigationLink("Test panel (all options, dash controls, PC dash)") { NativeNavPanel() }
                    if !session.perfLine.isEmpty { Text(session.perfLine).font(.caption2.monospaced()) }
                    if !DestinationController.shared.lastStats.isEmpty {
                        Text("Destination map: " + DestinationController.shared.lastStats).font(.caption2.monospaced())
                    }
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarTrailing) { Button("Done") { dismiss() } } }
            .onReceive(tick) { _ in
                // One question at a time; no answer for 3 s = the engine queue is busy or stuck: say so (with how
                // long) instead of "Checking…" forever (2026-12-27 report), so a log can tell which.
                if let t = statusAskedAt {
                    let waited = Int(Date().timeIntervalSince(t))
                    if waited >= 3 { mapStatus = "The map engine is busy (no answer for \(waited) s)" }
                    return
                }
                statusAskedAt = Date()
                NativeNavPanel.onScript { e in
                    // Empty = the script is not loaded or its status check failed: say so instead of "Checking…".
                    var s = e.mapStatus
                    if s.isEmpty { s = e.isReady ? "Map status unavailable (Settings › Share log, and send it)" : "The navigation script is not loaded (tap Update navigation script)" }
                    let p = e.downloadProgress
                    DispatchQueue.main.async {
                        statusAskedAt = nil
                        if mapStatus != s { mapStatus = s }
                        if dlProgress != p { withAnimation(.linear(duration: 0.4)) { dlProgress = p } }
                    }
                }
            }
        }
        .navigationViewStyle(.stack)
    }

    private var navColor: Color {
        if !session.running { return .gray }
        let s = session.status.lowercased()
        return s.contains("auth") || s.contains("stream") || s.contains("frames") || s.contains("connected") ? .green : .orange
    }

    /// Home / Work row: opens the picker (search, my location, choose on the map); Remove when set.
    private func placeRow(_ kind: HomeModel.PickKind, _ icon: String, _ title: String, _ value: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon).foregroundColor(.accentColor)
            Button { model.pickAfterSettings = kind; dismiss() } label: {
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).foregroundColor(.primary)
                    Text(value.isEmpty ? "Not set: tap to set" : value).font(.caption).foregroundColor(.secondary)
                }
            }
            Spacer()
            if !value.isEmpty { Button("Remove", role: .destructive) { model.removeHomeWork(kind) }.buttonStyle(.borderless) }
            else { Image(systemName: "chevron.right").foregroundColor(.secondary) }
        }
    }
}

/// The original Pillion screen-mirroring UI (Compose), full screen, with a way back.
struct MirroringScreen: View {
    @ObservedObject var bridge: BroadcastBridge
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack(alignment: .topLeading) {
            ComposeScreen { bridge.makeViewController() }
                .ignoresSafeArea()
            BroadcastPickerHost(bridge: bridge)
                .frame(width: 44, height: 44)
                .position(x: -200, y: -200)   // kept in the hierarchy but off-screen
                .allowsHitTesting(false)
            Button { dismiss() } label: {
                Label("Waypoint", systemImage: "chevron.left")
                    .font(.system(size: 13, weight: .semibold))
                    .padding(.horizontal, 10).padding(.vertical, 6)
                    .background(Color.black.opacity(0.6)).foregroundColor(.white).clipShape(Capsule())
            }
            .padding(.top, 52).padding(.leading, 12)
        }
    }
}

/// Dragging the home screen closes the keyboard (iOS 16+; on iOS 15 the tap-outside and Done key do it).
struct DismissKeyboardOnScroll: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 16.0, *) { content.scrollDismissesKeyboard(.immediately) } else { content }
    }
}

/// Map-app bottom sheet: follows the finger while dragging the handle, then settles on the nearest of three
/// heights (a flick goes on in its direction); a tap on the handle opens / closes. Reports its content height
/// (the home screen sizes the sheet to results, place and trip cards). iOS 15 compatible.
struct HomeSheet<Content: View>: View {
    @Binding var height: CGFloat
    @Binding var contentHeight: CGFloat
    let maxHeight: CGFloat
    var scrollTo: Int? = nil
    var scrollTopToken: Int = 0
    /// Results list taller than the card: it scrolls at its own height too (otherwise rows would be unreachable).
    var scrollWhenTaller = false
    @ViewBuilder var content: () -> Content
    @State private var dragStart: CGFloat?
    @State private var dragAxis: Int = 0          // 0 undecided, 1 vertical, 2 horizontal (a chip row scrolls)

    /// Content scrolls only when the card is fully open; lower down, a swipe anywhere moves the card.
    @State private var handleDrag = false      // the handle's drag runs: the card's own drag stays out of it
    @State private var cardIgnored = false
    private var scrolls: Bool { dragStart == nil && (height >= maxHeight - 12 || (scrollWhenTaller && contentHeight + 26 > height + 1)) }

    var body: some View {
        VStack(spacing: 0) {
            Capsule().fill(Color.secondary.opacity(0.45)).frame(width: 40, height: 5)
                .frame(maxWidth: .infinity).frame(height: 26)
                .contentShape(Rectangle())
                .gesture(drag(minimum: 0, handle: true))
                .accessibilityLabel(height > WaypointHome.peek + 10 ? "Show the map" : "Show all cards")
                .accessibilityAddTraits(.isButton)
            Group {
                if scrolls {
                    ScrollViewReader { proxy in
                        ScrollView(showsIndicators: false) {
                            VStack(spacing: 0) {
                                Color.clear.frame(height: 0).id("sheet-top")
                                content()
                            }
                            .padding(.horizontal, 16).padding(.bottom, 30)
                            .background(GeometryReader { g in Color.clear.preference(key: SheetContentHeight.self, value: g.size.height) })
                        }
                        .onChange(of: scrollTo) { t in if let t = t { withAnimation { proxy.scrollTo(t, anchor: .center) } } }
                        .onChange(of: scrollTopToken) { _ in withAnimation { proxy.scrollTo("sheet-top", anchor: .top) } }
                    }
                } else {
                    // fixed: top of the content, clipped by the card (no inner scrolling)
                    VStack(spacing: 0) { content() }
                        .padding(.horizontal, 16).padding(.bottom, 30)
                        .fixedSize(horizontal: false, vertical: true)
                        .background(GeometryReader { g in Color.clear.preference(key: SheetContentHeight.self, value: g.size.height) })
                        .frame(maxHeight: .infinity, alignment: .top)
                        .clipped()
                }
            }
            .onPreferenceChange(SheetContentHeight.self) { contentHeight = $0 }
        }
        .frame(maxWidth: .infinity)
        .frame(height: height, alignment: .top)
        .contentShape(Rectangle())
        // below full height: the whole card follows a vertical swipe (buttons still take taps, chip rows still scroll sideways)
        .simultaneousGesture(drag(minimum: 10, handle: false), including: scrolls ? .subviews : .all)
        .background(RoundedCornersTop(radius: 22).fill(Color(.systemGroupedBackground))
            .shadow(color: .black.opacity(0.22), radius: 10, y: -2).ignoresSafeArea(edges: .bottom))
        .frame(maxHeight: .infinity, alignment: .bottom)
        .ignoresSafeArea(edges: .bottom)
    }

    private func drag(minimum: CGFloat, handle: Bool) -> some Gesture {
        DragGesture(minimumDistance: minimum, coordinateSpace: .global)
            .onChanged { v in
                if handle { handleDrag = true } else {
                    if handleDrag { cardIgnored = true }
                    if cardIgnored { return }
                }
                if dragAxis == 0 && minimum > 0 {
                    dragAxis = abs(v.translation.height) >= abs(v.translation.width) ? 1 : 2
                }
                if dragAxis == 2 { return }
                if dragStart == nil { dragStart = height }
                height = min(maxHeight + 20, max(WaypointHome.peek - 40, (dragStart ?? height) - v.translation.height))
            }
            .onEnded { v in
                if handle { handleDrag = false } else if cardIgnored { cardIgnored = false; return }
                let horizontal = dragAxis == 2
                dragAxis = 0
                if horizontal { return }
                let start = dragStart ?? height
                dragStart = nil
                // two heights only: low and fully open
                let detents = [WaypointHome.peek, maxHeight]
                let target: CGFloat
                let fling = v.predictedEndTranslation.height - v.translation.height     // how far it would still travel
                if abs(v.translation.height) < 5 {
                    target = height < maxHeight - 10 ? maxHeight : WaypointHome.peek          // tap: open / lower
                } else if abs(fling) > 60 {
                    // a flick: the next height in its direction
                    target = fling < 0 ? (detents.first { $0 > height + 10 } ?? maxHeight) : (detents.last { $0 < height - 10 } ?? WaypointHome.peek)
                } else {
                    target = detents.min { abs($0 - height) < abs($1 - height) } ?? WaypointHome.peek
                }
                _ = start
                withAnimation(.spring(response: 0.35, dampingFraction: 0.86)) { height = target }
            }
    }
}

private struct SheetContentHeight: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

/// Settings > Saved places > a place: the editor form, closing back to the list.
private struct SavedPlaceRowForm: View {
    @ObservedObject var model: HomeModel
    let place: SavedPlace
    @Environment(\.dismiss) private var dismiss
    var body: some View { SavedPlaceForm(model: model, place: place, onDone: { dismiss() }) }
}
