import SwiftUI
import CoreLocation

// Parts of the home screen, ported 1:1 from the browser design copy `phonejs/home.html` (texts, sizes, rules).

let wpGreen = Color(red: 0.094, green: 0.502, blue: 0.220)          // #188038 (trip time, Start)
let wpGreenDark = Color(red: 0.482, green: 0.878, blue: 0.839)      // #7be0d6 (dark mode)
let wpRed = Color(red: 0.918, green: 0.263, blue: 0.208)            // #ea4335 (pins)
let wpBlue = Color(red: 0.059, green: 0.325, blue: 0.996)           // #0f53fe (selected)
let wpTurnGreen = Color(red: 0.059, green: 0.482, blue: 0.271)      // #0f7b45 (turn card)
let wpThenGreen = Color(red: 0.039, green: 0.361, blue: 0.200)      // #0a5c33 ("Then")

// MARK: search bar + suggestions

struct HomeSearchBar: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession
    var typing: FocusState<Bool>.Binding
    var onSettings: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").foregroundColor(.secondary)
            TextField("Where to?", text: $model.query)
                .autocapitalization(.none).disableAutocorrection(true)
                .focused(typing)
                .submitLabel(.search)
                .onSubmit { model.submitSearch() }
                .onChange(of: model.query) { session.updateSuggestions($0) }
            if !model.query.isEmpty {
                Button { model.clearSearch() } label: { Image(systemName: "xmark").font(.system(size: 15, weight: .semibold)).foregroundColor(.secondary) }
                    .accessibilityLabel("Clear")
            }
            Divider().frame(height: 22)
            Button { typing.wrappedValue = false; onSettings() } label: {
                Image(systemName: "gearshape.fill").font(.title3).foregroundColor(.secondary)
            }
            .accessibilityLabel("Settings")
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
        .background(Capsule().fill(Color(.systemBackground)).shadow(color: .black.opacity(0.2), radius: 6, y: 2))
    }
}

/// Under the search bar while typing: live suggestions (offline, then online + typo tolerant); empty field =
/// recent destinations.
struct HomeSuggestions: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var session: NativeNavSession
    var typing: FocusState<Bool>.Binding

    var body: some View {
        let q = model.query.trimmingCharacters(in: .whitespaces)
        VStack(alignment: .leading, spacing: 0) {
            if q.isEmpty {
                ForEach(session.recents, id: \.self) { r in
                    row(icon: "clock.arrow.circlepath", title: r.label, sub: "") {
                        typing.wrappedValue = false
                        if r.shared { session.goRecent(r) } else { model.submitSearch(r.label) }
                    }
                }
            } else if session.suggestions.isEmpty {
                Text(q.count >= 3 ? "Searching…" : "No suggestions: press Search for “\(q)”")
                    .font(.subheadline).foregroundColor(.secondary).padding(.vertical, 10)
            } else {
                ForEach(session.suggestions) { s in
                    row(icon: "mappin.circle.fill", title: s.name,
                        sub: [s.address, s.km >= 0 ? String(format: "%.1f km", s.km) : "", s.category].filter { !$0.isEmpty }.joined(separator: " · ")) {
                        typing.wrappedValue = false
                        model.directions(name: s.name, lat: s.lat, lon: s.lon, address: s.address)
                    }
                }
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 16).fill(Color(.systemBackground)).shadow(color: .black.opacity(0.18), radius: 6, y: 2))
    }

    private func row(icon: String, title: String, sub: String, action: @escaping () -> Void) -> some View {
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
        .overlay(Divider(), alignment: .bottom)
    }
}

// MARK: results list

struct HomeResultsList: View {
    @ObservedObject var model: HomeModel

    var body: some View {
        VStack(spacing: 0) {
            if model.searching {
                HStack(spacing: 8) { ProgressView(); Text("Searching…").foregroundColor(.secondary) }.padding(14)
            }
            ForEach(model.results) { r in
                let sel = model.resultSel == r.id
                HStack(spacing: 12) {
                    ZStack {
                        Circle().fill(sel ? wpBlue : wpRed).frame(width: 36, height: 36)
                        Image(systemName: HomeModel.symbol(for: r.category)).font(.system(size: 16, weight: .semibold)).foregroundColor(.white)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(r.title).font(.system(size: 16, weight: .semibold)).fixedSize(horizontal: false, vertical: true)
                        if !r.meta.isEmpty { Text(r.meta).font(.footnote).foregroundColor(.secondary).lineLimit(1) }
                        if !r.address.isEmpty { Text(r.address).font(.footnote).foregroundColor(.secondary).lineLimit(1) }
                    }
                    Spacer(minLength: 0)
                    Button { model.directions(name: r.name, lat: r.lat, lon: r.lon, address: r.address) } label: {
                        Image(systemName: "arrow.triangle.turn.up.right.diamond.fill").font(.system(size: 18)).foregroundColor(.white)
                            .frame(width: 40, height: 40).background(Circle().fill(Color.accentColor))
                    }
                    .accessibilityLabel("Directions")
                }
                .padding(.horizontal, 12).padding(.vertical, 11)
                .background(sel ? Color.accentColor.opacity(0.12) : Color.clear)
                .contentShape(Rectangle())
                .onTapGesture { model.selectResult(r.id) }
                .overlay(Divider(), alignment: .bottom)
            }
        }
        .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

// MARK: place card

struct HomePlaceCard: View {
    @ObservedObject var model: HomeModel
    let place: HomeModel.Place

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                Text(place.name).font(.system(size: 22, weight: .bold)).fixedSize(horizontal: false, vertical: true)
                Spacer()
                CloseCircle { model.closePlace() }
            }
            Text([HomeModel.categoryName(place.category), place.km >= 0 ? String(format: "%.1f km away", place.km) : ""].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.subheadline).foregroundColor(.secondary)
            Text(place.address.isEmpty ? "Finding the address…" : place.address).font(.subheadline).foregroundColor(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            Button { model.directions(name: place.name, lat: place.lat, lon: place.lon, address: place.address) } label: {
                Label("Directions", systemImage: "arrow.triangle.turn.up.right.diamond.fill").font(.system(size: 16, weight: .semibold))
                    .frame(maxWidth: .infinity).padding(.vertical, 12)
                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.accentColor)).foregroundColor(.white)
            }
            .padding(.top, 10)
            HStack(spacing: 8) {
                square("house.fill", "Home") { model.setHomeWork(.home, label: place.label, spot: place.spot) }
                square("briefcase.fill", "Work") { model.setHomeWork(.work, label: place.label, spot: place.spot) }
                square("bookmark.fill", "Save") { model.savePlace(name: place.name, label: place.label, spot: place.spot) }
                square("doc.on.doc.fill", "Copy") { model.copy(place.spot) }
            }
            .padding(.top, 6)
        }
    }

    private func square(_ icon: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.system(size: 20))
                Text(title).font(.caption.weight(.semibold))
            }
            .frame(maxWidth: .infinity).padding(.vertical, 10)
            .background(RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemGroupedBackground)))
            .foregroundColor(.accentColor)
        }
        .buttonStyle(.plain)
    }
}

struct CloseCircle: View {
    var action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark").font(.system(size: 14, weight: .bold)).foregroundColor(.primary)
                .frame(width: 34, height: 34).background(Circle().fill(Color(.tertiarySystemFill)))
        }
        .accessibilityLabel("Close")
    }
}

// MARK: trip card (route being computed / route ready / riding) and the destination card (check, not found)

struct HomeTripCard: View {
    @ObservedObject var model: HomeModel
    @ObservedObject var dest: DestinationController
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

    @ViewBuilder private func tripBody(name: String, info: DestInfo?) -> some View {
        if !model.routeActive {
            Text(name).font(.system(size: 18, weight: .bold)).padding(.trailing, 44).fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 8) { ProgressView().scaleEffect(0.8); Text("Finding routes…").font(.subheadline).foregroundColor(.secondary) }.padding(.top, 6)
        } else {
            let ri = model.routeSel < model.routeInfos.count ? model.routeInfos[model.routeSel] : nil
            let min = ri?.min ?? Int((info?.route?.min ?? info?.min ?? 0).rounded())
            let km = ri?.km ?? (info?.route?.km ?? info?.km ?? 0)
            let eta = Date().addingTimeInterval(Double(max(min, 0)) * 60)
            (Text(HomeModel.fmtMin(max(1, min))).font(.system(size: 28, weight: .bold)).foregroundColor(scheme == .dark ? wpGreenDark : wpGreen)
             + Text(String(format: " · %.1f km", km)).font(.system(size: 17, weight: .medium)).foregroundColor(.secondary))
                .padding(.trailing, 44)
            (Text("to ").foregroundColor(.secondary) + Text(name).foregroundColor(.primary).fontWeight(.semibold)
             + Text(" · arrive " + HomeModel.hhmm(eta)).foregroundColor(.secondary))
                .font(.subheadline).fixedSize(horizontal: false, vertical: true).padding(.top, 2)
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
                            .background(RoundedRectangle(cornerRadius: 12).fill(on ? Color.accentColor : Color(.systemBackground)))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(on ? Color.accentColor : Color(.separator), lineWidth: 1.5))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.top, 12)
            }
            if model.routeChoice {
                Button { model.startRoute() } label: {
                    Label("Start", systemImage: "location.north.fill").font(.system(size: 17, weight: .semibold))
                        .frame(maxWidth: .infinity).padding(.vertical, 13)
                        .background(RoundedRectangle(cornerRadius: 14).fill(wpGreen)).foregroundColor(.white)
                }
                .padding(.top, 12)
            }
        }
    }

    @ViewBuilder private func destBody(name: String, info: DestInfo?, failed: Bool) -> some View {
        Text(failed ? "Not found" : Self.caption(info)).font(.caption).foregroundColor(failed ? .red : .secondary)
        Text(name).font(.system(size: 17, weight: .semibold)).fixedSize(horizontal: false, vertical: true)
        let ridersChoice = (info?.how ?? "").range(of: "picked|saved|personal|home|work", options: [.regularExpression, .caseInsensitive]) != nil
        if !failed, !ridersChoice, info?.needsAttention == true || info?.verified == false, info?.state != "resolving" {
            Label("Check destination", systemImage: "exclamationmark.triangle.fill").font(.caption.weight(.semibold)).foregroundColor(.orange).padding(.top, 6)
        }
        if failed {
            Text(info?.error?.message.isEmpty == false ? info!.error!.message : "Couldn't find “\(name)”. Check the spelling or try another name.")
                .font(.subheadline).foregroundColor(.red).padding(.top, 6).fixedSize(horizontal: false, vertical: true)
        }
        HStack(spacing: 10) {
            Button { failed ? onSearchAgain(name) : onCheck() } label: {
                Label(failed ? "Search again" : "Details", systemImage: failed ? "magnifyingglass" : "map").frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            Button(role: .destructive) { onNotThis() } label: { Label("Not this", systemImage: "xmark").frame(maxWidth: .infinity) }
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
            HStack(alignment: .center) {
                Text(model.greeting).font(.system(size: 24, weight: .bold))
                Spacer()
                Button { withAnimation { model.showWeatherHours.toggle() } } label: {
                    HStack(spacing: 6) {
                        if let w = model.weather {
                            Image(systemName: HomeModel.weatherSymbol(w.code, day: w.isDay)).renderingMode(.original).font(.system(size: 20))
                            Text("\(w.temp)°").font(.system(size: 17, weight: .semibold))
                        } else { Image(systemName: "cloud").font(.system(size: 20)); Text("–°").font(.system(size: 17, weight: .semibold)) }
                    }
                    .padding(.horizontal, 12).padding(.vertical, 9)
                    .background(RoundedRectangle(cornerRadius: 14).fill(Color(.secondarySystemGroupedBackground)))
                    .foregroundColor(.primary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Weather")
            }
            Text(line.text).font(.footnote.weight(line.rain ? .semibold : .regular)).foregroundColor(line.rain ? .accentColor : .secondary)
            if model.showWeatherHours, let w = model.weather {
                VStack(spacing: 0) {
                    ForEach(Array(w.hours.enumerated()), id: \.offset) { _, h in
                        HStack {
                            Text("\(h.time)  \(HomeModel.weatherKind(h.code).text)")
                            Spacer()
                            Text("\(h.temp)°  ·  rain \(h.rain)%").foregroundColor(.secondary)
                        }
                        .font(.subheadline).padding(.vertical, 4)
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
                chip("house.fill", "Home", session.home.isEmpty ? "Set your home" : model.homeLabel) {
                    session.home.isEmpty ? model.openPicker(.home) : model.goTo(spot: session.home, name: "Home")
                }
                chip("briefcase.fill", "Work", session.work.isEmpty ? "Set your work" : model.workLabel) {
                    session.work.isEmpty ? model.openPicker(.work) : model.goTo(spot: session.work, name: "Work")
                }
                ForEach(model.saved) { p in chip("star.fill", p.name, p.label) { model.goTo(spot: p.spot, name: p.name) } }
                Button { model.openPicker(.add) } label: {
                    HStack(spacing: 8) {
                        ZStack { Circle().fill(Color.accentColor.opacity(0.14)).frame(width: 34, height: 34); Image(systemName: "plus").font(.system(size: 16, weight: .bold)).foregroundColor(.accentColor) }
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

    private func chip(_ icon: String, _ name: String, _ sub: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                ZStack { Circle().fill(Color.accentColor).frame(width: 34, height: 34); Image(systemName: icon).font(.system(size: 15)).foregroundColor(.white) }
                VStack(alignment: .leading, spacing: 1) {
                    Text(name).font(.system(size: 15, weight: .semibold)).foregroundColor(.primary).lineLimit(1)
                    Text(sub).font(.caption).foregroundColor(.secondary).lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(6).padding(.trailing, 8)
            .frame(width: 150, height: 46)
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
            Text("Nearby").font(.headline)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(items, id: \.1) { it in
                        Button { onPick(it.2) } label: {
                            HStack(spacing: 6) { Image(systemName: it.0).foregroundColor(.accentColor); Text(it.1).foregroundColor(.primary) }
                                .font(.subheadline).padding(.horizontal, 13).padding(.vertical, 8)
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
                Text("Recent").font(.headline)
                VStack(spacing: 0) {
                    ForEach(session.recents, id: \.self) { r in
                        Button { if r.shared { session.goRecent(r) } else { model.submitSearch(r.label) } } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "clock.arrow.circlepath").foregroundColor(.secondary)
                                Text(r.label).foregroundColor(.primary).lineLimit(1)
                                Spacer(minLength: 0)
                            }
                            .padding(.vertical, 11).padding(.horizontal, 14).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .overlay(Divider(), alignment: .bottom)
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
                round(model.nav3d ? "safari" : "location.north.line", "2D / 3D") { model.nav3d.toggle() }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
            .padding(.trailing, 12).padding(.top, 170)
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
                        Image(systemName: l.arrived ? "flag.fill" : HomeModel.turnSymbol(l.turnType)).font(.system(size: 40, weight: .bold))
                        if !l.arrived { Text(HomeModel.fmtDist(l.distM)).font(.system(size: 15, weight: .bold)).lineLimit(1) }
                    }
                    .frame(width: 60)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(l.arrived ? "You have arrived" : (l.street.isEmpty ? (straight ? "Continue" : l.turnLabel) : l.street))
                            .font(.system(size: 25, weight: .bold)).fixedSize(horizontal: false, vertical: true)
                        if !l.arrived, !l.thenStreet.isEmpty, l.thenStreet != l.street {
                            (Text("toward ") + Text(l.thenStreet).font(.system(size: 17, weight: .semibold))).font(.system(size: 15)).opacity(0.92)
                        } else if !l.arrived, !l.street.isEmpty, !straight {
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
                    HStack(spacing: 6) { Text("Then"); Image(systemName: HomeModel.turnSymbol(l.thenType)).font(.system(size: 18, weight: .bold)) }
                        .font(.system(size: 15, weight: .semibold)).foregroundColor(.white)
                        .padding(.horizontal, 14).padding(.top, 10).padding(.bottom, 7)
                        .background(UnevenBottomRect(radius: 12).fill(wpThenGreen))
                        .padding(.top, -4)
                }
            }
        }
    }

    private func bottomBar(_ l: HomeModel.Live?) -> some View {
        HStack(spacing: 14) {
            Button { onEnd() } label: {
                Image(systemName: "xmark").font(.system(size: 17, weight: .bold)).foregroundColor(.primary)
                    .frame(width: 46, height: 46).background(Circle().fill(Color(.tertiarySystemFill)))
            }
            .accessibilityLabel("End route")
            VStack(alignment: .leading, spacing: 1) {
                if let s = l?.remainS {
                    Text(HomeModel.fmtMin(max(1, Int((Double(s) / 60).rounded())))).font(.system(size: 26, weight: .bold)).foregroundColor(wpGreen)
                    Text(HomeModel.fmtDist(l?.remainM ?? 0) + " · " + HomeModel.hhmm(Date().addingTimeInterval(Double(s)))).font(.subheadline).foregroundColor(.secondary)
                }
            }
            Spacer()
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

/// Rectangle with rounded bottom corners only (the "Then" box under the turn card).
struct UnevenBottomRect: Shape {
    var radius: CGFloat
    func path(in r: CGRect) -> Path {
        Path(UIBezierPath(roundedRect: r, byRoundingCorners: [.bottomLeft, .bottomRight], cornerRadii: CGSize(width: radius, height: radius)).cgPath)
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
                Image(systemName: "mappin").font(.system(size: 44, weight: .bold)).foregroundColor(wpRed)
                    .shadow(color: .black.opacity(0.3), radius: 2, y: 2)
                    .position(x: g.size.width / 2, y: g.size.height / 2 - 60 - 22)
            }
            .allowsHitTesting(false)
            VStack {
                Spacer()
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.headline)
                    Text("Move the map so the pin is on the place").font(.footnote).foregroundColor(.secondary)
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
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let title = kind == .home ? "Set home" : kind == .work ? "Set work" : "Add a place"
        NavigationView {
            List {
                if kind == .add {
                    Section { HStack { Image(systemName: "pencil").foregroundColor(.secondary); TextField("Name (e.g. Gym, Mom's house)", text: $name) } }
                }
                Section {
                    HStack {
                        Image(systemName: "magnifyingglass").foregroundColor(.secondary)
                        TextField("Search for a place or address", text: $q).autocapitalization(.none).disableAutocorrection(true)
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
                        if session.suggestions.isEmpty { Text("Searching…").foregroundColor(.secondary) }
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
