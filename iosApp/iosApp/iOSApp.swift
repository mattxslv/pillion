import SwiftUI

@main
struct iOSApp: App {
    var body: some Scene {
        WindowGroup {
            RootView()
                .ignoresSafeArea()
                // pillionnav://share?t=<shared text> (from the "Pillion Nav" share extension)
                .onAppear { NativeNavSession.shared.installShareObserver() }
                .onOpenURL { url in
                    guard url.scheme == "pillionnav" else { return }
                    let t = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                        .queryItems?.first(where: { $0.name == "t" })?.value
                    NativeNavSession.shared.handleShared(t)
                }
        }
    }
}
