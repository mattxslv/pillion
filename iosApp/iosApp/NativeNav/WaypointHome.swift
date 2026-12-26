import SwiftUI

/// The app's main screen: dash status, what the dash shows, a destination field, quick places and recents.
/// Everything else lives in Settings (gear). Screen mirroring (the original Pillion UI) is still there, under
/// Settings › Screen mirroring, so nothing of it is lost; it just is not the first thing a rider sees.
struct WaypointHome: View {
    @ObservedObject private var session = NativeNavSession.shared
    @StateObject private var bridge = BroadcastBridge()
    @AppStorage("nativenav.destination") private var destination = ""
    @State private var showSettings = false
    @State private var showMirroring = false
    @State private var showDestination = false
    @Environment(\.scenePhase) private var scenePhase
    @FocusState private var typing: Bool
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    statusCard
                    if let d = session.destination { destinationCard(d) }
                    previewCard
                    destinationCard
                    quickRow
                    if !session.recents.isEmpty { recentsCard }
                    Text("Share any place from Google Maps or Apple Maps to Waypoint and the route starts on the dash, even with the app closed.")
                        .font(.footnote).foregroundColor(.secondary).padding(.horizontal, 4)
                }
                .padding(16)
            }
            .background(Color(.systemGroupedBackground).ignoresSafeArea())
            .navigationTitle("Waypoint")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
            }
            .onAppear { session.preloadPlaces() }
            .onReceive(tick) { _ in session.pollShareChoices(); session.pollDestination() }
            // A destination was just found while the app is open: ask before anything starts.
            .onChange(of: session.destination?.state ?? "none") { st in
                if st == "choosing" && scenePhase == .active { showDestination = true }
                else if st == "none" { showDestination = false }
            }
            .sheet(isPresented: $showDestination) { DestinationSheet(onNotThis: notThisPlace) }
            .sheet(isPresented: $showSettings) { WaypointSettings(showMirroring: $showMirroring) }
            .fullScreenCover(isPresented: $showMirroring) { MirroringScreen(bridge: bridge) }
        }
        .navigationViewStyle(.stack)
    }

    /// Wrong place: end it, put the name back in the field and show the other candidates.
    private func notThisPlace() {
        showDestination = false
        let label = session.destination?.label ?? ""
        session.notThisPlace()
        if !label.isEmpty { destination = label; session.updateSuggestions(label) }
        typing = true
    }

    // MARK: cards

    /// Where the route goes, with the phone-size overview (the dash's own overview is too small to check).
    private func destinationCard(_ d: NativeNavSession.DestinationInfo) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: d.state == "choosing" ? "questionmark.circle.fill" : "location.fill")
                    .foregroundColor(d.state == "choosing" ? .orange : .accentColor)
                VStack(alignment: .leading, spacing: 2) {
                    Text(d.state == "choosing" ? "Is this the place?" : "On the way to").font(.caption).foregroundColor(.secondary)
                    Text(d.label.isEmpty ? "Destination" : d.label).font(.headline).lineLimit(2)
                }
                Spacer()
                if d.km > 0 { Text(String(format: "%.1f km", d.km)).font(.subheadline.monospacedDigit()).foregroundColor(.secondary) }
            }
            if !d.verified {
                Label("Not fully verified: check the pin", systemImage: "exclamationmark.triangle.fill")
                    .font(.caption).foregroundColor(.orange)
            }
            if let img = session.destinationPreview {
                Image(uiImage: img).resizable().aspectRatio(contentMode: .fit).cornerRadius(10)
                    .onTapGesture { showDestination = true }
            }
            HStack(spacing: 10) {
                if d.state == "choosing" {
                    Button { session.command("start") } label: { Label("Start route", systemImage: "play.fill").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent)
                }
                Button { showDestination = true } label: { Label("Overview", systemImage: "arrow.up.left.and.arrow.down.right").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered)
                Button(role: .destructive) { notThisPlace() } label: { Label("Not this", systemImage: "mappin.slash").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered)
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground))
        .cornerRadius(14)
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
                    if !session.placesAttribution.isEmpty {
                        Text(session.placesAttribution).font(.caption2).foregroundColor(.secondary).padding(.top, 4)
                    }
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

/// Full-screen check of the destination: the big overview map, how the place was found, and the choice to
/// start, say it is the wrong place, or cancel. Nothing starts until "Start route" (or the bike's double +).
struct DestinationSheet: View {
    @ObservedObject private var session = NativeNavSession.shared
    @Environment(\.dismiss) private var dismiss
    let onNotThis: () -> Void

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let img = session.destinationPreview {
                        Image(uiImage: img).resizable().aspectRatio(contentMode: .fit).cornerRadius(12)
                    } else {
                        Rectangle().fill(Color(.tertiarySystemGroupedBackground)).aspectRatio(480.0 / 540.0, contentMode: .fit)
                            .overlay(Text("Drawing the map…").foregroundColor(.secondary)).cornerRadius(12)
                    }
                    if let d = session.destination {
                        Text(d.label.isEmpty ? "Destination" : d.label).font(.title3.bold())
                        if !howText(d).isEmpty { Text(howText(d)).font(.subheadline).foregroundColor(.secondary) }
                        if !d.verified {
                            Label("Not fully verified: check the pin before you ride", systemImage: "exclamationmark.triangle.fill")
                                .font(.subheadline).foregroundColor(.orange)
                        }
                        if d.km > 0 {
                            Text(String(format: "%.1f km · %.0f min", d.km, d.min) + (d.routes > 1 ? " · \(d.routes) routes (zoom +/− on the bike switches)" : ""))
                                .font(.subheadline)
                        }
                        if d.state == "choosing" {
                            Button { session.command("start"); dismiss() } label: {
                                Label("Start route", systemImage: "play.fill").frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.borderedProminent).controlSize(.large)
                        }
                        Button { onNotThis() } label: { Label("Not this place", systemImage: "mappin.slash").frame(maxWidth: .infinity) }
                            .buttonStyle(.bordered).controlSize(.large)
                        if d.state == "choosing" {
                            Button("Cancel", role: .cancel) { session.command("stop"); dismiss() }.frame(maxWidth: .infinity)
                        }
                    } else {
                        Text("No destination.").foregroundColor(.secondary)
                    }
                    Text("Map © OpenStreetMap contributors · Places © Overture Maps Foundation").font(.caption2).foregroundColor(.secondary)
                }
                .padding(16)
            }
            .navigationTitle(session.destination?.state == "choosing" ? "Is this the place?" : "Route overview")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarTrailing) { Button("Done") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
    }

    private func howText(_ d: NativeNavSession.DestinationInfo) -> String {
        switch d.how {
        case "searched": return "Found by your search"
        case "picked from the list": return "The place you picked from the list"
        case "address only": return "Approximate: the shared address, not the business itself"
        case "nearest of several": return "Several places with this name: this is the nearest one"
        case "": return ""
        default: return "Found: \(d.how)"
        }
    }
}

/// Settings: the options a rider changes, grouped; the full test panel stays reachable under Advanced.
struct WaypointSettings: View {
    @Binding var showMirroring: Bool
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var session = NativeNavSession.shared
    @State private var mapStatus = ""
    @State private var bugNote = ""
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
                    Button("Download / update map") { NativeNavPanel.onScript { $0.downloadMap() } }
                    Button("Delete map", role: .destructive) { NativeNavPanel.onScript { $0.deleteMap() } }
                    Text("Downloads once over Wi-Fi (the map and the Philippine places list); afterwards everything works with no signal. Keep the app open while it downloads.")
                        .font(.caption2).foregroundColor(.secondary)
                }
                Section("Home and office") {
                    TextField("Home (place, address or lat,lon)", text: $session.home)
                        .autocapitalization(.none).disableAutocorrection(true)
                    TextField("Office (place, address or lat,lon)", text: $session.work)
                        .autocapitalization(.none).disableAutocorrection(true)
                    HStack {
                        Button("Home = here") { session.setPlaceHere(home: true) }
                        Spacer()
                        Button("Office = here") { session.setPlaceHere(home: false) }
                    }
                    .buttonStyle(.bordered)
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
                    Button("Update navigation script (GitHub)") {
                        ScriptEngine.shared.baseURL = ScriptEngine.defaultBase
                        session.reloadScript()
                    }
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
                }
            }
            .navigationTitle("Settings")
            .toolbar { ToolbarItem(placement: .navigationBarTrailing) { Button("Done") { dismiss() } } }
            .onReceive(tick) { _ in
                NativeNavPanel.onScript { e in
                    let s = e.mapStatus
                    DispatchQueue.main.async { if mapStatus != s { mapStatus = s } }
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
