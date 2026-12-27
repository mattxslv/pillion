import SwiftUI

/// Settings › Verified destinations: the rider's own checked places (PersonalPlacesStore). The search uses
/// them first; nothing is added without the rider saving it.
struct PersonalPlacesView: View {
    @ObservedObject private var store = PersonalPlacesStore.shared
    @State private var editing: PersonalPlace?

    var body: some View {
        List {
            if store.places.isEmpty {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("No verified destinations yet").font(.headline)
                        Text("On the destination check screen, tap \u{201C}Save verified destination\u{201D} once you know the pin and the entrance are right. Waypoint then goes straight there next time.")
                            .font(.footnote).foregroundColor(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            }
            Section(footer: Text("Stored on this iPhone only (Application Support, kept when the offline map is updated or deleted). Waypoint never adds places by itself.")) {
                ForEach(store.places) { p in
                    Button { editing = p } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(p.name).font(.body.weight(.semibold)).foregroundColor(.primary)
                            if !p.aliases.isEmpty {
                                Text("Also: " + p.aliases.joined(separator: ", ")).font(.caption).foregroundColor(.secondary).lineLimit(1)
                            }
                            HStack(spacing: 8) {
                                Label("Verified \(p.verifiedAt)", systemImage: "checkmark.seal.fill").foregroundColor(.green)
                                if p.motoEntrance != nil { Label("Moto parking", systemImage: "parkingsign.circle") }
                                if p.arrival != nil { Label("Arrival point", systemImage: "flag") }
                            }
                            .font(.caption2).foregroundColor(.secondary)
                        }
                        .padding(.vertical, 2)
                    }
                }
                .onDelete { idx in store.delete(Set(idx.map { store.places[$0].id })) }
            }
            if !store.lastError.isEmpty {
                Section { Text(store.lastError).foregroundColor(.red).font(.footnote) }
            }
        }
        .navigationTitle("Verified destinations")
        .toolbar { ToolbarItem(placement: .navigationBarTrailing) { if !store.places.isEmpty { EditButton() } } }
        .sheet(item: $editing) { p in PersonalPlaceEditor(place: p, isNew: false) }
    }
}

/// Edit (or create) one verified destination. Coordinates are plain decimal degrees.
struct PersonalPlaceEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var place: PersonalPlace
    @State private var aliases: String
    @State private var lat: String
    @State private var lon: String
    @State private var arrLat: String
    @State private var arrLon: String
    @State private var motoLat: String
    @State private var motoLon: String
    @State private var motoNote: String
    @State private var pickLat: String
    @State private var pickLon: String
    @State private var pickNote: String
    @State private var verifiedDate: Date
    @State private var confirmDelete = false
    let isNew: Bool

    init(place: PersonalPlace, isNew: Bool) {
        self.isNew = isNew
        _place = State(initialValue: place)
        _aliases = State(initialValue: place.aliases.joined(separator: ", "))
        _lat = State(initialValue: Self.fmt(place.lat)); _lon = State(initialValue: Self.fmt(place.lon))
        _arrLat = State(initialValue: place.arrival.map { Self.fmt($0.lat) } ?? "")
        _arrLon = State(initialValue: place.arrival.map { Self.fmt($0.lon) } ?? "")
        _motoLat = State(initialValue: place.motoEntrance.map { Self.fmt($0.lat) } ?? "")
        _motoLon = State(initialValue: place.motoEntrance.map { Self.fmt($0.lon) } ?? "")
        _motoNote = State(initialValue: place.motoEntrance?.note ?? "")
        _pickLat = State(initialValue: place.pickup.map { Self.fmt($0.lat) } ?? "")
        _pickLon = State(initialValue: place.pickup.map { Self.fmt($0.lon) } ?? "")
        _pickNote = State(initialValue: place.pickup?.note ?? "")
        _verifiedDate = State(initialValue: Self.dateFormatter.date(from: place.verifiedAt) ?? Date())
    }

    private static func fmt(_ v: Double) -> String { String(format: "%.6f", v) }
    private static let dateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    private func num(_ s: String) -> Double? { Double(s.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")) }
    private func point(_ la: String, _ lo: String, _ note: String = "") -> PlacePoint? {
        guard let a = num(la), let b = num(lo), abs(a) <= 90, abs(b) <= 180 else { return nil }
        return PlacePoint(lat: a, lon: b, note: note.trimmingCharacters(in: .whitespaces))
    }
    private var valid: Bool { !place.name.trimmingCharacters(in: .whitespaces).isEmpty && point(lat, lon) != nil }

    var body: some View {
        NavigationView {
            Form {
                Section(header: Text("Name")) {
                    TextField("Name (e.g. Office, Lola's house)", text: $place.name)
                    TextField("Other names, comma separated", text: $aliases)
                        .autocapitalization(.none).disableAutocorrection(true)
                    TextField("Address (optional)", text: $place.address)
                    TextField("Category (optional, e.g. office, garage)", text: $place.category)
                }
                Section(header: Text("Place"), footer: Text("Decimal degrees, e.g. 14.656700 and 121.030200.")) {
                    coordRow("Latitude", $lat); coordRow("Longitude", $lon)
                }
                Section(header: Text("Where the route ends (optional)")) {
                    coordRow("Latitude", $arrLat); coordRow("Longitude", $arrLon)
                }
                Section(header: Text("Motorcycle parking entrance (optional)")) {
                    coordRow("Latitude", $motoLat); coordRow("Longitude", $motoLon)
                    TextField("Note (e.g. basement ramp, left of the guard)", text: $motoNote)
                }
                Section(header: Text("Pick-up / drop-off (optional)")) {
                    coordRow("Latitude", $pickLat); coordRow("Longitude", $pickLon)
                    TextField("Note", text: $pickNote)
                }
                Section(header: Text("Checked")) {
                    DatePicker("Verified on", selection: $verifiedDate, displayedComponents: .date)
                    TextField("Notes", text: $place.notes)
                }
                if !isNew {
                    Section {
                        Button("Delete this place", role: .destructive) { confirmDelete = true }
                    }
                }
            }
            .navigationTitle(isNew ? "Save verified destination" : "Edit place")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Save") { save() }.disabled(!valid) }
            }
            .confirmationDialog("Delete \(place.name)?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Delete", role: .destructive) { PersonalPlacesStore.shared.delete([place.id]); dismiss() }
            }
        }
        .navigationViewStyle(.stack)
    }

    private func coordRow(_ title: String, _ value: Binding<String>) -> some View {
        HStack {
            Text(title).foregroundColor(.secondary)
            TextField("—", text: value).keyboardType(.numbersAndPunctuation).multilineTextAlignment(.trailing)
                .autocapitalization(.none).disableAutocorrection(true)
        }
    }

    private func save() {
        guard let p = point(lat, lon) else { return }
        var out = place
        out.name = place.name.trimmingCharacters(in: .whitespaces)
        out.aliases = aliases.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        out.lat = p.lat; out.lon = p.lon
        out.arrival = point(arrLat, arrLon)
        out.motoEntrance = point(motoLat, motoLon, motoNote)
        out.pickup = point(pickLat, pickLon, pickNote)
        out.verifiedAt = Self.dateFormatter.string(from: verifiedDate)
        PersonalPlacesStore.shared.upsert(out)
        dismiss()
    }
}
