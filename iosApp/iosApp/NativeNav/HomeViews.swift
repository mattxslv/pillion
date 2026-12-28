import SwiftUI
import CoreLocation

// Parts of the home screen, ported 1:1 from the browser design copy `phonejs/home.html` (texts, sizes, rules).

let wpGreen = Color(red: 0.094, green: 0.502, blue: 0.220)          // #188038 (trip time, Start)
let wpGreenDark = Color(red: 0.482, green: 0.878, blue: 0.839)      // #7be0d6 (dark mode)
let wpRed = Color(red: 0.918, green: 0.263, blue: 0.208)            // #ea4335 (pins)
let wpBlue = Color(red: 0.059, green: 0.325, blue: 0.996)           // #0f53fe (selected)
let wpTurnGreen = Color(red: 0.059, green: 0.482, blue: 0.271)      // #0f7b45 (turn card)
let wpThenGreen = Color(red: 0.039, green: 0.361, blue: 0.200)      // #0a5c33 ("Then")
let wpLink = Color(red: 0.039, green: 0.518, blue: 1.0)              // #0a84ff (rain line)
/// --chip of the design copy: #eef3fb light, #1f2a3a dark (selected rows, Add icon).
let wpChip = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.122, green: 0.165, blue: 0.227, alpha: 1) : UIColor(red: 0.933, green: 0.953, blue: 0.984, alpha: 1) })
/// --line of the design copy: #e2e2e6 light, #38383a dark (close buttons in cards).
let wpLine = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.220, green: 0.220, blue: 0.227, alpha: 1) : UIColor(red: 0.886, green: 0.886, blue: 0.902, alpha: 1) })

// MARK: search bar + suggestions

struct HomeSearchBar: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession
    var typing: FocusState<Bool>.Binding
    var onSettings: () -> Void

    var body: some View {
        let open = typing.wrappedValue
        HStack(spacing: 10) {
            if open {
                Button { typing.wrappedValue = false } label: {
                    Image(systemName: "chevron.left").font(.system(size: 18, weight: .semibold)).foregroundColor(.primary)
                }
                .accessibilityLabel("Back to the map")
            } else {
                Image(systemName: "magnifyingglass").foregroundColor(.secondary)
            }
            TextField(open ? "Search here" : "Where to?", text: $model.query)
                .autocapitalization(.none).disableAutocorrection(true)
                .focused(typing)
                .submitLabel(.search)
                .onSubmit { model.submitSearch() }
                .onChange(of: model.query) { session.updateSuggestions($0) }
            if !model.query.isEmpty {
                Button { model.clearSearch() } label: { Image(systemName: "xmark").font(.system(size: 15, weight: .semibold)).foregroundColor(.secondary) }
                    .accessibilityLabel("Clear")
            }
            if !open {
                Divider().frame(height: 22)
                Button { typing.wrappedValue = false; onSettings() } label: {
                    Image(systemName: "gearshape.fill").font(.title3).foregroundColor(.secondary)
                }
                .accessibilityLabel("Settings")
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
        .background(Capsule().fill(open ? Color(.secondarySystemBackground) : Color(.systemBackground))
            .shadow(color: .black.opacity(open ? 0 : 0.2), radius: 6, y: 2))
    }
}

/// Under the search bar while typing: live suggestions (offline, then online + typo tolerant); empty field =
/// recent destinations.
struct HomeSuggestions: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession
    var typing: FocusState<Bool>.Binding
    @State private var listH: CGFloat = 0

    var body: some View {
        let q = model.query.trimmingCharacters(in: .whitespaces)
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if q.isEmpty {
                    ForEach(Array(session.recents.enumerated()), id: \.offset) { i, r in
                        row(icon: "clock.arrow.circlepath", title: r.label, sub: "", last: i == session.recents.count - 1) {
                            typing.wrappedValue = false
                            if r.shared { session.goRecent(r) } else { model.submitSearch(r.label) }
                        }
                    }
                } else if session.suggestions.isEmpty {
                    Text(session.suggestDone || q.count < 3 ? "No suggestions: press Enter to search for “\(q)”" : "Searching…")
                        .font(.system(size: 14)).foregroundColor(.secondary).padding(.vertical, 10)
                } else {
                    ForEach(Array(session.suggestions.enumerated()), id: \.offset) { i, s in
                        row(icon: "mappin", title: s.name,
                            sub: [s.address, s.km >= 0 ? String(format: "%.1f km", s.km) : "", s.category].filter { !$0.isEmpty }.joined(separator: " · "),
                            last: i == session.suggestions.count - 1) {
                            typing.wrappedValue = false
                            // like Google Maps: a suggestion pins the place (card with Directions), it does not route yet
                            model.query = s.name; session.noteRecent(s.name)
                            model.openPlace(lat: s.lat, lon: s.lon, name: s.name, category: s.category, address: s.address)
                        }
                    }
                }
            }
            .padding(.horizontal, 14).padding(.vertical, 4)
            .background(GeometryReader { g in Color.clear.preference(key: SuggestListHeight.self, value: g.size.height) })
        }
        .onPreferenceChange(SuggestListHeight.self) { listH = $0 }
        .frame(height: min(340, max(listH, 44)))
        .background(RoundedRectangle(cornerRadius: 16).fill(Color(.systemBackground)).shadow(color: .black.opacity(0.18), radius: 6, y: 2))
    }

    private func row(icon: String, title: String, sub: String, last: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon).foregroundColor(.secondary).frame(width: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline.weight(.semibold)).foregroundColor(.primary).fixedSize(horizontal: false, vertical: true)
                    if !sub.isEmpty { Text(sub).font(.caption).foregroundColor(.secondary).lineLimit(1) }
                }
                Spacer(minLength: 0)
            }
            .padding(.vertical, 9)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .overlay(last ? nil : Divider(), alignment: .bottom)
    }
}

private struct SuggestListHeight: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

// MARK: full-screen search page

/// Shown while the search field is focused, over the map: Home / Work / Saved, then recents (empty field), or
/// the live suggestions (offline first, then online + typo tolerant).
struct HomeSearchPage: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession
    var typing: FocusState<Bool>.Binding
    @State private var showSaved = false
    private static let pink = Color(red: 0.90, green: 0.23, blue: 0.36)

    var body: some View {
        let q = model.query.trimmingCharacters(in: .whitespaces)
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if q.isEmpty {
                    HStack(alignment: .top, spacing: 6) {
                        quick("house.fill", "Home", session.home.isEmpty ? "Tap to set" : HomeChips.short(model.homeLabel), wpChip, .accentColor) {
                            typing.wrappedValue = false
                            session.home.isEmpty ? model.openPicker(.home) : model.goTo(spot: session.home, name: "Home")
                        }
                        quick("briefcase.fill", "Work", session.work.isEmpty ? "Tap to set" : HomeChips.short(model.workLabel), wpChip, .accentColor) {
                            typing.wrappedValue = false
                            session.work.isEmpty ? model.openPicker(.work) : model.goTo(spot: session.work, name: "Work")
                        }
                        quick("heart.fill", "Saved", model.saved.isEmpty ? "Add a place" : "\(model.saved.count) place\(model.saved.count == 1 ? "" : "s")",
                              Self.pink, .white) {
                            if model.saved.isEmpty { typing.wrappedValue = false; model.openPicker(.add) } else { withAnimation { showSaved.toggle() } }
                        }
                    }
                    .padding(.horizontal, 16).padding(.vertical, 14)
                    if showSaved {
                        ForEach(Array(model.saved.enumerated()), id: \.element.id) { i, p in
                            row(icon: "heart.fill", tint: Self.pink, title: p.name, sub: p.note.isEmpty ? p.label : p.note, last: i == model.saved.count - 1) {
                                typing.wrappedValue = false
                                if let c = p.coordinate { model.openPlace(lat: c.latitude, lon: c.longitude, name: p.name, category: "", address: p.label) }
                                else { model.goTo(spot: p.spot, name: p.name) }
                            }
                        }
                    }
                    Rectangle().fill(Color(.systemGroupedBackground)).frame(height: 8)
                    Text("Recent").font(.subheadline.weight(.semibold)).padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 4)
                    if session.recents.isEmpty {
                        Text("Places you search for show here.").font(.subheadline).foregroundColor(.secondary).padding(.horizontal, 16).padding(.vertical, 10)
                    }
                    ForEach(Array(session.recents.enumerated()), id: \.offset) { i, r in
                        let isSaved = model.saved.contains { $0.name.lowercased() == r.label.lowercased() }
                        row(icon: isSaved ? "heart.fill" : "clock", tint: isSaved ? Self.pink : nil, title: r.label,
                            sub: isSaved ? "Saved place" : (r.shared ? "Shared place" : ""), last: i == session.recents.count - 1) {
                            typing.wrappedValue = false
                            if r.shared { session.goRecent(r) } else { model.submitSearch(r.label) }
                        }
                    }
                } else if session.suggestions.isEmpty {
                    Text(session.suggestDone || q.count < 3 ? "No suggestions: press Search to look for “\(q)”" : "Searching…")
                        .font(.subheadline).foregroundColor(.secondary).padding(16)
                } else {
                    ForEach(Array(session.suggestions.enumerated()), id: \.offset) { i, s in
                        row(icon: "mappin.and.ellipse", tint: nil, title: s.name,
                            sub: [s.address, s.category].filter { !$0.isEmpty }.joined(separator: " · "),
                            last: i == session.suggestions.count - 1, km: s.km) {
                            typing.wrappedValue = false
                            // like Google Maps: a suggestion pins the place (card with Directions), it does not route yet
                            model.query = s.name; session.noteRecent(s.name)
                            model.openPlace(lat: s.lat, lon: s.lon, name: s.name, category: s.category, address: s.address)
                        }
                    }
                }
            }
            .padding(.bottom, 30)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func quick(_ icon: String, _ title: String, _ sub: String, _ bg: Color, _ fg: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                ZStack { Circle().fill(bg).frame(width: 36, height: 36); Image(systemName: icon).font(.system(size: 15, weight: .semibold)).foregroundColor(fg) }
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).font(.system(size: 15, weight: .semibold)).foregroundColor(.primary)
                    Text(sub).font(.caption).foregroundColor(.secondary).fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// A row: icon in a circle (with the distance under it, like Google Maps), title, sub line.
    private func row(icon: String, tint: Color?, title: String, sub: String, last: Bool, km: Double? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(alignment: .center, spacing: 14) {
                VStack(spacing: 3) {
                    ZStack {
                        Circle().fill(tint ?? Color(.secondarySystemBackground)).frame(width: 36, height: 36)
                        Image(systemName: icon).font(.system(size: 15, weight: .medium)).foregroundColor(tint == nil ? .primary : .white)
                    }
                    if let km = km, km >= 0 {
                        Text(km < 10 ? String(format: "%.1f km", km) : String(format: "%.0f km", km))
                            .font(.system(size: 11)).foregroundColor(.secondary).lineLimit(1).fixedSize()
                    }
                }
                .frame(width: 44)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 16)).foregroundColor(.primary).fixedSize(horizontal: false, vertical: true)
                    if !sub.isEmpty { Text(sub).font(.system(size: 14)).foregroundColor(.secondary).fixedSize(horizontal: false, vertical: true) }
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 16).padding(.vertical, 11)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .overlay(last ? nil : Rectangle().fill(wpLine).frame(height: 0.5).padding(.leading, 74), alignment: .bottom)
    }
}

// MARK: results list

struct HomeResultsList: View {
    @ObservedObject var model: HomeModel

    var body: some View {
        VStack(spacing: 0) {
            if model.searching {
                Text("Searching…").font(.system(size: 14)).foregroundColor(.secondary).frame(maxWidth: .infinity, alignment: .leading).padding(14)
            }
            ForEach(model.results) { r in
                let sel = model.resultSel == r.id
                HStack(spacing: 12) {
                    ZStack {
                        Circle().fill(sel ? wpBlue : wpRed).frame(width: 36, height: 36)
                        Image(systemName: HomeModel.symbol(for: r.category)).font(.system(size: 17, weight: .semibold)).foregroundColor(.white)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(r.title).font(.system(size: 16, weight: .semibold)).fixedSize(horizontal: false, vertical: true)
                        if !r.meta.isEmpty { Text(r.meta).font(.footnote).foregroundColor(.secondary).lineLimit(1) }
                        if !r.address.isEmpty { Text(r.address).font(.footnote).foregroundColor(.secondary).lineLimit(1) }
                    }
                    Spacer(minLength: 0)
                    Button { model.directions(name: r.name, lat: r.lat, lon: r.lon, address: r.address) } label: {
                        Image(systemName: "arrow.triangle.turn.up.right.diamond.fill").font(.system(size: 20)).foregroundColor(.white)
                            .frame(width: 40, height: 40).background(Circle().fill(Color.accentColor))
                    }
                    .accessibilityLabel("Directions")
                }
                .padding(.leading, 14).padding(.trailing, 12).padding(.vertical, 11)
                .background(sel ? wpChip : Color.clear)
                .contentShape(Rectangle())
                .onTapGesture { model.selectResult(r.id) }
                .overlay(r.id == model.results.last?.id ? nil : Divider(), alignment: .bottom)
                .id(r.id)
            }
        }
        .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

// MARK: saved place editor (rename, note)

/// Rename a saved place and give it a note. Used in a sheet (home screen) and pushed from Settings.
struct SavedPlaceForm: View {
    @ObservedObject var model: HomeModel
    let place: SavedPlace
    var onDone: () -> Void
    @State private var name = ""
    @State private var note = ""
    @State private var loaded = false

    var body: some View {
        Form {
            Section { TextField("Name", text: $name) } header: { Text("Name") }
            Section {
                ZStack(alignment: .topLeading) {
                    if note.isEmpty { Text("Gate code, parking, who to ask for…").foregroundColor(Color(.placeholderText)).padding(.top, 8).padding(.leading, 4) }
                    TextEditor(text: $note).frame(minHeight: 96)
                }
            } header: { Text("Note") } footer: { Text("Shown on the place card and on its chip.") }
            if !place.label.isEmpty { Section { Text(place.label).foregroundColor(.secondary) } header: { Text("Address") } }
            Section {
                Button(role: .destructive) { model.deleteSaved(place); onDone() } label: { Label("Delete this place", systemImage: "trash") }
            }
        }
        .navigationTitle("Saved place")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) { Button("Save") { model.updateSaved(place, name: name, note: note); onDone() }.font(.body.weight(.semibold)) }
        }
        .onAppear { if !loaded { loaded = true; name = place.name; note = place.note } }
    }
}

struct SavedPlaceEditor: View {
    @ObservedObject var model: HomeModel
    let place: SavedPlace
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            SavedPlaceForm(model: model, place: place, onDone: { dismiss() })
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
    }
}

// MARK: place card

struct HomePlaceCard: View {
    @ObservedObject var model: HomeModel
    let place: HomeModel.Place

    var body: some View {
        let entry = model.savedEntry(lat: place.lat, lon: place.lon)
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                Text(entry?.name ?? place.name).font(.system(size: 22, weight: .bold)).fixedSize(horizontal: false, vertical: true)
                Spacer()
                CloseCircle(size: 32, fill: Color(.tertiarySystemFill)) { model.closePlace() }
            }
            Text([HomeModel.categoryName(place.category), place.km >= 0 ? String(format: place.km < 10 ? "%.1f km away" : "%.0f km away", place.km) : ""].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.system(size: 14)).foregroundColor(.secondary)
            Text(addressLine).font(.system(size: 14)).foregroundColor(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            if let e = entry, !e.note.isEmpty {
                Button { model.editSaved = e } label: {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "note.text").font(.system(size: 13))
                        Text(e.note).font(.system(size: 14)).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundColor(.primary).padding(.top, 4)
                }
                .buttonStyle(.plain)
            }
            // one row, like Google Maps: Directions (filled) + Save / Edit + Copy (Home / Work are set from their chips)
            HStack(spacing: 8) {
                Button { model.directions(name: place.name, lat: place.lat, lon: place.lon, address: place.address) } label: {
                    Label("Directions", systemImage: "arrow.triangle.turn.up.right.diamond.fill").font(.system(size: 15, weight: .semibold))
                        .lineLimit(1).fixedSize()
                        .frame(maxWidth: .infinity).frame(height: 44)
                        .background(Capsule().fill(Color.accentColor)).foregroundColor(.white)
                }
                .buttonStyle(.plain)
                // once saved: rename / add a note
                pill(entry != nil ? "square.and.pencil" : "heart", entry != nil ? "Edit" : "Save") {
                    if let e = entry { model.editSaved = e } else { model.savePlace(name: place.name, label: place.label, spot: place.spot) }
                }
                pill("doc.on.doc", "Copy") { model.copy(place.spot) }
            }
            .padding(.top, 12)
        }
    }

    /// A dropped pin's name is the first part of its address: the line under it shows the rest (or the coordinates).
    private var addressLine: String {
        if place.address.isEmpty { return "Finding the address…" }
        guard place.dropped else { return place.address }
        let rest = place.address.split(separator: ",").dropFirst().map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: ", ")
        return rest.isEmpty ? String(format: "%.5f, %.5f", place.lat, place.lon) : rest
    }

    private func pill(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon).font(.system(size: 15, weight: .semibold)).lineLimit(1).fixedSize()
                .padding(.horizontal, 16).frame(height: 44)
                .background(Capsule().fill(Color.accentColor.opacity(0.12)))
                .foregroundColor(.accentColor)
        }
        .buttonStyle(.plain)
    }
}

/// Placeholder block with a light sweep (none with Reduce Motion), for content that is still loading.
struct SkeletonBar: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme
    @State private var phase: CGFloat = -1
    var body: some View {
        let base = Color(.systemGray5), hi = scheme == .dark ? Color(.systemGray4) : Color(.systemGray6)
        RoundedRectangle(cornerRadius: 10).fill(base)
            .overlay(GeometryReader { g in
                LinearGradient(colors: [base, hi, base], startPoint: .leading, endPoint: .trailing)
                    .frame(width: g.size.width * 0.6)
                    .offset(x: phase * g.size.width)
            }
            .clipShape(RoundedRectangle(cornerRadius: 10)))
            .onAppear {
                guard !reduceMotion else { return }
                withAnimation(.easeInOut(duration: 1.3).repeatForever(autoreverses: false)) { phase = 1.4 }
            }
    }
}

struct CloseCircle: View {
    var size: CGFloat = 34
    var fill: Color = wpLine
    var action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark").font(.system(size: size * 0.45, weight: .semibold)).foregroundColor(.primary)
                .frame(width: size, height: size).background(Circle().fill(fill))
        }
        .accessibilityLabel("Close")
    }
}

// MARK: trip card (route being computed / route ready / riding) and the destination card (check, not found)

struct HomeTripCard: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var dest: DestinationController
    @ObservedObject private var session = NativeNavSession.shared
    @Environment(\.colorScheme) private var scheme
    var onCheck: () -> Void
    var onEnd: () -> Void
    var onNotThis: () -> Void
    var onSearchAgain: (String) -> Void

    static func failed(_ info: DestInfo?, _ model: HomeModel) -> Bool {
        guard let i = info else { return false }
        return i.state == "unresolved" || i.state == "error" || (i.error != nil && i.selectedCandidate == nil && !model.routeActive)
    }
    /// The card only while it means something: looking up, needs the rider, not found, a pending trip or a route.
    static func visible(_ info: DestInfo?, _ model: HomeModel) -> Bool {
        let st = info?.state ?? ""
        let busy = !st.isEmpty && st != "idle" && (model.routeActive || ["resolving", "needs_choice", "needs_confirmation", "choosing", "unresolved", "error"].contains(st))
        return busy || model.pendingTrip != nil
    }
    static func isTrip(_ info: DestInfo?, _ model: HomeModel) -> Bool { (model.routeActive || model.pendingTrip != nil) && !failed(info, model) }

    var body: some View {
        let info = dest.info
        let failed = Self.failed(info, model)
        let trip = Self.isTrip(info, model)
        let name = (model.pendingTrip != nil && !model.routeActive) ? (model.pendingTrip ?? "") : (info?.displayName ?? "Destination")
        ZStack(alignment: .topTrailing) {
            VStack(alignment: .leading, spacing: 0) {
                if trip { tripBody(name: name, info: info) } else { destBody(name: name, info: info, failed: failed) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if trip { CloseCircle { onEnd() } }
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
    }

    private func optionChip(_ title: String, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if on { Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)) }
                Text(title).font(.system(size: 14, weight: .medium))
            }
            .padding(.horizontal, 12).frame(height: 32)
            .foregroundColor(on ? .accentColor : .primary)
            .background(RoundedRectangle(cornerRadius: 8).fill(on ? Color.accentColor.opacity(0.14) : Color(.tertiarySystemFill)))
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private func tripBody(name: String, info: DestInfo?) -> some View {
        if !model.routeActive {
            Text(name).font(.system(size: 18, weight: .bold)).padding(.trailing, 44).fixedSize(horizontal: false, vertical: true)
            // the layout of the route choice that follows, as soft placeholders (the card does not jump later)
            SkeletonBar().frame(width: 130, height: 22).padding(.top, 10)
            SkeletonBar().frame(width: 200, height: 14).padding(.top, 8)
            HStack(spacing: 8) { SkeletonBar().frame(height: 48); SkeletonBar().frame(height: 48) }.padding(.top, 12)
            HStack(spacing: 8) {
                ProgressView().tint(.accentColor).scaleEffect(0.8)
                Text("Finding the best route…").font(.system(size: 15, weight: .semibold)).foregroundColor(.accentColor)
            }
            .frame(maxWidth: .infinity).frame(height: 48)
            .background(RoundedRectangle(cornerRadius: 14).fill(Color.accentColor.opacity(0.14)))
            .padding(.top, 12)
        } else {
            let ri = model.routeSel < model.routeInfos.count ? model.routeInfos[model.routeSel] : nil
            let min = ri?.min ?? Int((info?.route?.min ?? info?.min ?? 0).rounded())
            let km = ri?.km ?? (info?.route?.km ?? info?.km ?? 0)
            let eta = Date().addingTimeInterval(Double(max(min, 0)) * 60)
            (Text(HomeModel.fmtMin(min)).font(.system(size: 28, weight: .bold)).tracking(-0.4).foregroundColor(scheme == .dark ? wpGreenDark : wpGreen)
             + Text(String(format: " · %.1f km", km)).font(.system(size: 17, weight: .medium)).foregroundColor(.secondary))
                .padding(.trailing, 44)
            (Text("to ").foregroundColor(.secondary) + Text(name).foregroundColor(.primary).fontWeight(.semibold)
             + Text(" · arrive " + HomeModel.hhmm(eta)).foregroundColor(.secondary))
                .font(.system(size: 14)).fixedSize(horizontal: false, vertical: true).padding(.top, 2).padding(.trailing, 44)
            if model.routeChoice && model.routeInfos.count > 1 {
                HStack(spacing: 8) {
                    ForEach(Array(model.routeInfos.enumerated()), id: \.offset) { k, x in
                        let on = k == model.routeSel
                        Button { model.chooseRoute(k) } label: {
                            VStack(spacing: 1) {
                                Text(HomeModel.fmtMin(x.min)).font(.system(size: 15, weight: .bold))
                                Text(k == 0 ? "Fastest" : String(format: "%.1f km", x.km)).font(.caption).opacity(on ? 0.85 : 1)
                                    .foregroundColor(on ? .white : .secondary)
                            }
                            .frame(maxWidth: .infinity).padding(.vertical, 8)
                            .foregroundColor(on ? .white : .primary)
                            .background(RoundedRectangle(cornerRadius: 12).fill(on ? Color.accentColor : Color(.secondarySystemGroupedBackground)))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(on ? Color.accentColor : Color(.separator), lineWidth: 1.5))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.top, 12)
            }
            if model.routeChoice && model.routeOptionsMatter {
                // route options, like Google Maps' "Avoid tolls" chip: tap to switch, the routes are fetched again
                // (only when the trip could use a toll road / expressway: a QC-to-QC ride shows none)
                HStack(spacing: 8) {
                    optionChip("Avoid tolls", on: session.avoidTolls) {
                        session.avoidTolls.toggle()
                        model.showToast(session.avoidTolls ? "Avoiding tolls" : "Tolls allowed", "Finding routes again…", nil)
                    }
                    optionChip("Avoid expressways", on: session.avoidHighways) {
                        session.avoidHighways.toggle()
                        model.showToast(session.avoidHighways ? "Avoiding expressways" : "Expressways allowed",
                                        session.avoidHighways ? "Finding routes again…" : "Only for motorcycles of 400 cc and up", nil)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.top, 10)
            }
            if model.routeChoice {
                Button { model.startRoute() } label: {
                    Label("Start", systemImage: "location.north.fill").font(.system(size: 17, weight: .semibold))
                        .frame(maxWidth: .infinity).padding(.vertical, 13)
                        .background(RoundedRectangle(cornerRadius: 14).fill(scheme == .dark ? Color(red: 0.118, green: 0.557, blue: 0.243) : wpGreen)).foregroundColor(.white)
                }
                .padding(.top, 12)
            }
        }
    }

    @ViewBuilder private func destBody(name: String, info: DestInfo?, failed: Bool) -> some View {
        Text(failed ? "Not found" : Self.caption(info)).font(.caption).foregroundColor(.secondary)
        HStack(alignment: .firstTextBaseline) {
            Text(name).font(.system(size: 17, weight: .semibold)).fixedSize(horizontal: false, vertical: true)
            Spacer()
            let km = info?.route?.km ?? info?.km ?? 0
            if km > 0 { Text(String(format: "%.1f km", km)).font(.caption).foregroundColor(.secondary) }
        }
        let ridersChoice = (info?.how ?? "").range(of: "picked|saved|personal|home|work", options: [.regularExpression, .caseInsensitive]) != nil
        if !failed, !ridersChoice, info?.verified == false, info?.state != "resolving" {
            Label("Check destination", systemImage: "exclamationmark.triangle.fill").font(.system(size: 13, weight: .semibold))
                .foregroundColor(Color(red: 1.0, green: 0.624, blue: 0.039)).padding(.top, 6)
        }
        if failed {
            Text(info?.error?.message.isEmpty == false ? info!.error!.displayMessage : "Couldn't find “\(name)”. Check the spelling or try another name.")
                .font(.system(size: 14)).foregroundColor(Color(red: 0.851, green: 0.188, blue: 0.145)).padding(.top, 6).fixedSize(horizontal: false, vertical: true)
        }
        HStack(spacing: 10) {
            Button { failed ? onSearchAgain(name) : onCheck() } label: {
                Label(failed ? "Search again" : "Details", systemImage: failed ? "magnifyingglass" : "map").frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            Button(role: .destructive) { onNotThis() } label: { Label(model.routeActive ? "End route" : "Not this", systemImage: "xmark").frame(maxWidth: .infinity) }
                .buttonStyle(.bordered)
        }
        .padding(.top, 12)
    }

    static func caption(_ d: DestInfo?) -> String {
        switch d?.state ?? "" {
        case "resolving": return "Looking it up…"
        case "needs_choice": return "Choose the branch"
        case "needs_confirmation", "choosing": return "Is this the place?"
        case "confirmed": return "Confirmed"
        case "navigating": return "On the way to"
        default: return "Destination"
        }
    }
}

// MARK: greeting + weather, chips, nearby, recent

struct HomeHello: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession

    var body: some View {
        let line = model.helloLine
        VStack(alignment: .leading, spacing: 0) {
            // greeting + its line as one block; the weather pill is centred on both lines
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(model.greeting).font(.system(size: 24, weight: .bold)).tracking(-0.3)
                    Text(line.text).font(.system(size: 12, weight: line.rain ? .semibold : .regular)).foregroundColor(line.rain ? wpLink : .secondary)
                }
                Spacer()
                Button { withAnimation { model.showWeatherHours.toggle() } } label: {
                    HStack(spacing: 6) {
                        if let w = model.weather {
                            let kind = HomeModel.weatherKind(w.code).kind
                            Image(systemName: HomeModel.weatherSymbol(w.code, day: w.isDay)).renderingMode(.template).font(.system(size: 22))
                                .foregroundColor(kind == "rain" || kind == "storm" ? wpLink : !w.isDay ? Color(red: 0.557, green: 0.608, blue: 0.710) : Color(red: 0.961, green: 0.651, blue: 0.137))
                            Text("\(w.temp)°").font(.system(size: 17, weight: .semibold))
                        } else {
                            Image(systemName: "cloud.fill").font(.system(size: 22)).foregroundColor(Color(red: 0.961, green: 0.651, blue: 0.137))
                            Text("–°").font(.system(size: 17, weight: .semibold))
                        }
                    }
                    .padding(.horizontal, 12).padding(.vertical, 10)
                    .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
                    .foregroundColor(.primary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Weather")
            }
            if model.showWeatherHours, let w = model.weather {
                VStack(spacing: 0) {
                    ForEach(Array(w.hours.enumerated()), id: \.offset) { _, h in
                        HStack {
                            Text("\(h.time)  \(HomeModel.weatherKind(h.code).text)")
                            Spacer()
                            Text("\(h.temp)°  ·  rain \(h.rain)%")
                        }
                        .font(.system(size: 14)).padding(.vertical, 4)
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
                .padding(.top, 8)
            }
        }
    }
}

struct HomeChips: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                chip("house.fill", "Home", session.home.isEmpty ? "Tap to set" : model.homeLabel) {
                    session.home.isEmpty ? model.openPicker(.home) : model.goTo(spot: session.home, name: "Home")
                }
                chip("briefcase.fill", "Work", session.work.isEmpty ? "Tap to set" : model.workLabel) {
                    session.work.isEmpty ? model.openPicker(.work) : model.goTo(spot: session.work, name: "Work")
                }
                ForEach(model.saved) { p in
                    // a saved place: its details first (place card with Directions), like Google Maps
                    chip("heart.fill", p.name, p.note.isEmpty ? p.label : p.note) {
                        if let c = p.coordinate { model.openPlace(lat: c.latitude, lon: c.longitude, name: p.name, category: "", address: p.label) }
                        else { model.goTo(spot: p.spot, name: p.name) }
                    }
                        .contextMenu {
                            Button { model.editSaved = p } label: { Label("Rename or add a note", systemImage: "square.and.pencil") }
                            Button(role: .destructive) { model.deleteSaved(p) } label: { Label("Delete", systemImage: "trash") }
                        }
                }
                Button { model.openPicker(.add) } label: {
                    HStack(spacing: 8) {
                        ZStack { Circle().fill(wpChip).frame(width: 34, height: 34); Image(systemName: "plus").font(.system(size: 18, weight: .bold)).foregroundColor(.accentColor) }
                        Text("Add").font(.system(size: 15, weight: .semibold)).foregroundColor(.primary)
                    }
                    .padding(6).padding(.trailing, 8)
                    .frame(height: 46)
                    .background(Capsule().fill(Color(.secondarySystemGroupedBackground)))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
        }
        .padding(.horizontal, -16)
    }

    /// Chip line: the first part of an address ("Studio 7, Scout Borromeo St, …" -> "Studio 7").
    static func short(_ s: String) -> String {
        let first = s.split(separator: ",").first.map { $0.trimmingCharacters(in: .whitespaces) } ?? s
        return first
    }
    private func chip(_ icon: String, _ name: String, _ sub: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                ZStack { Circle().fill(Color.accentColor).frame(width: 34, height: 34); Image(systemName: icon).font(.system(size: 17)).foregroundColor(.white) }
                VStack(alignment: .leading, spacing: 1) {
                    Text(name).font(.system(size: 15, weight: .semibold)).foregroundColor(.primary).lineLimit(1)
                    Text(Self.short(sub)).font(.caption).foregroundColor(.secondary).lineLimit(1).minimumScaleFactor(0.75)
                }
                .frame(maxWidth: 200, alignment: .leading)
                .fixedSize(horizontal: true, vertical: false)
            }
            .padding(6).padding(.trailing, 10)
            .frame(minWidth: 140, minHeight: 46, maxHeight: 46, alignment: .leading)
            .background(Capsule().fill(Color(.secondarySystemGroupedBackground)))
        }
        .buttonStyle(.plain)
    }
}

struct HomeNearby: View {
    var onPick: (String) -> Void
    private let items: [(String, String, String)] = [("fuelpump.fill", "Gas", "gas station"), ("bicycle", "Moto shops", "motorcycle shop"),
                                                     ("parkingsign", "Parking", "parking"), ("fork.knife", "Food", "restaurant"), ("banknote.fill", "ATM", "atm")]
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Nearby").font(.system(size: 17, weight: .bold))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(items, id: \.1) { it in
                        Button { onPick(it.2) } label: {
                            HStack(spacing: 6) { Image(systemName: it.0).font(.system(size: 17)).foregroundColor(.accentColor); Text(it.1).font(.system(size: 14)).foregroundColor(.primary) }
                                .padding(.leading, 10).padding(.trailing, 14).padding(.vertical, 8)
                                .background(Capsule().fill(Color(.secondarySystemGroupedBackground)))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
            .padding(.horizontal, -16)
        }
    }
}

struct HomeRecent: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession
    var body: some View {
        if !session.recents.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text("Recent").font(.system(size: 17, weight: .bold))
                VStack(spacing: 0) {
                    ForEach(Array(session.recents.enumerated()), id: \.offset) { i, r in
                        Button { if r.shared { session.goRecent(r) } else { model.submitSearch(r.label) } } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "clock.arrow.circlepath").foregroundColor(.secondary)
                                Text(r.label).foregroundColor(.primary).lineLimit(1)
                                Spacer(minLength: 0)
                            }
                            .padding(.vertical, 11).padding(.horizontal, 14).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .overlay(i == session.recents.count - 1 ? nil : Divider(), alignment: .bottom)
                    }
                }
                .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
                .clipShape(RoundedRectangle(cornerRadius: 14))
            }
        }
    }
}

// MARK: toast

struct HomeToast: View {
    @ObservedObject var model: HomeModel
    var body: some View {
        if let t = model.toast {
            HStack(spacing: 10) {
                Image(systemName: "checkmark.circle.fill").foregroundColor(.green)
                VStack(alignment: .leading, spacing: 1) {
                    Text(t.title).font(.subheadline).foregroundColor(.white)
                    if !t.sub.isEmpty { Text(t.sub).font(.caption).foregroundColor(Color(white: 0.74)).lineLimit(1) }
                }
                Spacer(minLength: 0)
                if t.hasUndo { Button("Undo") { model.undo() }.font(.subheadline.weight(.semibold)).foregroundColor(Color(red: 0.54, green: 0.71, blue: 0.97)) }
            }
            .padding(.horizontal, 14).padding(.vertical, 13)
            .background(RoundedRectangle(cornerRadius: 14).fill(Color(red: 0.125, green: 0.129, blue: 0.141)).shadow(color: .black.opacity(0.35), radius: 10, y: 6))
            .padding(.horizontal, 12)
            .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }
}

// MARK: navigation view (after Start)

struct HomeNavOverlay: View {
    @ObservedObject var model: HomeModel
    @Environment(\.colorScheme) private var scheme
    var onEnd: () -> Void

    var body: some View {
        let l = model.live
        ZStack {
            VStack(spacing: 0) {
                turnCard(l)
                Spacer()
            }
            .padding(.horizontal, 10).padding(.top, 6)
            VStack(spacing: 10) {
                round("magnifyingglass", "Search along the route") { model.showToast("Search along the route", "Coming soon (gas, food, parking ahead)", nil) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
            .padding(.trailing, 12).padding(.top, 141)
            VStack(spacing: 10) {
                Spacer()
                HStack(alignment: .bottom) {
                    VStack(spacing: 0) {
                        Text("\(l?.speedKmh ?? 0)").font(.system(size: 22, weight: .bold))
                        Text("km/h").font(.system(size: 11)).foregroundColor(Color(white: 0.37))
                    }
                    .foregroundColor(Color(white: 0.13))
                    .frame(width: 56, height: 56)
                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.white).shadow(color: .black.opacity(0.3), radius: 4, y: 2))
                    Spacer()
                    if !model.navFollow {
                        Button { HomeMap.shared.glide(0.7) } label: {
                            Label("Re-centre", systemImage: "location.north.fill").font(.subheadline.weight(.semibold))
                                .padding(.horizontal, 18).padding(.vertical, 10)
                                .background(Capsule().fill(Color(.systemBackground)).shadow(color: .black.opacity(0.3), radius: 6, y: 2))
                        }
                        Spacer()
                        Color.clear.frame(width: 56, height: 1)
                    }
                }
                .padding(.horizontal, 12)
                bottomBar(l)
            }
        }
    }

    @ViewBuilder private func turnCard(_ l: HomeModel.Live?) -> some View {
        if let l = l {
            let straight = l.turnType == "CONTINUE" || l.turnType == "DEPART"
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .center, spacing: 12) {
                    VStack(spacing: 2) {
                        Image(systemName: l.arrived ? "flag.fill" : HomeModel.turnSymbol(l.turnType)).font(.system(size: 44, weight: .bold))
                        if !l.arrived { Text(HomeModel.fmtDist(l.distM)).font(.system(size: 15, weight: .bold)).lineLimit(1) }
                    }
                    .frame(width: 56)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(l.arrived ? "You have arrived" : (l.street.isEmpty ? (straight ? "Continue" : l.turnLabel) : l.street))
                            .font(.system(size: 25, weight: .bold)).fixedSize(horizontal: false, vertical: true)
                        if l.arrived {
                            Text(DestinationController.shared.info?.displayName ?? "").font(.system(size: 15)).opacity(0.92)
                        } else if !l.thenStreet.isEmpty, l.thenStreet != l.street {
                            (Text("toward ") + Text(l.thenStreet).font(.system(size: 17, weight: .semibold))).font(.system(size: 15)).opacity(0.92)
                        } else if !l.street.isEmpty, !straight {
                            Text(l.turnLabel).font(.system(size: 15)).opacity(0.92)
                        }
                        if !l.hint.isEmpty { Text(l.hint).font(.footnote).opacity(0.85) }
                    }
                    Spacer(minLength: 0)
                }
                .padding(.vertical, 12).padding(.leading, 12).padding(.trailing, 14)
                .foregroundColor(.white)
                .background(RoundedRectangle(cornerRadius: 14).fill(wpTurnGreen).shadow(color: .black.opacity(0.3), radius: 8, y: 3))
                if !l.arrived, !l.thenType.isEmpty, l.thenGap < 300, l.thenType != "CONTINUE" {
                    HStack(spacing: 6) { Text("Then"); Image(systemName: HomeModel.turnSymbol(l.thenType)).font(.system(size: 22, weight: .bold)) }
                        .font(.system(size: 15, weight: .semibold)).foregroundColor(.white)
                        .padding(.horizontal, 14).padding(.vertical, 7)
                        .background(RoundedRectangle(cornerRadius: 12).fill(wpThenGreen).shadow(color: .black.opacity(0.25), radius: 4, y: 2))
                        .padding(.top, 6)
                }
            }
        }
    }

    private func bottomBar(_ l: HomeModel.Live?) -> some View {
        // time centred, End on the right, a same-size space on the left (symmetric)
        HStack(spacing: 14) {
            Color.clear.frame(width: 46, height: 46)
            VStack(alignment: .center, spacing: 1) {
                if let s = l?.remainS {
                    Text(HomeModel.fmtMin(max(1, Int((Double(s) / 60).rounded())))).font(.system(size: 26, weight: .bold)).foregroundColor(scheme == .dark ? wpGreenDark : wpGreen)
                    Text(HomeModel.fmtDist(l?.remainM ?? 0) + " · " + HomeModel.hhmm(Date().addingTimeInterval(Double(s)))).font(.subheadline).foregroundColor(.secondary)
                }
            }
            .frame(maxWidth: .infinity)
            Button { onEnd() } label: {
                Image(systemName: "xmark").font(.system(size: 17, weight: .bold)).foregroundColor(.primary)
                    .frame(width: 46, height: 46).background(Circle().fill(Color(.tertiarySystemFill)))
            }
            .accessibilityLabel("End route")
        }
        .padding(.horizontal, 16).padding(.top, 14).padding(.bottom, 26)
        .background(RoundedCornersTop(radius: 22).fill(Color(.systemGroupedBackground)).shadow(color: .black.opacity(0.25), radius: 10, y: -2).ignoresSafeArea(edges: .bottom))
    }

    private func round(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 18, weight: .semibold)).frame(width: 46, height: 46)
                .background(Circle().fill(Color(.systemBackground)).shadow(color: .black.opacity(0.25), radius: 5, y: 2))
        }
        .accessibilityLabel(label)
    }
}

/// Rectangle with rounded top corners only (sheets, bottom bars).
struct RoundedCornersTop: Shape {
    var radius: CGFloat
    func path(in r: CGRect) -> Path {
        Path(UIBezierPath(roundedRect: r, byRoundingCorners: [.topLeft, .topRight], cornerRadii: CGSize(width: radius, height: radius)).cgPath)
    }
}

// MARK: "Choose on the map"

struct HomeMapPickOverlay: View {
    @ObservedObject var model: HomeModel
    let kind: HomeModel.PickKind
    @State private var saving = false

    var body: some View {
        let title = kind == .home ? "Set as Home" : kind == .work ? "Set as Work" : "Save this place"
        ZStack {
            GeometryReader { g in
                // marker image 30 x 40 with its tip at the bottom: centred 20 pt above the tip
                Image(uiImage: HomeMap.markerImage(UIColor(red: 0.918, green: 0.263, blue: 0.208, alpha: 1)))
                    .resizable().frame(width: 36, height: 48)
                    .position(x: g.size.width / 2, y: g.size.height / 2 - 60 - 24)
            }
            .ignoresSafeArea()
            .allowsHitTesting(false)
            VStack {
                Spacer()
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.system(size: 15, weight: .semibold))
                    Text("Move the map so the pin is on the place").font(.system(size: 12)).foregroundColor(.secondary)
                    HStack(spacing: 10) {
                        Button("Cancel") { model.mapPick = nil }.buttonStyle(.bordered).frame(maxWidth: .infinity)
                        Button(saving ? "Saving…" : title) {
                            guard let c = HomeMap.shared.pinPointCoordinate() else { return }
                            saving = true
                            model.pickOnMap(kind, at: c) { saving = false }
                        }
                        .buttonStyle(.borderedProminent).frame(maxWidth: .infinity).disabled(saving)
                    }
                    .padding(.top, 8)
                }
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 16).fill(Color(.systemBackground)).shadow(color: .black.opacity(0.25), radius: 10, y: 4))
                .padding(.horizontal, 12).padding(.bottom, 28)
            }
        }
    }
}

// MARK: Set home / Set work / Add a place

struct HomePlacePicker: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session = NativeNavSession.shared
    let kind: HomeModel.PickKind
    @State private var q = ""
    @State private var name = ""
    @State private var finding = false
    @FocusState private var focus: Int?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let title = kind == .home ? "Set home" : kind == .work ? "Set work" : "Add a place"
        NavigationView {
            List {
                if kind == .add {
                    Section { HStack { Image(systemName: "pencil").foregroundColor(.secondary); TextField("Name (e.g. Gym, Mom's house)", text: $name).focused($focus, equals: 1) } }
                }
                Section {
                    HStack {
                        Image(systemName: "magnifyingglass").foregroundColor(.secondary)
                        TextField("Search for a place or address", text: $q).autocapitalization(.none).disableAutocorrection(true).focused($focus, equals: 2)
                            .onChange(of: q) { session.updateSuggestions($0) }
                    }
                }
                Section {
                    Button { finding = true; model.pickName = name; model.pickCurrentLocation(kind) { finding = false } } label: {
                        option("location.fill", "Use my current location", finding ? "Finding the address…" : "Your position now")
                    }
                    Button { model.pickName = name; model.picker = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { model.mapPick = kind } } label: {
                        option("mappin.and.ellipse", "Choose on the map", "Move the map under the pin")
                    }
                }
                if !q.trimmingCharacters(in: .whitespaces).isEmpty {
                    Section {
                        if session.suggestions.isEmpty { Text(session.suggestDone ? "No matches" : "Searching…").foregroundColor(.secondary) }
                        ForEach(session.suggestions) { s in
                            Button {
                                model.pickName = name
                                model.savePicked(kind, label: s.address.isEmpty ? s.name : "\(s.name), \(s.address)", spot: String(format: "%.6f,%.6f", s.lat, s.lon))
                            } label: {
                                option("mappin.circle.fill", s.name, [s.address, s.km >= 0 ? String(format: "%.1f km", s.km) : ""].filter { !$0.isEmpty }.joined(separator: " · "))
                            }
                        }
                    }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .navigationBarLeading) { Button("Cancel") { dismiss() } } }
        }
        .navigationViewStyle(.stack)
        .onAppear { DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { focus = kind == .add ? 1 : 2 } }
        .onDisappear { session.updateSuggestions("") }
    }

    private func option(_ icon: String, _ title: String, _ sub: String) -> some View {
        HStack(spacing: 12) {
            ZStack { Circle().fill(Color.accentColor.opacity(0.14)).frame(width: 36, height: 36); Image(systemName: icon).foregroundColor(.accentColor) }
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.body.weight(.semibold)).foregroundColor(.primary)
                if !sub.isEmpty { Text(sub).font(.caption).foregroundColor(.secondary) }
            }
        }
    }
}
