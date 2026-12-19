import SwiftUI

/// Small floating "NAV TEST" button over the Compose UI that opens the native-nav PoC controls.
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

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Native navigation test").font(.title2).bold()
            Text("Sends a live frame (GPS, heading, clock) to the dash without screen mirroring. Stop mirroring and close StreetCross first. Then lock the phone and watch whether the clock on the TFT keeps ticking. Test while parked.")
                .font(.footnote).foregroundColor(.secondary)
            Toggle("Also send native dash guidance (svc 2/3/4)", isOn: $nativeInfo)
                .onChange(of: nativeInfo) { session.sendNativeInfo = $0 }
            Text("Status: \(session.status)").font(.callout.monospaced())
            HStack {
                Button(session.running ? "Stop" : "Start") {
                    if session.running { session.stop() } else { session.sendNativeInfo = nativeInfo; session.start() }
                }
                .buttonStyle(.borderedProminent)
                Button("Share debug log") { DebugLogShare.present() }
                    .buttonStyle(.bordered)
            }
            Spacer()
        }
        .padding(24)
    }
}
