import Foundation

/// Sample-data backend so the app builds and runs without Shared.xcframework.
@MainActor
final class FakeBackend: DgbusBackend {
    let connection: Store<ConnectionState>
    let auth: Store<AuthState>
    let favorites: Store<[Favorite]>
    let theme: Store<ThemePref>
    let layers: Store<MapLayersUi>
    let catalog: Store<[CatalogStopPos]>
    private let authCont: AsyncStream<AuthState>.Continuation

    init() {
        let c = AsyncStream<ConnectionState>.makeStream()
        let a = AsyncStream<AuthState>.makeStream()
        let f = AsyncStream<[Favorite]>.makeStream()
        let t = AsyncStream<ThemePref>.makeStream()
        authCont = a.continuation
        connection = Store(initial: .polling, updates: c.stream)
        auth = Store(initial: .notRequired, updates: a.stream)
        theme = Store(initial: .system, updates: t.stream, send: { intent in
            if case .setTheme(let p) = intent { t.continuation.yield(p) }
        })
        let l = AsyncStream<MapLayersUi>.makeStream()
        var current = MapLayersUi()
        layers = Store(initial: current, updates: l.stream, send: { intent in
            if case .setLayer(let k, let v) = intent { current[k] = v; l.continuation.yield(current) }
        })
        catalog = Store(initial: [], updates: AsyncStream<[CatalogStopPos]>.makeStream().stream)
        let list = FavoriteList(FakeData.favorites)
        favorites = Store(initial: FakeData.favorites, updates: f.stream, send: { intent in
            if list.apply(intent) { f.continuation.yield(list.items) }
        })
    }

    func homeStore() -> Store<HomeUiState> {
        let s = AsyncStream<HomeUiState>.makeStream()
        s.continuation.yield(FakeData.home)
        return Store(initial: FakeData.home, updates: s.stream)
    }

    func routeStore(routeId: String, routeNo: String?) -> Store<RouteUiState> {
        let s = AsyncStream<RouteUiState>.makeStream()
        var current = FakeData.route(routeId)
        if let routeNo, !routeNo.isEmpty, current.routeNo.isEmpty { current.routeNo = routeNo }
        let cont = s.continuation
        return Store(initial: current, updates: s.stream, send: { intent in
            switch intent {
            case .selectBranch(let b):
                current.selectedBranch = b
                cont.yield(current)
            case .followVehicle(let vid):
                current = FakeData.withFollow(current, vehicleId: vid)
                cont.yield(current)
            default:
                break
            }
        })
    }

    func stopStore(bsId: String) -> Store<StopUiState> {
        let s = AsyncStream<StopUiState>.makeStream()
        return Store(initial: FakeData.stop(bsId), updates: s.stream)
    }

    func searchStore() -> Store<SearchUiState> {
        let s = AsyncStream<SearchUiState>.makeStream()
        let cont = s.continuation
        return Store(initial: SearchUiState(), updates: s.stream, send: { intent in
            guard case .query(let q) = intent else { return }
            let t = q.trimmingCharacters(in: .whitespaces)
            cont.yield(SearchUiState(
                query: q,
                routes: t.isEmpty ? [] : FakeData.routes.filter { $0.routeNo.contains(t) || $0.title.contains(t) },
                stops: t.isEmpty ? [] : FakeData.stops.filter { $0.name.contains(t) }))
        })
    }

    func onForeground() {}
    func onBackground() {}

    func loginUrl() -> URL? { URL(string: "https://test.hanggok.net/") }
    func completeLogin(callbackUrl: String) async -> Bool { authCont.yield(.authenticated(expiresAt: nil)); return true }
    func logout() async { authCont.yield(.needsLogin) }
}

enum FakeData {
    static let stops: [StopSummary] = [
        StopSummary(id: "7001", name: "반월당", region: .daegu, lat: 35.8656, lng: 128.5934, distanceText: "120m"),
        StopSummary(id: "gs-12", name: "경산시청", region: .gyeongsan, lat: 35.8251, lng: 128.7415, distanceText: "310m"),
        StopSummary(id: "7002", name: "칠곡운암역", region: .daegu, lat: 35.9308, lng: 128.5553, distanceText: "6.8km"),
        StopSummary(id: "7003", name: "칠곡경대병원", region: .daegu, lat: 35.9565, lng: 128.5637, distanceText: "9.5km"),
        StopSummary(id: "7004", name: "북구청", region: .daegu, lat: 35.8858, lng: 128.5829, distanceText: "2.3km"),
        StopSummary(id: "7005", name: "대구역", region: .daegu, lat: 35.8760, lng: 128.5961, distanceText: "1.2km"),
        StopSummary(id: "7006", name: "계명대", region: .daegu, lat: 35.8558, lng: 128.4882, distanceText: "8.9km"),
    ]

    static let routes: [RouteHit] = [
        RouteHit(id: "401", routeNo: "401", region: .daegu, express: false, title: "칠곡 ↔ 대구역"),
        RouteHit(id: "ex1", routeNo: "급행1", region: .daegu, express: true, title: "성서 ↔ 동대구"),
        RouteHit(id: "c2", routeNo: "순환2", region: .daegu, express: false, title: "대구역 순환"),
        RouteHit(id: "gs800", routeNo: "800", region: .gyeongsan, express: false, title: "경산 ↔ 대구"),
        RouteHit(id: "yc100", routeNo: "100", region: .yeongcheon, express: false, title: "영천시내 순환"),
    ]

    static let favorites: [Favorite] = [
        Favorite(id: "stop-7001", kind: .stop, name: "반월당", region: .daegu, routeNo: nil),
        Favorite(id: "stop-gs-12", kind: .stop, name: "경산시청", region: .gyeongsan, routeNo: nil),
        Favorite(id: "route-yc100", kind: .route, name: "영천 100", region: .yeongcheon, routeNo: "100"),
    ]

    static func arrival(_ id: String, routeId: String, low: Bool = true,
                        to dest: String, _ min: String, _ left: String) -> Arrival {
        let r = routes.first { $0.id == routeId } ?? routes[0]
        return Arrival(id: id, routeId: r.id, routeNo: r.routeNo, region: r.region, express: r.express, lowFloor: low,
                       destination: dest, minutesText: min, stopsLeftText: left, ended: min == "운행종료")
    }

    static let arrivalsA: [Arrival] = [
        arrival("a1", routeId: "401", to: "칠곡", "3분", "2정거장 전"),
        arrival("a2", routeId: "ex1", low: false, to: "성서", "7분", "5정거장 전"),
        arrival("a3", routeId: "c2", to: "대구역", "곧 도착", "1정거장 전"),
    ]

    static let home = HomeUiState(
        vehicles: [
            VehiclePos(id: "v1", routeNo: "401", region: .daegu, express: false, lowFloor: true, lat: 35.8660, lng: 128.5950),
            VehiclePos(id: "v2", routeNo: "급행1", region: .daegu, express: true, lowFloor: false, lat: 35.8640, lng: 128.5910),
        ],
        nearbyStops: Array(stops.prefix(2)),
        nearbyArrivals: arrivalsA,
        favoriteArrivals: ["stop-7001": arrivalsA, "stop-gs-12": [arrival("g1", routeId: "gs800", to: "대구", "9분", "4정거장 전")]],
        loading: false)

    static func route(_ id: String) -> RouteUiState {
        let hit = routes.first { $0.id == id } ?? routes[0]
        let stopIds = hit.region == .gyeongsan
            ? ["gs-12", "7005", "7001"]
            : ["7002", "7003", "7004", "7005", "7001", "7006"]
        let routeStops = stopIds.compactMap { stopId in stops.first { $0.id == stopId } }
        let dir0: [RouteStop] = routeStops.enumerated().map { idx, st in
            let here = idx == 2 ? ["v1"] : []
            let next = idx == 4 ? ["v2"] : []
            return RouteStop(
                id: "\(idx)-\(st.id)",
                bsId: st.id,
                seq: idx,
                name: st.name,
                passed: idx < 2,
                vehicleHere: !here.isEmpty,
                vehicleNext: !next.isEmpty,
                vehiclesHere: here,
                vehiclesNext: next
            )
        }
        let vehicles: [VehiclePos] = [
            VehiclePos(id: "v1", routeNo: hit.routeNo, region: hit.region, express: hit.express,
                       lowFloor: true, lat: 35.87, lng: 128.59, plate: "4102",
                       moveDir: "0", seqKind: .at, stopBsId: routeStops.count > 2 ? routeStops[2].id : nil),
            VehiclePos(id: "v2", routeNo: hit.routeNo, region: hit.region, express: hit.express,
                       lowFloor: false, lat: 35.868, lng: 128.594, plate: "7318",
                       moveDir: "0", seqKind: .next, stopBsId: routeStops.count > 4 ? routeStops[4].id : nil),
        ]
        return RouteUiState(
            routeId: hit.id, routeNo: hit.routeNo, region: hit.region, express: hit.express, title: hit.title,
            branches: [Branch(id: "all", routeTCd: nil, label: "전체"), Branch(id: "3", routeTCd: "3", label: "단축")],
            selectedBranch: nil,
            stopsByDir: ["0": dir0],
            stops: dir0,
            vehicles: vehicles,
            followedId: "v1",
            loading: false)
    }

    static func withFollow(_ state: RouteUiState, vehicleId: String?) -> RouteUiState {
        var next = state
        next.followedId = vehicleId
        let followed = state.vehicles.first { $0.id == vehicleId }
        next.stopsByDir = Dictionary(uniqueKeysWithValues: state.stopsByDir.map { dir, list in
            let cut: Int
            if let f = followed, f.moveDir == dir, let bsId = f.stopBsId,
               let idx = list.firstIndex(where: { $0.bsId == bsId }) {
                cut = idx
            } else {
                cut = -1
            }
            let updated = list.enumerated().map { i, st in
                RouteStop(
                    id: st.id, bsId: st.bsId, seq: st.seq, name: st.name,
                    passed: cut >= 0 && i < cut,
                    vehicleHere: st.vehicleHere, vehicleNext: st.vehicleNext,
                    vehiclesHere: st.vehiclesHere, vehiclesNext: st.vehiclesNext
                )
            }
            return (dir, updated)
        })
        let firstDir = next.stopsByDir.keys.sorted().first
        next.stops = firstDir.flatMap { next.stopsByDir[$0] } ?? []
        return next
    }

    static func stop(_ bsId: String) -> StopUiState {
        let s = stops.first { $0.id == bsId } ?? stops[0]
        let arrivals = home.favoriteArrivals["stop-\(s.id)"] ?? arrivalsA
        return StopUiState(bsId: s.id, name: s.name, region: s.region, arrivals: arrivals,
                           lat: s.lat, lng: s.lng, loading: false)
    }
}

/// Mutable favorites list shared by the fake store's intent closure.
final class FavoriteList {
    private(set) var items: [Favorite]
    init(_ items: [Favorite]) { self.items = items }

    /// Returns true when the list changed.
    func apply(_ intent: StoreIntent) -> Bool {
        switch intent {
        case .addFavorite(let f):
            guard !items.contains(where: { $0.id == f.id }) else { return false }
            items.append(f)
        case .removeFavorite(let id):
            items.removeAll { $0.id == id }
        case .moveFavorite(let from, let to):
            guard items.indices.contains(from), items.indices.contains(to) else { return false }
            items.insert(items.remove(at: from), at: to)
        default:
            return false
        }
        return true
    }
}
