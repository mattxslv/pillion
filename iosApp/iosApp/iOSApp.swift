import SwiftUI

/// Starts native navigation at launch (also a background relaunch by iOS for a location change, where no
/// window appears), so it runs without opening the app and pressing Start.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        NativeNavSession.shared.autoStartIfWanted()
        return true
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate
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
