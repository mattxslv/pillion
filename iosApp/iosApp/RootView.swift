import SwiftUI

/// The iOS app opens on Waypoint's own navigation screen (WaypointHome). The original Pillion
/// screen-mirroring UI is kept complete behind Settings › Screen mirroring (MirroringScreen hosts the
/// Compose screen and the off-screen broadcast picker exactly as before).
struct RootView: View {
    var body: some View {
        AppScreens()   // the hot-updated web screens (WebShell.swift), or WaypointHome when they are off
    }
}
