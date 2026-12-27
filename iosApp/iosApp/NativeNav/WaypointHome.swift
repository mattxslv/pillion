import SwiftUI

/// The app's main screen: dash status, what the dash shows, a destination field, quick places and recents.
/// Everything else lives in Settings (gear). Screen mirroring (the original Pillion UI) is still there, under
/// Settings › Screen mirroring, so nothing of it is lost; it just is not the first thing a rider sees.
struct WaypointHome: View {
    @ObservedObject private var session = NativeNavSession.shared
    @ObservedObject private var dest = DestinationController.shared
    @StateObject private var bridge = BroadcastBridge()
    @AppStorage("nativenav.destination") private var destination = ""
    @State private var showSettings = false
    @State private var showMirroring = false
    @State private var showConfirm = false
    /// Full-screen map (tap the dash picture).
    @State private var showMap = false
    /// The request/state the confirmation screen last opened for by itself (it opens once per request and state).
    @State private var autoOpenedFor = ""
    @Environment(\.scenePhase) private var scenePhase
    @FocusState private var typing: Bool
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    statusCard
                    requestStatus
                    if let d = dest.info { destinationCard(d) }
                    previewCard
                    destinationCard
                    quickRow
                    if !session.recents.isEmpty { recentsCard }
                    Text("Share any place from Google Maps or Apple Maps to Waypoint and the route starts on the dash, even with the app closed.")
                        .font(.footnote).foregroundColor(.secondary).padding(.horizontal, 4)
                }
                .padding(16)
                // (On the content, not next to the mirroring cover: one full-screen cover per view.)
                .fullScreenCover(isPresented: $showConfirm) { DestinationConfirmView(onChangeDestination: changeDestination) }
            }
            .background(Color(.systemGroupedBackground).ignoresSafeArea())
            .navigationTitle("Waypoint")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
            }
            .onAppear {
                session.preloadPlaces()
                dest.setHomeVisible(true)
                #if DEBUG
                if dest.startDemoIfRequested() { showConfirm = true }
                #endif
            }
            .onDisappear { dest.setHomeVisible(false) }
            .onReceive(tick) { _ in session.pollShareChoices(); dest.poll() }
            // A destination needs the rider (choice, check, problem) while the app is open: show the check screen.
            .onChange(of: attentionKey) { _ in autoOpenConfirm() }
            .onChange(of: scenePhase) { ph in if ph == .active { autoOpenConfirm() } }
            .sheet(isPresented: $showSettings) { WaypointSettings(showMirroring: $showMirroring) }
            .fullScreenCover(isPresented: $showMirroring) { MirroringScreen(bridge: bridge) }
        }
        .navigationViewStyle(.stack)
    }

    private var attentionKey: String {
        guard let i = dest.info, i.needsAttention else { return "" }
        return "\(i.reqId ?? i.label ?? "")|\(i.state)"
    }

    private func autoOpenConfirm() {
        let key = attentionKey
        guard !key.isEmpty, scenePhase == .active, key != autoOpenedFor, !showSettings, !showMirroring, !showMap else { return }
        autoOpenedFor = key
        showConfirm = true
    }

    /// Wrong place / change destination (the check screen or the card already cancelled it): put the name
    /// back in the field and show the other suggestions.
    private func changeDestination() {
        showConfirm = false
        let label = dest.info?.query?.name ?? dest.info?.label ?? ""
        if !label.isEmpty { destination = label; session.updateSuggestions(label) }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { typing = true }
    }

    // MARK: cards

    /// Where the route goes: verification state, a small map from our own renderer, and the way to the full check.
    private func destinationCard(_ d: DestInfo) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: d.needsAttention ? "questionmark.circle.fill" : "location.fill")
                    .foregroundColor(d.needsAttention ? .orange : .accentColor)
                VStack(alignment: .leading, spacing: 2) {
                    Text(cardCaption(d)).font(.caption).foregroundColor(.secondary)
                    Text(d.displayName).font(.headline).lineLimit(2)
                }
                Spacer()
                if let km = d.route?.km ?? d.km, km > 0 {
                    Text(String(format: "%.1f km", km)).font(.subheadline.monospacedDigit()).foregroundColor(.secondary)
                }
            }
            if let b = d.banner {
                Label(b.title, systemImage: b.symbol).font(.caption.weight(.semibold))
                    .foregroundColor(DestinationConfirmView.bannerColor(b))
            }
            if let e = d.error, !e.message.isEmpty {
                Text(e.message).font(.caption).foregroundColor(.secondary).lineLimit(3)
            }
            if let img = dest.cardImage {
                Image(uiImage: img).resizable().aspectRatio(contentMode: .fit).cornerRadius(10)
                    .onTapGesture { showConfirm = true }
            }
            HStack(spacing: 10) {
                Button { showConfirm = true } label: {
                    Label(d.needsAttention ? "Check destination" : "Map", systemImage: "map").frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                Button(role: .destructive) { dest.cancel(); changeDestination() } label: {
                    Label("Not this", systemImage: "mappin.slash").frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground))
        .cornerRadius(14)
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

    private func cardCaption(_ d: DestInfo) -> String {
        switch d.state {
        case "resolving": return "Looking it up…"
        case "needs_choice": return "Saved — open to choose the branch"
        case "needs_confirmation": return "Saved — open to confirm"
        case "choosing": return "Is this the place?"
        case "confirmed": return "Confirmed"
        case "navigating": return "On the way to"
        case "unresolved", "error": return "Destination problem"
        default: return "Destination"
        }
    }

    private var statusCard: some View {
        HStack(spacing: 14) {
            Circle().fill(statusColor).frame(width: 14, height: 14)
            VStack(alignment: .leading, spacing: 3) {
                Text(session.running ? "Navigation on" : "Navigation off").font(.headline)
                Text(session.status).font(.caption.monospaced()).foregroundColor(.secondary).lineLimit(2)
            }
            Spacer()
            Button(session.running ? "Stop" : "Start") { session.running ? session.stop() : session.start() }
                .buttonStyle(.borderedProminent)
                .tint(session.running ? .red : .green)
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground))
        .cornerRadius(14)
    }

    private var statusColor: Color {
        if !session.running { return .gray }
        let s = session.status.lowercased()
        if s.contains("auth") || s.contains("stream") || s.contains("frames") || s.contains("connected") { return .green }
        return .orange
    }

    private var previewCard: some View {
        Group {
            if let img = session.preview {
                Image(uiImage: img).resizable().interpolation(.none).aspectRatio(contentMode: .fit)
                    .overlay(alignment: .bottomTrailing) {
                        Image(systemName: "arrow.up.left.and.arrow.down.right").font(.caption.weight(.bold))
                            .padding(7).background(.ultraThinMaterial, in: Circle()).padding(8)
                    }
            } else {
                Rectangle().fill(Color.black).aspectRatio(480.0 / 234.0, contentMode: .fit)
                    .overlay(
                        VStack(spacing: 6) {
                            Image(systemName: "motorcycle").font(.title).foregroundColor(.gray)
                            Text(session.running ? "Waiting for the dash…" : "The dash picture appears here")
                                .font(.caption).foregroundColor(.gray)
                        })
            }
        }
        .cornerRadius(14)
        .contentShape(Rectangle())
        .onTapGesture { showMap = true }
        .accessibilityAddTraits(.isButton)
        .accessibilityHint("Opens the full map")
        .fullScreenCover(isPresented: $showMap) {
            MapBrowserView(onCheckDestination: { DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { showConfirm = true } })
        }
    }

    private var destinationCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Image(systemName: "magnifyingglass").foregroundColor(.secondary)
                TextField("Where to? Shop, place, address or lat,lon", text: $destination)
                    .autocapitalization(.none).disableAutocorrection(true)
                    .focused($typing)
                    .submitLabel(.go)
                    .onSubmit { go() }
                    .onChange(of: destination) { session.updateSuggestions($0) }
                if !destination.isEmpty {
                    Button { destination = ""; session.updateSuggestions("") } label: {
                        Image(systemName: "xmark.circle.fill").foregroundColor(.secondary)
                    }
                }
            }
            .padding(12)
            .background(Color(.tertiarySystemGroupedBackground))
            .cornerRadius(10)

            if !session.suggestions.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    if !session.suggestionsTitle.isEmpty {
                        Text(session.suggestionsTitle).font(.caption.bold()).foregroundColor(.orange).padding(.vertical, 6)
                    }
                    ForEach(session.suggestions) { s in
                        Button { destination = s.name; typing = false; session.pick(s) } label: {
                            HStack(spacing: 10) {
                                Image(systemName: "mappin.circle").foregroundColor(.accentColor)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(s.name).font(.subheadline.bold()).foregroundColor(.primary).lineLimit(1)
                                    Text([s.address, s.km >= 0 ? String(format: "%.1f km", s.km) : "", s.category]
                                            .filter { !$0.isEmpty }.joined(separator: " · "))
                                        .font(.caption).foregroundColor(.secondary).lineLimit(1)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
                        }
                        Divider()
                    }
                    Text(session.placesAttribution.isEmpty
                         ? "Places © Overture Maps Foundation · Search © OpenStreetMap contributors (Nominatim, Photon)"
                         : session.placesAttribution)
                        .font(.caption2).foregroundColor(.secondary).padding(.top, 4)
                }
            }

            HStack {
                Button { go() } label: { Label("Go", systemImage: "arrow.triangle.turn.up.right.diamond.fill").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent)
                    .disabled(destination.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            if !session.navStatus.isEmpty {
                Text(session.navStatus).font(.caption.monospaced()).foregroundColor(.secondary)
            }
            if !session.running {
                Text("Start navigation (or connect the bike) and the route goes to the dash.").font(.caption2).foregroundColor(.secondary)
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground))
        .cornerRadius(14)
    }

    private func go() {
        typing = false
        if !session.running { session.start() }
        session.navigate(to: destination)
    }

    private var quickRow: some View {
        HStack(spacing: 10) {
            quick("Home", "house.fill") { if !session.running { session.start() }; session.command("home") }
            quick("Office", "building.2.fill") { if !session.running { session.start() }; session.command("work") }
            quick("Map only", "map.fill") { session.command("map") }
            quick("End route", "xmark.circle.fill") { session.command("stop") }
        }
    }

    private func quick(_ title: String, _ icon: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon).font(.title3)
                Text(title).font(.caption2)
            }
            .frame(maxWidth: .infinity).padding(.vertical, 10)
        }
        .buttonStyle(.bordered)
    }

    private var recentsCard: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Recent").font(.headline)
                Spacer()
                Button("Clear") { session.clearRecents() }.font(.caption)
            }
            .padding(.bottom, 6)
            ForEach(session.recents, id: \.self) { r in
                Button { if !session.running { session.start() }; session.goRecent(r) } label: {
                    Label(r.label, systemImage: r.shared ? "square.and.arrow.down" : "clock")
                        .lineLimit(1).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
                }
                Divider()
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground))
        .cornerRadius(14)
    }
}

/// Settings: the options a rider changes, grouped; the full test panel stays reachable under Advanced.
struct WaypointSettings: View {
    @Binding var showMirroring: Bool
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var session = NativeNavSession.shared
    @State private var mapStatus = ""
    @State private var bugNote = ""
    /// Result of "Home = here" / "Office = here", shown under the buttons.
    @State private var placeNote = ""
    /// When the pending map-status question was sent to the script engine (nil = none pending).
    @State private var statusAskedAt: Date?
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationView {
            Form {
                Section("Riding") {
                    Toggle("Start by itself when the bike connects", isOn: $session.autoStart)
                    Toggle("Location pill in the Dynamic Island", isOn: $session.showLocationPill)
                    Picker("Mode", selection: $session.mode) {
                        ForEach(NativeNavSession.Mode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                    }
                    Text("Live GPS guides you for real. Demo ride simulates a trip from where you are (parked test).")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Dash picture") {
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
                    Text("The NMAX dash flashes black when pictures arrive faster than it can show them; 6 fps is the safe setting.")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Offline map and places") {
                    Text(mapStatus.isEmpty ? "Checking…" : mapStatus).font(.caption.monospaced())
                    Button("Download / update map") { mapStatus = "Starting the download…"; NativeNavPanel.onScript { $0.downloadMap() } }
                    Button("Delete map", role: .destructive) { mapStatus = "Deleting…"; NativeNavPanel.onScript { $0.deleteMap() } }
                    Text("Downloads once over Wi-Fi (the map and the Philippine places list); afterwards everything works with no signal. Keep the app open while it downloads.")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Verified destinations") {
                    NavigationLink(destination: PersonalPlacesView()) {
                        Label("Your checked places (\(PersonalPlacesStore.shared.places.count))", systemImage: "checkmark.seal")
                    }
                    Text("Places you confirmed on the destination check screen. Search uses them first; Waypoint never adds places by itself.")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Home and office") {
                    TextField("Home (place, address or lat,lon)", text: $session.home)
                        .autocapitalization(.none).disableAutocorrection(true)
                    TextField("Office (place, address or lat,lon)", text: $session.work)
                        .autocapitalization(.none).disableAutocorrection(true)
                    HStack {
                        Button("Home = here") { placeNote = session.setPlaceHere(home: true) }
                        Spacer()
                        Button("Office = here") { placeNote = session.setPlaceHere(home: false) }
                    }
                    .buttonStyle(.bordered)
                    if !placeNote.isEmpty { Text(placeNote).font(.caption).foregroundColor(.secondary) }
                }
                Section("Screen mirroring") {
                    Button { dismiss(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { showMirroring = true } } label: {
                        Label("Open screen mirroring (original Pillion)", systemImage: "rectangle.on.rectangle")
                    }
                    Text("Mirrors the phone screen to the dash instead of drawing the map. Stop navigation first; only one can use the dash.")
                        .font(.caption2).foregroundColor(.secondary)
                }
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
                Section("About") {
                    NavigationLink(destination: DataLicencesView()) {
                        Label("Data licences and credits", systemImage: "doc.text")
                    }
                    Text("Map data © OpenStreetMap contributors (ODbL) · Places © Overture Maps Foundation")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Help") {
                    TextField("What went wrong? (optional)", text: $bugNote)
                    Button("Report a bug (last 5 min of the dash + log)") { session.reportBug(note: bugNote); bugNote = "" }
                    Button("Share log") { DebugLogShare.present() }
                    Text("The report is saved in the app's folder in Files (BugReports) and opens the share sheet.")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Advanced") {
                    NavigationLink("Test panel (all options, dash controls, PC dash)") { NativeNavPanel() }
                    if !session.perfLine.isEmpty { Text(session.perfLine).font(.caption2.monospaced()) }
                    if !DestinationController.shared.lastStats.isEmpty {
                        Text("Destination map: " + DestinationController.shared.lastStats).font(.caption2.monospaced())
                    }
                }
            }
            .navigationTitle("Settings")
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
                    DispatchQueue.main.async { statusAskedAt = nil; if mapStatus != s { mapStatus = s } }
                }
            }
        }
        .navigationViewStyle(.stack)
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
