import SwiftUI

@main
struct iOSApp: App {
    var body: some Scene {
        WindowGroup {
            RootView()
                .ignoresSafeArea()
                // waypointnav://share?t=<shared text> (from the "Waypoint Nav" share extension)
                .onAppear { NativeNavSession.shared.installShareObserver() }
                .onOpenURL { url in
                    guard url.scheme == "waypointnav" else { return }
                    let t = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                        .queryItems?.first(where: { $0.name == "t" })?.value
                    NativeNavSession.shared.handleShared(t)
                }
        }
    }
}
