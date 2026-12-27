import SwiftUI

/// Full-screen map opened by tapping the dash picture on the home screen: drag to move, pinch or +/- to zoom.
/// The same renderer as the destination check (ConfirmMapView / PhoneNav.confirmFrame): our own OpenStreetMap
/// data with the rider, the route or route choices, and the destination. Browsing only: no pin placement here
/// (the destination check screen does that).
struct MapBrowserView: View {
    @ObservedObject private var dest = DestinationController.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    var onCheckDestination: () -> Void = {}

    var body: some View {
        NavigationView {
            ZStack(alignment: .bottomTrailing) {
                ConfirmMapView(controller: dest, allowsPinPlacement: false).ignoresSafeArea(edges: .bottom)
                if dest.mapLoading {
                    ProgressView().padding(8).background(.thinMaterial, in: Circle())
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top).padding(.top, 12)
                        .allowsHitTesting(false)
                }
                VStack(spacing: 0) {
                    button("plus", "Zoom in") { dest.zoom(by: 1) }
                    Divider().frame(width: 40)
                    button("minus", "Zoom out") { dest.zoom(by: -1) }
                    Divider().frame(width: 40)
                    button("location.fill", "Show my position") { dest.centerOnRider() }
                    if dest.info != nil {
                        Divider().frame(width: 40)
                        button("mappin.and.ellipse", "Show the destination") { dest.recenter() }
                    }
                }
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 10))
                .shadow(color: .black.opacity(0.15), radius: 3, y: 1)
                .padding(.trailing, 12).padding(.bottom, 40)
            }
            .navigationTitle("Map")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) { Button("Close") { dismiss() } }
                ToolbarItem(placement: .navigationBarTrailing) {
                    if dest.info != nil { Button("Destination") { dismiss(); onCheckDestination() } }
                }
            }
        }
        .navigationViewStyle(.stack)
        .onAppear { dest.setDark(scheme == .dark); dest.setMapVisible(true, browsing: true) }
        .onDisappear { dest.setMapVisible(false) }
        .onChange(of: scheme) { dest.setDark($0 == .dark) }
    }

    private func button(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44)
        }
        .accessibilityLabel(label)
    }
}
