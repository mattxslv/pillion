import SwiftUI

/// Small floating "NAV TEST" button over the Compose UI that opens the native-nav controls.
/// Mirroring is untouched; only one of the two can own the dash connection at a time.
struct NativeNavButton: View {
    @State private var open = false
    @ObservedObject private var session = NativeNavSession.shared

    var body: some View {
        Button(action: { open = true }) {
            Text(session.running ? "NAV TEST ●" : "NAV TEST")
                .font(.system(size: 12, weight: .bold))
                .padding(.horizontal, 10).padding(.vertical, 6)
                .background(session.running ? Color.green : Color.black.opacity(0.6))
                .foregroundColor(.white)
                .clipShape(Capsule())
        }
        .sheet(isPresented: $open) { NativeNavPanel() }
    }
}

struct NativeNavPanel: View {
    @ObservedObject private var session = NativeNavSession.shared
    @State private var nativeInfo = false
    @State private var scriptBase = ScriptEngine.shared.baseURL
    @AppStorage("nativenav.destination") private var destination = ""
    @State private var bugNote = ""
    @State private var mapStatus = ""
    private let mapTimer = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Color.clear.frame(height: 0).onAppear { session.preloadPlaces() }
                Text("Native navigation").font(.title2).bold()
                Text("Draws navigation on the dash without screen mirroring. Stop mirroring and close StreetCross first. Test while parked; lock the phone and check the TFT keeps updating.")
                    .font(.footnote).foregroundColor(.secondary)

                Picker("Mode", selection: $session.mode) {
                    ForEach(NativeNavSession.Mode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                Picker("Map colours", selection: $session.themeMode) {
                    Text("Auto (sunset)").tag("auto"); Text("Day").tag("day"); Text("Night").tag("night")
                }
                .pickerStyle(.segmented)
                Toggle("Full screen map (no left panel)", isOn: $session.fullMap)
                Toggle("Start automatically (also when iOS wakes the app)", isOn: $session.autoStart)
                Toggle("Location pill in the Dynamic Island", isOn: $session.showLocationPill)
                // Dash overlays (EXPERIMENTAL, see NativeNavSession).
                Picker("Dash text strip", selection: $session.stripMode) {
                    Text("Blank").tag(0); Text("Auto").tag(1); Text("Original").tag(2)
                }
                .pickerStyle(.segmented)
                Picker("Dash +/− buttons", selection: $session.hideZoomMode) {
                    Text("Show").tag(0); Text("Hide while moving").tag(1); Text("Always hide").tag(2)
                }
                .pickerStyle(.segmented)
                Text("Hidden buttons ignore the zoom switches (dash firmware). \"Hide while moving\" shows them again when you stop; while riding the map zooms by itself with speed. The dark strip is drawn by the dash and can't be removed; Blank only clears its text.")
                    .font(.caption2).foregroundColor(.secondary)
                Toggle("Also send native dash guidance (svc 1–4)", isOn: $nativeInfo)
                    .onChange(of: nativeInfo) { session.sendNativeInfo = $0 }

                // Destination: suggestions as you type (offline places pack + Photon), or Go = best match
                // (offline places, Nominatim, Photon) → Valhalla motorcycle route → OSM map.
                HStack {
                    TextField("Destination (shop, place, address or lat,lon)", text: $destination)
                        .textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
                        .onChange(of: destination) { session.updateSuggestions($0) }
                    Button("Go") { session.navigate(to: destination) }
                        .buttonStyle(.borderedProminent)
                        .disabled(!session.running || destination.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                if !session.suggestions.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        if !session.suggestionsTitle.isEmpty {
                            Text(session.suggestionsTitle).font(.caption.bold()).foregroundColor(.orange).padding(.vertical, 4)
                        }
                        ForEach(session.suggestions) { s in
                            Button { destination = s.name; session.pick(s) } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(s.name).font(.subheadline.bold()).foregroundColor(.primary).lineLimit(1)
                                    Text([s.address, s.km >= 0 ? String(format: "%.1f km", s.km) : "", s.category]
                                            .filter { !$0.isEmpty }.joined(separator: " · "))
                                        .font(.caption).foregroundColor(.secondary).lineLimit(1)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 6)
                            }
                            Divider()
                        }
                        Text(session.placesAttribution).font(.caption2).foregroundColor(.secondary)
                    }
                }
                Text(session.mode == .live ? "Live GPS: guides you there for real." : "Demo/Test: simulates the ride from where you are (parked test).")
                    .font(.caption2).foregroundColor(.secondary)
                if !session.navStatus.isEmpty {
                    Text(session.navStatus).font(.caption.monospaced())
                }

                // Performance: frame size vs frame rate, CPU use, experimental Bluetooth pipelining.
                Text("Performance").font(.headline)
                Picker("Frame size", selection: $session.jpegTargetKB) {
                    Text("Fast 4.5 KB").tag(4.5); Text("Balanced 7.5 KB").tag(7.5); Text("Sharp 9 KB").tag(9.0)
                }
                .pickerStyle(.segmented)
                Toggle("Use all phone power (no CPU limit)", isOn: $session.fullPower)
                Toggle("Sharper JPEG encoder (optimised tables)", isOn: $session.jpgeEncoder)
                Toggle("Draw for when the frame is seen (latency compensation)", isOn: $session.latencyComp)
                Picker("Pacing", selection: $session.fpsCap) {
                    Text("6 fps (default)").tag(6); Text("5 fps").tag(5); Text("8 fps (flickered 12-27)").tag(8); Text("10 fps (flickered)").tag(10); Text("Max (flickered)").tag(0)
                }
                .pickerStyle(.segmented)
                Picker("Bluetooth pipelining", selection: $session.pipelineDepth) {
                    Text("Off (stop-and-wait)").tag(1); Text("2 frames — EXPERIMENTAL").tag(2)
                }
                .pickerStyle(.segmented)
                Toggle("Per-frame timing in the log", isOn: $session.diag)
                Text("Bluetooth moves about 50 KB/s, so the frame size sets the frame rate (6.5 KB ≈ 6 fps, 4.5 KB ≈ 8 fps). Pacing never sends two pictures closer than 1/fps: at 8 fps and above the NMAX dash flashes its map black now and then (bike tests 12-21, 12-27), so keep 6 or 5. Pipelining sends the next frame before the dash has acknowledged the last one (unverified on the NMAX; it falls back by itself if the dash stops answering, and applies on the next connection).")
                    .font(.caption2).foregroundColor(.secondary)
                if !session.perfLine.isEmpty { Text(session.perfLine).font(.caption2.monospaced()) }

                // Offline map: OpenStreetMap pack stored on the phone (the script does the work).
                Text("Offline map").font(.headline)
                Text(mapStatus.isEmpty ? "Checking…" : mapStatus).font(.caption.monospaced())
                HStack {
                    Button("Download / update map") { Self.onScript { $0.downloadMap() } }
                        .buttonStyle(.borderedProminent)
                    Button("Delete") { Self.onScript { $0.deleteMap() } }
                        .buttonStyle(.bordered)
                }
                Text("Downloads once over Wi-Fi; afterwards the map works with no signal. Keep the app open while it downloads.")
                    .font(.caption2).foregroundColor(.secondary)

                // Bug report: everything needed to see what went wrong, no photos needed.
                Text("Report a bug").font(.headline)
                TextField("What went wrong? (optional)", text: $bugNote)
                    .textFieldStyle(.roundedBorder)
                Button("Report bug (last 5 min of the dash + log)") {
                    session.reportBug(note: bugNote); bugNote = ""
                }
                .buttonStyle(.borderedProminent).tint(.red)
                Text("Saved in Files › On My iPhone › Pillion › BugReports and opens the share sheet — send the zip to your PC.")
                    .font(.caption2).foregroundColor(.secondary)

                // Same actions as the bike's switches (zoom +/- etc.), for testing or if a switch is not mapped.
                Text("Dash controls").font(.headline)
                HStack {
                    Button("Zoom \u{2212}") { session.command("zoomOut") }
                    Button("Zoom +") { session.command("zoomIn") }
                    Button("Overview") { session.command("overview") }
                    Button("3D") { session.command("tilt") }
                }.buttonStyle(.bordered).font(.caption)
                HStack {
                    Button("Start route") { session.command("start") }
                    Button("Stop") { session.command("stop") }
                    Button("Go home") { session.command("home") }
                    Button("Go office") { session.command("work") }
                    Button("Map only") { session.command("map") }
                }.buttonStyle(.bordered).font(.caption)
                TextField("Test dash on PC: IP shown by run-fake-dash (empty = bike)", text: $session.pcDash)
                    .textFieldStyle(.roundedBorder).keyboardType(.decimalPad)
                TextField("Home (place, address or lat,lon)", text: $session.home)
                    .textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
                TextField("Office (place, address or lat,lon)", text: $session.work)
                    .textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
                HStack {
                    Button("Home = here") { session.setPlaceHere(home: true) }.buttonStyle(.bordered)
                    Button("Office = here") { session.setPlaceHere(home: false) }.buttonStyle(.bordered)
                    Button("Go home") { session.command("home") }.buttonStyle(.bordered).disabled(!session.running)
                }
                if !session.recents.isEmpty {
                    Text("Recent").font(.headline)
                    ForEach(session.recents, id: \.self) { r in
                        Button(action: { session.goRecent(r) }) {
                            Label(r.label, systemImage: r.shared ? "map" : "magnifyingglass").lineLimit(1)
                        }
                        .disabled(!session.running && !r.shared)
                    }
                    Button("Clear recent") { session.clearRecents() }.font(.caption)
                }

                // What the dash is (or would be) receiving.
                Group {
                    if let img = session.preview {
                        Image(uiImage: img).resizable().interpolation(.none).aspectRatio(contentMode: .fit)
                    } else {
                        Rectangle().fill(Color.black).aspectRatio(480.0 / 234.0, contentMode: .fit)
                            .overlay(Text("preview appears after Start").foregroundColor(.gray).font(.caption))
                    }
                }
                .cornerRadius(8)

                Text("Status: \(session.status)").font(.caption.monospaced())
                HStack {
                    Button(session.running ? "Stop" : "Start") {
                        if session.running { session.stop() } else { session.sendNativeInfo = nativeInfo; session.start() }
                    }
                    .buttonStyle(.borderedProminent)
                    if session.mode == .demo && session.running {
                        Button("Wrong turn") { session.deviate() }.buttonStyle(.bordered)
                    }
                    Button("Share log") { DebugLogShare.present() }.buttonStyle(.bordered)
                }

                Divider()
                Text("Navigation script (hot reload)").font(.headline)
                Text(session.scriptInfo).font(.caption.monospaced()).foregroundColor(.secondary)
                TextField("Script URL", text: $scriptBase)
                    .textFieldStyle(.roundedBorder).font(.caption.monospaced())
                    .autocapitalization(.none).disableAutocorrection(true)
                HStack {
                    Button("Reload script") {
                        ScriptEngine.shared.baseURL = scriptBase
                        session.reloadScript()
                    }
                    .buttonStyle(.borderedProminent)
                    Button("Use GitHub") {
                        scriptBase = ScriptEngine.defaultBase
                        ScriptEngine.shared.baseURL = scriptBase
                    }
                    .buttonStyle(.bordered)
                }
                Text("GitHub = latest pushed version. For instant updates from your PC run serve-phone-js.cmd and enter the address it prints (same Wi-Fi).")
                    .font(.caption2).foregroundColor(.secondary)
            }
            .padding(20)
        }
        .onReceive(mapTimer) { _ in
            Self.onScript { e in
                let s = e.mapStatus
                DispatchQueue.main.async { if mapStatus != s { mapStatus = s } }
            }
            session.pollShareChoices()
        }
    }

    /// Runs on the script queue, loading the script first if the session has not started yet.
    static func onScript(_ body: @escaping (ScriptEngine) -> Void) {
        let e = ScriptEngine.shared
        e.queue.async {
            if !e.isReady { e.load(fetch: false) }
            body(e)
        }
    }
}
