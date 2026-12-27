import SwiftUI

/// "Is this the place?": the destination check before anything routes (docs/CONFIRM_SCREEN.md). Our own OSM
/// map at phone size (no MapKit), the verification state in plain words, the candidates, the arrival point and
/// entrances, and the rider's choices. Nothing starts until "Start navigation" (or, on older scripts, the
/// bike's double +, which is the pre-contract route-choice gate).
struct DestinationConfirmView: View {
    @ObservedObject private var dest = DestinationController.shared
    @ObservedObject private var store = PersonalPlacesStore.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    /// End this destination and go back to the search field (with the name in it).
    let onChangeDestination: () -> Void

    @State private var showList = false
    @State private var showEntrances = false
    @State private var movePin = false
    @State private var saving: PersonalPlace?
    /// "Remember this place": nil = the default (on when the rider had to check / choose, see rememberDefault).
    @State private var remember: Bool?
    @Environment(\.openURL) private var openURL
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationView {
            GeometryReader { geo in
                VStack(spacing: 0) {
                    if showsMap {
                        mapArea.frame(height: max(220, geo.size.height * 0.55))
                        Divider()
                    }
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) { panel }
                            .padding(16)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    actionBar
                }
            }
            .navigationTitle(navTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) { Button("Close") { dismiss() } }
                ToolbarItem(placement: .navigationBarTrailing) {
                    if dest.info != nil {
                        Button("Cancel trip", role: .destructive) { dest.cancel(); dismiss() }
                    }
                }
            }
        }
        .navigationViewStyle(.stack)
        .onAppear { dest.setDark(scheme == .dark); dest.setMapVisible(true) }
        .onDisappear { dest.setMapVisible(false); movePin = false }
        .onChange(of: info?.reqId) { _ in remember = nil }
        .onChange(of: scheme) { dest.setDark($0 == .dark) }
        .onReceive(tick) { _ in dest.poll() }
        .onChange(of: dest.toast) { t in
            guard t != nil else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) { if dest.toast == t { dest.toast = nil } }
        }
        .sheet(isPresented: $showList) { CandidateListView(onPick: { c in dest.choose(c); showList = false }) }
        .sheet(item: $saving) { p in PersonalPlaceEditor(place: p, isNew: !store.places.contains(where: { $0.id == p.id })) }
        .confirmationDialog("Where should the route end?", isPresented: $showEntrances, titleVisibility: .visible) {
            ForEach(dest.info?.arrival?.entrances ?? []) { e in
                Button(entranceLabel(e)) { dest.chooseEntrance(e.id) }
            }
        }
        .confirmationDialog("Another source puts it here", isPresented: altShown, titleVisibility: .visible,
                            presenting: dest.tappedAlternative) { a in
            Button("Use this position instead") { dest.useAlternative(a) }
            Button("Keep the current pin", role: .cancel) {}
        } message: { a in
            Text(a.why ?? "\(DestInfo.sourceName(a.src ?? "")) places it \(Self.distanceText(a.distanceM)) from the pin.")
        }
    }

    private var altShown: Binding<Bool> {
        Binding(get: { dest.tappedAlternative != nil }, set: { if !$0 { dest.tappedAlternative = nil } })
    }

    // MARK: derived

    private var info: DestInfo? { dest.info }
    private var showsMap: Bool {
        guard let i = info else { return false }
        if !i.isContract { return true }
        return !i.candidates.isEmpty || i.arrival != nil || movePin
    }
    private var navTitle: String {
        guard let i = info else { return "Destination" }
        if i.state == "navigating" { return "On the way" }
        if i.state == "confirmed" { return "Destination confirmed" }
        if i.banner == .multiple { return "Which one?" }
        return "Is this the place?"
    }
    /// Confirmed (VERIFIED or checked) and its route choice is on the dash: the button starts it (= Go on the bike).
    private var routeChoiceOnDash: Bool {
        guard let i = info else { return false }
        return i.isContract ? (i.state == "confirmed" && i.route != nil) : i.state == "choosing"
    }
    private var canStart: Bool {
        guard let i = info else { return false }
        if routeChoiceOnDash { return true }
        if !i.isContract { return false }
        guard i.selectedCandidate?.hasPoint == true else { return false }
        return ["needs_choice", "needs_confirmation"].contains(i.state) && i.classification != "UNRESOLVED"
    }
    private func start() {
        // The rider checked this pin: saved as a personal verified place, so the next request for it is exact
        // (PersonalPlaces wins over every source). Only when the toggle is on; the rider can edit / delete it later.
        if let i = info, showsRemember(i), remember ?? rememberDefault(i), let p = makePersonal(i) { store.upsert(p) }
        if routeChoiceOnDash, info?.isContract == true { dest.startRoute() } else { dest.confirm() }
        dismiss()
    }

    /// The toggle is offered for a contract result with a point that is not saved yet and not an area / street
    /// (an area centre or "≈ street" is approximate: saving it would make an approximate point "verified").
    private func showsRemember(_ i: DestInfo) -> Bool {
        guard i.isContract, i.personal == nil, canStart, !routeChoiceOnDash else { return false }
        guard let c = i.selectedCandidate, c.hasPoint else { return false }
        let k = (c.kind ?? i.kind ?? "").lowercased()
        return k != "area" && k != "street" && i.banner != .approximate
    }
    /// On when the rider had to check or choose (they did the work once); off for an already verified result.
    private func rememberDefault(_ i: DestInfo) -> Bool { i.banner == .check || i.banner == .multiple || dest.pendingPin != nil }

    /// A new OpenStreetMap note at the point (anonymous notes need no account): the rider reports a missing or
    /// misplaced place, and mappers fix it for every OSM user. Opens in Safari; nothing is sent by the app.
    private func osmNoteURL(_ i: DestInfo) -> URL? {
        guard let la = dest.pendingPin?.lat ?? i.selectedCandidate?.lat ?? i.candidates.first?.lat,
              let lo = dest.pendingPin?.lon ?? i.selectedCandidate?.lon ?? i.candidates.first?.lon else { return nil }
        return URL(string: String(format: "https://www.openstreetmap.org/note/new?lat=%.6f&lon=%.6f#map=19/%.6f/%.6f", la, lo, la, lo))
    }

    // MARK: map

    private var mapArea: some View {
        ZStack {
            ConfirmMapView(controller: dest, allowsPinPlacement: !movePin)
            if dest.frame == nil {
                VStack(spacing: 8) {
                    ProgressView()
                    Text(dest.scriptReady ? "Drawing the map…" : "Start navigation to load the map").font(.caption).foregroundColor(.secondary)
                }
                .allowsHitTesting(false)
            }
            if movePin {
                // Crosshair pin: the map moves under it; its tip is the view centre.
                Image(systemName: "mappin")
                    .font(.system(size: 38, weight: .bold))
                    .foregroundColor(.purple)
                    .shadow(radius: 2)
                    .offset(y: -19)
                    .allowsHitTesting(false)
                Circle().fill(Color.purple).frame(width: 6, height: 6).allowsHitTesting(false)
            }
            VStack {
                HStack(alignment: .top) {
                    if let b = info?.banner { bannerPill(b) }
                    Spacer()
                    if dest.mapLoading { ProgressView().padding(8).background(.thinMaterial, in: Circle()) }
                }
                Spacer()
                HStack(alignment: .bottom) {
                    if let t = dest.toast {
                        Text(t).font(.footnote.weight(.semibold)).padding(.horizontal, 12).padding(.vertical, 8)
                            .background(.ultraThinMaterial, in: Capsule())
                            .transition(.opacity)
                    }
                    Spacer()
                    if dest.frame?.interactive == true { mapButtons }
                }
                if movePin { movePinBar }
            }
            .padding(10)
            if dest.frame?.interactive == false {
                VStack {
                    Spacer()
                    Text("Overview only: update the navigation script for the interactive map")
                        .font(.caption2).padding(6).background(.thinMaterial, in: RoundedRectangle(cornerRadius: 6))
                        .padding(.bottom, 8)
                }
                .allowsHitTesting(false)
            }
        }
        .clipped()
    }

    private var mapButtons: some View {
        VStack(spacing: 0) {
            mapButton("plus", "Zoom in") { dest.zoom(by: 1) }
            Divider().frame(width: 40)
            mapButton("minus", "Zoom out") { dest.zoom(by: -1) }
            Divider().frame(width: 40)
            mapButton("scope", "Back to the destination") { dest.recenter() }
        }
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 10))
        .shadow(color: .black.opacity(0.15), radius: 3, y: 1)
    }

    private func mapButton(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44)
        }
        .accessibilityLabel(label)
    }

    private var movePinBar: some View {
        HStack(spacing: 10) {
            Button("Cancel") { movePin = false }.buttonStyle(.bordered)
            Button {
                let c = dest.camera
                if c.isSet { dest.pinDropped(lat: c.lat, lon: c.lon) }
                movePin = false
            } label: { Label("Set pin here", systemImage: "mappin.and.ellipse").frame(maxWidth: .infinity) }
                .buttonStyle(.borderedProminent).tint(.purple)
        }
        .padding(10)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
    }

    private func bannerPill(_ b: DestInfo.Banner) -> some View {
        Label(b.title, systemImage: b.symbol)
            .font(.subheadline.weight(.semibold))
            .foregroundColor(.white)
            .padding(.horizontal, 12).padding(.vertical, 7)
            .background(Self.bannerColor(b), in: Capsule())
            .shadow(color: .black.opacity(0.2), radius: 2, y: 1)
            .accessibilityAddTraits(.isHeader)
    }

    static func bannerColor(_ b: DestInfo.Banner) -> Color {
        switch b {
        case .verified: return Color(red: 0.09, green: 0.50, blue: 0.22)
        case .check: return Color(red: 0.85, green: 0.42, blue: 0.0)
        case .multiple: return Color(red: 0.10, green: 0.40, blue: 0.85)
        case .approximate: return Color(red: 0.72, green: 0.45, blue: 0.0)
        case .unavailable: return Color(red: 0.77, green: 0.13, blue: 0.12)
        }
    }

    // MARK: panel

    @ViewBuilder private var panel: some View {
        if let i = info {
            // (ambiguous with results: the banner and the list say it already)
            if let e = i.error, !e.code.isEmpty, !(e.code == "ambiguous" && !i.candidates.isEmpty) {
                ErrorCard(error: e, info: i, actions: errorActions)
            }
            if let b = i.banner { verificationBlock(b, i) }
            if i.isContract { contractDetails(i) } else { legacyDetails(i) }
            secondaryActions(i)
            Text("Map © OpenStreetMap contributors (ODbL) · Places © Overture Maps Foundation · Data licences in Settings › About")
                .font(.caption2).foregroundColor(.secondary)
        } else {
            VStack(alignment: .leading, spacing: 8) {
                Text("No destination").font(.title3.bold())
                Text("Share a place from Google Maps or Apple Maps, or search on the home screen.").foregroundColor(.secondary)
                Button("Search") { dismiss(); onChangeDestination() }.buttonStyle(.bordered)
            }
        }
    }

    private func verificationBlock(_ b: DestInfo.Banner, _ i: DestInfo) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(b.title, systemImage: b.symbol).font(.headline).foregroundColor(Self.bannerColor(b))
            ForEach(i.reasonTexts, id: \.self) { t in
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text("•").foregroundColor(.secondary)
                    Text(t).font(.subheadline).fixedSize(horizontal: false, vertical: true)
                }
            }
            if i.reasonTexts.isEmpty { Text(Self.bannerExplanation(b)).font(.subheadline).foregroundColor(.secondary) }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Self.bannerColor(b).opacity(0.10), in: RoundedRectangle(cornerRadius: 12))
    }

    static func bannerExplanation(_ b: DestInfo.Banner) -> String {
        switch b {
        case .verified: return "Independent sources agree on this place and its position."
        case .check: return "Look at the pin and the entrance before you start."
        case .multiple: return "Several places match. Tap a numbered marker or choose from the list."
        case .approximate: return "The pin is near the place, not exactly on it. Move the pin if you know where it is."
        case .unavailable: return "No exact position is known. Place a pin yourself or search again."
        }
    }

    @ViewBuilder private func contractDetails(_ i: DestInfo) -> some View {
        if let c = i.selectedCandidate {
            candidateDetails(c, i)
        } else if !i.candidates.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                Text("Pick the place you mean").font(.title3.bold())
                Text("\(i.candidates.count) results · the numbers match the map").font(.subheadline).foregroundColor(.secondary)
            }
            ForEach(Array(i.candidates.prefix(5).enumerated()), id: \.element.id) { n, c in
                Button { dest.choose(c) } label: { CandidateRow(n: n + 1, c: c, selected: false) }
                    .buttonStyle(.plain)
                Divider()
            }
            if i.candidates.count > 5 {
                Button("Show all \(i.candidates.count) results") { showList = true }
            }
        } else if let q = i.query {
            VStack(alignment: .leading, spacing: 4) {
                Text(q.name ?? q.raw ?? "Destination").font(.title3.bold())
                if let a = q.address, !a.isEmpty { Text(a).font(.subheadline).foregroundColor(.secondary) }
            }
        }
    }

    private func candidateDetails(_ c: DestCandidate, _ i: DestInfo) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text(c.title).font(.title3.bold()).fixedSize(horizontal: false, vertical: true)
                if let cat = c.category, !cat.isEmpty { Text(cat.capitalized).font(.caption).foregroundColor(.secondary) }
                if let b = c.building, !b.isEmpty { Label(b, systemImage: "building.2").font(.subheadline) }
                if !c.addressLine.isEmpty { Text(c.addressLine).font(.subheadline).foregroundColor(.secondary) }
            }
            HStack(spacing: 14) {
                if let km = c.distanceKm { Label(String(format: "%.1f km away", km), systemImage: "location") }
                if let r = i.route, let km = r.km {
                    Label(String(format: "%.1f km", km) + (r.min.map { " · " + DestInfo.durationText($0) } ?? ""), systemImage: "point.topleft.down.curvedto.point.bottomright.up")
                }
            }
            .font(.subheadline)
            if !c.sourcesLine.isEmpty {
                Label("Found in: \(c.sourcesLine)", systemImage: "doc.text.magnifyingglass").font(.caption).foregroundColor(.secondary)
            }
            if let p = c.property, p.inside == true || p.hasOutline {
                Label(p.inside == true ? "Inside the mapped building / site outline" : "Next to the mapped building / site",
                      systemImage: "square.dashed").font(.caption).foregroundColor(.secondary)
            }
            if let p = i.personal {
                Label("Your verified place" + (p.verifiedAt.map { " (checked \($0))" } ?? ""), systemImage: "checkmark.seal.fill")
                    .font(.caption).foregroundColor(.green)
            }
            ForEach(Array(c.alternatives.enumerated()), id: \.offset) { _, a in alternativeRow(a) }
            if let a = i.arrival { arrivalBlock(a) }
        }
    }

    private func alternativeRow(_ a: DestAlternative) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(DestInfo.sourceName(a.src ?? "") + " disagrees" + (a.distanceM.map { " (\(Self.distanceText($0)) away)" } ?? ""),
                  systemImage: "arrow.triangle.branch")
                .font(.subheadline.weight(.semibold)).foregroundColor(.orange)
            Text(a.why ?? "Another source puts this place somewhere else (the orange marker).").font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
            Text("Both positions are on the map: the red pin is used unless you choose the orange one.")
                .font(.caption).foregroundColor(.secondary)
            if a.lat != nil && a.lon != nil {
                Button("Use the orange position") { dest.useAlternative(a) }.font(.subheadline).buttonStyle(.bordered).tint(.orange)
            }
        }
        .padding(10)
        .background(Color.orange.opacity(0.08), in: RoundedRectangle(cornerRadius: 10))
    }

    private func arrivalBlock(_ a: DestArrival) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Label(DestInfo.arrivalTypeName(a.type), systemImage: a.type?.contains("parking") == true ? "parkingsign.circle.fill" : "flag.checkered")
                .font(.subheadline.weight(.semibold)).foregroundColor(.green)
            if let d = a.description, !d.isEmpty { Text(d).font(.subheadline) }
            if let s = a.snapM, s > 30 { Text("The route ends \(Int(s)) m from this point (nearest road).").font(.caption).foregroundColor(.secondary) }
            if a.entrances.count > 1 {
                Text("\(a.entrances.count) entrances mapped · tap a numbered square on the map to choose").font(.caption).foregroundColor(.secondary)
            }
        }
    }

    @ViewBuilder private func legacyDetails(_ i: DestInfo) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(i.displayName).font(.title3.bold())
            if let how = i.how, !how.isEmpty { Text(Self.legacyHow(how)).font(.subheadline).foregroundColor(.secondary) }
            if let km = i.km, km > 0 {
                Text(String(format: "%.1f km · ", km) + DestInfo.durationText(i.min ?? 0) + ((i.routes ?? 0) > 1 ? " · \(i.routes ?? 0) routes (zoom +/− on the bike switches)" : ""))
                    .font(.subheadline)
            }
        }
    }

    static func legacyHow(_ how: String) -> String {
        switch how {
        case "searched": return "Found by your search"
        case "picked from the list": return "The place you picked from the list"
        case "address only": return "Approximate: the shared address, not the business itself"
        case "nearest of several": return "Several places with this name: this is the nearest one"
        default: return "Found: \(how)"
        }
    }

    private func secondaryActions(_ i: DestInfo) -> some View {
        let entrances = i.arrival?.entrances.count ?? 0
        return LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
            if i.candidates.count > 1 {
                actionTile("Choose another result", "list.number") { showList = true }
            }
            if entrances > 1 {
                actionTile("Change entrance", "door.left.hand.open") { showEntrances = true }
            }
            if dest.frame?.interactive == true || (i.isContract && dest.hasConfirmMap) {
                actionTile("Move pin", "mappin.and.ellipse") { movePin = true }
            }
            if i.selectedCandidate?.hasPoint == true || dest.pendingPin != nil {
                actionTile(i.personal != nil ? "Edit saved place" : "Save verified destination", "checkmark.seal") { saving = makePersonal(i) }
            }
            actionTile("Change destination", "magnifyingglass") { dest.cancel(); dismiss(); onChangeDestination() }
            if i.isContract, i.banner != nil, i.banner != .verified, let u = osmNoteURL(i) {
                actionTile("Report to OpenStreetMap", "exclamationmark.bubble") { openURL(u) }
            }
        }
    }

    private func actionTile(_ title: String, _ symbol: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: symbol).font(.title3)
                Text(title).font(.caption.weight(.medium)).multilineTextAlignment(.center).lineLimit(2)
            }
            .frame(maxWidth: .infinity, minHeight: 64)
        }
        .buttonStyle(.bordered)
    }

    private var actionBar: some View {
        VStack(spacing: 6) {
            if let i = info, i.isContract, i.state == "confirmed" || i.state == "navigating" {
                Label(i.state == "navigating" ? "Navigation is running"
                        : (i.route != nil ? "Confirmed: the routes are on the dash" : "Confirmed: getting the route…"),
                      systemImage: "checkmark.circle.fill").font(.subheadline).foregroundColor(.green)
            }
            if let i = info, showsRemember(i) {
                Toggle(isOn: Binding(get: { remember ?? rememberDefault(i) }, set: { remember = $0 })) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Remember this place").font(.subheadline)
                        Text("Next time it's found exactly (Saved places)").font(.caption2).foregroundColor(.secondary)
                    }
                }
            }
            Button { start() } label: {
                Label(routeChoiceOnDash ? "Start route" : "Start navigation", systemImage: "location.north.line.fill")
                    .font(.headline).frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).controlSize(.large)
            .disabled(!canStart)
            if let i = info, i.isContract, i.banner == .check || i.banner == .approximate, canStart {
                Text("Starting means you checked the pin.").font(.caption2).foregroundColor(.secondary)
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(Color(.systemBackground).shadow(color: .black.opacity(0.08), radius: 4, y: -2))
    }

    // MARK: helpers

    private var errorActions: ErrorCard.Actions {
        ErrorCard.Actions(
            changeDestination: { dest.cancel(); dismiss(); onChangeDestination() },
            retry: { dest.retry() },
            movePin: { movePin = true },
            chooseList: { showList = true },
            changeEntrance: { showEntrances = true })
    }

    private func entranceLabel(_ e: DestEntrance) -> String {
        let base = e.label?.isEmpty == false ? e.label! : DestInfo.arrivalTypeName(e.type)
        return e.id == info?.arrival?.chosenEntrance?.id ? "\(base) (current)" : base
    }

    private func makePersonal(_ i: DestInfo) -> PersonalPlace? {
        if let pid = i.personal?.id, let existing = store.places.first(where: { $0.id == pid }) { return existing }
        let c = i.selectedCandidate
        guard let la = dest.pendingPin?.lat ?? c?.lat, let lo = dest.pendingPin?.lon ?? c?.lon else { return nil }
        var p = PersonalPlace(name: c?.title ?? i.displayName, lat: la, lon: lo, verifiedAt: PersonalPlace.today())
        // [lifecycle wave 3, review #1] No automatic alias: the bare query ("Jollibee") would make every later request
        // for the brand match this one branch. The rider can type aliases in the editor.
        if let a = i.arrival, let al = a.lat, let ao = a.lon, a.type != "place" {
            let pt = PlacePoint(lat: al, lon: ao, note: a.description ?? "")
            p.arrival = pt
            if a.type == "moto_parking_entrance" { p.motoEntrance = pt }
        }
        p.address = c?.addressLine ?? ""
        p.category = c?.category ?? ""
        return p
    }

    static func distanceText(_ m: Double?) -> String {
        guard let m = m else { return "some distance" }
        return m >= 1000 ? String(format: "%.1f km", m / 1000) : "\(Int(m.rounded())) m"
    }
}

/// One candidate in a list: the number on the map, full branch name, building, address, distance, sources and
/// verification state.
struct CandidateRow: View {
    let n: Int
    let c: DestCandidate
    let selected: Bool

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Text("\(n)").font(.subheadline.bold()).foregroundColor(.white)
                .frame(width: 26, height: 26)
                .background(selected ? Color.red : Color(.darkGray), in: Circle())
            VStack(alignment: .leading, spacing: 3) {
                Text(c.title).font(.body.weight(.semibold)).foregroundColor(.primary).fixedSize(horizontal: false, vertical: true)
                if let b = c.building, !b.isEmpty { Text(b).font(.subheadline).foregroundColor(.primary) }
                if !c.addressLine.isEmpty { Text(c.addressLine).font(.subheadline).foregroundColor(.secondary) }
                HStack(spacing: 8) {
                    if let km = c.distanceKm { Text(String(format: "%.1f km", km)) }
                    stateChip
                }
                .font(.caption)
                if !c.sourcesLine.isEmpty { Text(c.sourcesLine).font(.caption2).foregroundColor(.secondary) }
                if let r = c.reasons.first(where: { !$0.text.isEmpty }) {
                    Text(r.text).font(.caption2).foregroundColor(.orange).fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 0)
            if selected { Image(systemName: "checkmark").foregroundColor(.accentColor) }
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
    }

    @ViewBuilder private var stateChip: some View {
        switch c.classification ?? "" {
        case "VERIFIED": Label("Verified", systemImage: "checkmark.seal.fill").foregroundColor(.green)
        case "NEEDS_CONFIRMATION": Label("Check", systemImage: "exclamationmark.triangle.fill").foregroundColor(.orange)
        case "UNRESOLVED": Label("Not verified", systemImage: "questionmark.circle").foregroundColor(.red)
        default: EmptyView()
        }
    }
}

/// Bottom sheet with every result (half height on iOS 16+, full sheet on iOS 15).
struct CandidateListView: View {
    @ObservedObject private var dest = DestinationController.shared
    @Environment(\.dismiss) private var dismiss
    let onPick: (DestCandidate) -> Void

    var body: some View {
        NavigationView {
            List {
                if let i = dest.info {
                    ForEach(Array(i.candidates.enumerated()), id: \.element.id) { n, c in
                        Button { onPick(c) } label: { CandidateRow(n: n + 1, c: c, selected: c.id == i.selected) }
                    }
                }
            }
            .listStyle(.plain)
            .navigationTitle("Results")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarTrailing) { Button("Done") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
        .halfSheet()
    }
}

extension View {
    /// Medium + large detents where available (iOS 16); a normal sheet before.
    @ViewBuilder func halfSheet() -> some View {
        if #available(iOS 16.0, *) { self.presentationDetents([.medium, .large]) } else { self }
    }
}

/// A distinct display for every contract ErrorCode (docs/DESTINATION_MODEL.md), with the action that helps.
struct ErrorCard: View {
    struct Actions {
        let changeDestination: () -> Void
        let retry: () -> Void
        let movePin: () -> Void
        let chooseList: () -> Void
        let changeEntrance: () -> Void
    }
    let error: DestError
    let info: DestInfo
    let actions: Actions

    private struct Look { let symbol: String; let title: String; let body: String; let color: Color; let busy: Bool }

    private var look: Look {
        switch error.code {
        case "missing_info":
            return Look(symbol: "doc.text.magnifyingglass", title: "Nothing to search for",
                        body: "The share had no place name, address or pin.", color: .orange, busy: false)
        case "not_found":
            return Look(symbol: "magnifyingglass", title: "Place not found",
                        body: "No map source knows a place with this name here.", color: .red, busy: false)
        case "gps_unavailable":
            return Look(symbol: "location.slash", title: "Waiting for GPS",
                        body: "The destination is set. The route starts as soon as the iPhone has a position.", color: .blue, busy: true)
        case "location_denied":
            return Look(symbol: "location.slash.fill", title: "Location access is off",
                        body: "Waypoint needs your location to route. Allow it in Settings › Waypoint › Location.", color: .red, busy: false)
        case "network_unavailable":
            return Look(symbol: "wifi.slash", title: "No internet connection",
                        body: "Only the offline places were searched. Try again when you have signal.", color: .orange, busy: false)
        case "initializing":
            return Look(symbol: "hourglass", title: "Getting the offline places ready",
                        body: "Your request is queued and runs by itself in a moment.", color: .blue, busy: true)
        case "ambiguous":
            return Look(symbol: "list.number", title: "Several places match",
                        body: "Choose the branch you mean.", color: .blue, busy: false)
        case "unverified":
            return Look(symbol: "questionmark.diamond", title: "Couldn't verify this place",
                        body: "Check the pin on the map before you ride.", color: .orange, busy: false)
        case "routing_failed":
            return Look(symbol: "arrow.triangle.turn.up.right.diamond", title: "No route to this point",
                        body: "Try another entrance, or move the pin onto a road.", color: .red, busy: false)
        default:
            return Look(symbol: "exclamationmark.circle", title: "Something went wrong",
                        body: "The destination could not be prepared.", color: .red, busy: false)
        }
    }

    var body: some View {
        let l = look
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Image(systemName: l.symbol).font(.title2).foregroundColor(l.color)
                Text(l.title).font(.headline)
                Spacer()
                if l.busy { ProgressView() }
            }
            Text(error.message.isEmpty ? l.body : error.displayMessage).font(.subheadline).fixedSize(horizontal: false, vertical: true)
            if !error.message.isEmpty && error.displayMessage != l.body {
                Text(l.body).font(.caption).foregroundColor(.secondary)
            }
            HStack(spacing: 10) { buttons }
                .font(.subheadline)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(l.color.opacity(0.10), in: RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder private var buttons: some View {
        switch error.code {
        case "missing_info":
            Button("Type a destination", action: actions.changeDestination).buttonStyle(.borderedProminent)
        case "not_found":
            Button("Search again", action: actions.changeDestination).buttonStyle(.borderedProminent)
            Button("Place a pin", action: actions.movePin).buttonStyle(.bordered)
        case "location_denied":
            Button("Open Settings") {
                if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
            }.buttonStyle(.borderedProminent)
        case "network_unavailable":
            Button("Try again", action: actions.retry).buttonStyle(.borderedProminent)
            Button("Place a pin", action: actions.movePin).buttonStyle(.bordered)
        case "ambiguous":
            Button("Choose the branch", action: actions.chooseList).buttonStyle(.borderedProminent)
        case "unverified":
            Button("Move pin", action: actions.movePin).buttonStyle(.bordered)
        case "routing_failed":
            if (info.arrival?.entrances.count ?? 0) > 1 { Button("Change entrance", action: actions.changeEntrance).buttonStyle(.bordered) }
            Button("Move pin", action: actions.movePin).buttonStyle(.bordered)
            Button("Try again", action: actions.retry).buttonStyle(.borderedProminent)
        default:
            EmptyView()
        }
    }
}
