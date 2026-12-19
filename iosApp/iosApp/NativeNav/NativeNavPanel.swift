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

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Native navigation").font(.title2).bold()
                Text("Draws navigation on the dash without screen mirroring. Stop mirroring and close StreetCross first. Test while parked; lock the phone and check the TFT keeps updating.")
                    .font(.footnote).foregroundColor(.secondary)

                Picker("Mode", selection: $session.mode) {
                    ForEach(NativeNavSession.Mode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                Toggle("Night theme", isOn: $session.night)
                Toggle("Full screen map (no left panel)", isOn: $session.fullMap)
                Toggle("Also send native dash guidance (svc 1–4)", isOn: $nativeInfo)
                    .onChange(of: nativeInfo) { session.sendNativeInfo = $0 }

                // Online destination: Nominatim search → Valhalla motorcycle route → OSM corridor map.
                HStack {
                    TextField("Destination (place, address or lat,lon)", text: $destination)
                        .textFieldStyle(.roundedBorder).autocapitalization(.none).disableAutocorrection(true)
                    Button("Go") { session.navigate(to: destination) }
                        .buttonStyle(.borderedProminent)
                        .disabled(!session.running || destination.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                Text(session.mode == .live ? "Live GPS: guides you there for real." : "Demo/Test: simulates the ride from where you are (parked test).")
                    .font(.caption2).foregroundColor(.secondary)
                if !session.navStatus.isEmpty {
                    Text(session.navStatus).font(.caption.monospaced())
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
    }
}
