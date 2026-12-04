import SwiftUI

struct RouteView: View {
    let routeId: String
    var routeNo: String? = nil

    var body: some View {
        StoreLoader(make: { $0.routeStore(routeId: routeId, routeNo: routeNo) }) { RouteContent(store: $0) }
    }
}

private struct RouteContent: View {
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var favorites: Store<[Favorite]>
    @EnvironmentObject private var mapModel: MapSceneModel
    @ObservedObject var store: Store<RouteUiState>
    @State private var selectedDir = "0"
    @State private var fitted = false

    private var dirs: [String] { store.state.stopsByDir.keys.sorted() }

    private var activeDir: String? {
        if dirs.contains(selectedDir) { return selectedDir }
        return dirs.first
    }

    private var activeStops: [RouteStop] {
        if let dir = activeDir, let list = store.state.stopsByDir[dir] { return list }
        return store.state.stops
    }

    private var lineColor: Color {
        Tokens.region(store.state.region, express: store.state.express)
    }

    private var favId: String { "route-" + store.state.routeId }
    private var isFavorite: Bool { favorites.state.contains { $0.id == favId } }

    var body: some View {
        let vehicleById = Dictionary(store.state.vehicles.map { ($0.id, $0) },
                                     uniquingKeysWith: { first, _ in first })
        VStack(spacing: 0) {
            header
            if dirs.count > 1 { dirBar.padding(.horizontal, 14).padding(.top, 4) }
            if store.state.branches.count > 1 { branchBar }
            ScrollView {
                LazyVStack(spacing: 0) {
                    if store.state.loading && activeStops.isEmpty {
                        StateLine(text: "노선 정보를 불러오는 중", loading: true)
                    } else if activeStops.isEmpty {
                        StateLine(text: "정류장 정보가 없어요")
                    }
                    ForEach(activeStops) { stop in
                        ForEach(stop.vehiclesNext, id: \.self) { vid in
                            busRow(id: vid, vehicle: vehicleById[vid], passed: stop.passed)
                        }
                        stopRow(stop)
                        ForEach(stop.vehiclesHere, id: \.self) { vid in
                            busRow(id: vid, vehicle: vehicleById[vid], passed: stop.passed)
                        }
                    }
                }
                .padding(.horizontal, 14).padding(.bottom, 16).padding(.top, 8)
            }
        }
        .foregroundStyle(Tokens.fg)
        .onAppear {
            mapModel.follow = { id in store.send(.followVehicle(store.state.followedId == id ? nil : id)) }
            publish()
        }
        .onChange(of: store.state) { _, _ in publish() }
        .onChange(of: selectedDir) { _, _ in publish() }
        .onDisappear {
            guard mapModel.route?.routeId == store.state.routeId else { return }
            mapModel.route = nil
            mapModel.followedId = nil
            mapModel.followDragged = false
            mapModel.follow = nil
        }
    }

    /// Hand the route to the shared Naver map (stops by tier, lines, buses, followed halo).
    private func publish() {
        let s = store.state
        var scene = RouteScene()
        scene.routeId = s.routeId
        scene.activeDir = activeDir
        scene.stops = SceneBuilder.stopInputs(s.stopsByDir)
        let official = SceneBuilder.officialLines(s.lines, activeDir: activeDir)
        scene.lines = official.isEmpty ? SceneBuilder.fallbackLines(s.stopsByDir, activeDir: activeDir) : official
        scene.buses = SceneBuilder.buses(s.vehicles, followed: s.followedId, activeDir: activeDir,
                                         circular: dirs.count < 2)
        mapModel.route = scene
        if mapModel.followedId != s.followedId { mapModel.followDragged = false }
        mapModel.followedId = s.followedId
        if !fitted, !scene.stops.isEmpty {
            fitted = true
            let first = scene.stops.filter { $0.dir == (activeDir ?? "0") }
            mapModel.fitRoute(first.isEmpty ? scene.stops : first)
        }
    }

    // MARK: header

    private var subtitle: String {
        let n = store.state.vehicles.count
        if !store.state.statusText.isEmpty { return store.state.statusText }
        if store.state.loading { return "조회 중" }
        return n > 0 ? "버스 \(n)대 운행 중" : "운행 버스 없음"
    }

    private var header: some View {
        HStack(spacing: 4) {
            IconButton(icon: router.wide ? .close : .back, label: router.wide ? "노선 닫기" : "뒤로 돌아가기") { router.closeRoute() }
            RouteSign(no: store.state.routeNo, region: store.state.region, express: store.state.express, size: .large)
            VStack(alignment: .leading, spacing: 1) {
                let title = !store.state.subtitle.isEmpty ? store.state.subtitle
                    : ((!store.state.title.isEmpty && store.state.title != store.state.routeNo)
                       ? store.state.title : (activeStops.last.map { "\($0.name) 방면" } ?? ""))
                if !title.isEmpty { Text(title).font(.system(size: 15, weight: .bold)).lineLimit(1) }
                Text(subtitle).font(.system(size: 12))
                    .foregroundStyle(store.state.statusStale ? Tokens.muted.opacity(0.7) : Tokens.muted).lineLimit(1)
            }
            .padding(.leading, 6)
            Spacer(minLength: 4)
            IconButton(icon: .star, label: "즐겨찾기", filled: isFavorite, tint: isFavorite ? Tokens.accent : Tokens.muted) {
                if isFavorite {
                    favorites.send(.removeFavorite(favId))
                } else {
                    favorites.send(.addFavorite(Favorite(id: favId, kind: .route, name: store.state.routeNo,
                                                         region: store.state.region, routeNo: store.state.routeNo)))
                }
            }
            .accessibilityAddTraits(isFavorite ? .isSelected : [])
            if !router.wide {
                IconButton(icon: .close, label: "노선 닫기") { router.clear() }
            }
        }
        .padding(.horizontal, 8)
        .frame(minHeight: 52)
    }

    private var dirBar: some View {
        SegmentBar(items: dirs.map { dir in
            let dest = store.state.stopsByDir[dir]?.last?.name
            let title = dest.map { "\($0) 방면" } ?? (dir == "0" ? "정방향" : "역방향")
            let count = store.state.vehicles.filter { $0.moveDir == dir }.count
            return SegmentBar<String>.Item(id: dir, title: title, count: "\(count)대")
        }, selection: activeDir) { selectedDir = $0 }
    }

    private var branchBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(store.state.branches) { b in
                    let on = (b.id == "all" && store.state.selectedBranch == nil)
                        || (b.routeTCd != nil && store.state.selectedBranch == b.routeTCd)
                    Button { store.send(.selectBranch(b.routeTCd)) } label: {
                        Text(b.label)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(on ? Tokens.onAccent : Tokens.fg)
                            .padding(.horizontal, 12).frame(minHeight: Tokens.chip)
                            .background(on ? Tokens.accent : Tokens.bg2, in: Capsule())
                            .frame(minHeight: Tokens.touch)
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, 14)
        }
    }

    // MARK: rows (mockup `.st`: bus chip column | rail + dot | name)

    private let chipColumn: CGFloat = 58
    private let railColumn: CGFloat = 22

    private func rail(_ color: Color, dot: Bool, selected: Bool = false, passed: Bool) -> some View {
        ZStack {
            Rectangle().fill(color).frame(width: 3)
            if dot {
                Circle().fill(Tokens.bg)
                    .overlay(Circle().stroke(selected ? Tokens.accent : color, lineWidth: selected ? 5 : 3))
                    .frame(width: selected ? 17 : 13, height: selected ? 17 : 13)
            }
        }
        .frame(width: railColumn)
    }

    private func stopRow(_ stop: RouteStop) -> some View {
        let railColor = stop.passed ? Tokens.passed : Tokens.fg
        return HStack(spacing: 8) {
            Color.clear.frame(width: chipColumn)
            rail(railColor, dot: true, passed: stop.passed)
            Text(stop.name)
                .font(.system(size: 15, weight: stop.vehicleHere ? .bold : .regular))
                .foregroundStyle(stop.passed ? Tokens.muted : Tokens.fg)
                .lineLimit(1)
            Spacer(minLength: 4)
            DgIconView(icon: .chevronRight, size: 14).foregroundStyle(Tokens.muted.opacity(0.7))
        }
        .frame(minHeight: Tokens.touch)
        .contentShape(Rectangle())
        .onTapGesture {
            if let bsId = stop.bsId {
                if let lat = stop.lat, let lng = stop.lng { router.focusMap(lat: lat, lng: lng, zoom: 17) }
                router.push(.stop(bsId))
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityHint("노선도 보기")
    }

    private func busRow(id: String, vehicle: VehiclePos?, passed: Bool) -> some View {
        let followed = store.state.followedId == id
        let dimmed = passed && !followed
        let railColor = dimmed ? Tokens.passed : Tokens.fg
        let plate: String = {
            if let p = vehicle?.plate, !p.isEmpty { return p }
            if let n = vehicle?.routeNo, !n.isEmpty { return n }
            return id
        }()
        var caption: [String] = []
        if vehicle?.stopLevel == true { caption.append("정류장 단위") }
        if vehicle?.lowFloor == true { caption.append("저상") }
        return Button {
            store.send(.followVehicle(followed ? nil : id))
        } label: {
            HStack(spacing: 8) {
                Text(plate)
                    .font(.system(size: 12, weight: .bold).monospacedDigit())
                    .foregroundStyle(followed ? Tokens.onAccent : Tokens.signFg)
                    .frame(width: chipColumn, height: 26)
                    .background(followed ? Tokens.accent : (dimmed ? Tokens.passed : Tokens.sign),
                                in: RoundedRectangle(cornerRadius: 5, style: .continuous))
                rail(railColor, dot: false, passed: passed)
                Text(caption.joined(separator: " · "))
                    .font(.system(size: 12)).foregroundStyle(Tokens.muted).lineLimit(1)
                Spacer(minLength: 4)
            }
            .frame(minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(vehicle?.routeNo ?? "") \(plate)")
        .accessibilityAddTraits(followed ? .isSelected : [])
    }
}
