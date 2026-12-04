#if DGBUS_SHARED
import Foundation
import Shared   // Shared.xcframework from apps/shared (Kotlin Multiplatform, SKIE)

/// Adapter over the shared Kotlin module (`Dgbus`): talks to the real server.
/// The shared stores hand out already formatted, region-tagged view data; this file only
/// reshapes it into the UI models in Core/Models.swift.
@MainActor
final class SharedBackend: DgbusBackend {
    private let dgbus: Dgbus

    let connection: Store<ConnectionState>
    let auth: Store<AuthState>
    let favorites: Store<[Favorite]>
    let theme: Store<ThemePref>
    let layers: Store<MapLayersUi>
    let catalog: Store<[CatalogStopPos]>

    init() {
        let d = Dgbus(config: DgbusConfig(baseUrl: "https://test.hanggok.net", protocolVersion: 2),
                      platform: PlatformDeps())
        dgbus = d
        connection = Store(initial: .connecting, updates: Self.stream(d.connection) { Self.map($0) })
        auth = Store(initial: .notRequired, updates: Self.stream(d.auth.state) { Self.map($0) })
        favorites = Store(initial: d.favorites.items.value.map { Self.map($0) },
                          updates: Self.stream(d.favorites.items) { $0.map { Self.map($0) } },
                          send: { intent in
            switch intent {
            case .addFavorite(let f): d.favorites.add(f: Self.unmap(f))
            case .removeFavorite(let id): d.favorites.remove(id: id)
            case .moveFavorite(let from, let to): d.favorites.move(from: Int32(from), to: Int32(to))
            default: break
            }
        })
        layers = Store(initial: Self.map(d.settings.layers.value),
                       updates: Self.stream(d.settings.layers) { Self.map($0) },
                       send: { intent in
            if case .setLayer(let k, let v) = intent { d.settings.setLayer(key: Self.unmap(k), value: v) }
        })
        let cat = d.stopCatalog()
        catalog = Store(initial: cat.entries.value.map { Self.map($0) },
                        updates: Self.stream(cat.entries) { $0.map { Self.map($0) } },
                        start: { Task { try? await cat.ensure() } })
        theme = Store(initial: Self.map(d.settings.theme.value),
                      updates: Self.stream(d.settings.theme) { Self.map($0) },
                      send: { intent in
            if case .setTheme(let p) = intent { d.settings.setTheme(t: Self.unmap(p)) }
        })
    }

    func homeStore() -> Store<HomeUiState> {
        let bridge = HomeBridge(dgbus: dgbus)
        return Store(initial: HomeUiState(), updates: bridge.updates,
                     start: { bridge.start() }, stop: { bridge.stop() },
                     send: { intent in
            switch intent {
            case .location(let lat, let lng): bridge.home.onLocation(lat: lat, lng: lng)
            case .mapMoved(let lat, let lng, let r): bridge.home.onMapMoved(lat: lat, lng: lng, r: r)
            default: break
            }
        })
    }

    func routeStore(routeId: String, routeNo: String?) -> Store<RouteUiState> {
        let s = routeNo.map { dgbus.routeStore(routeId: routeId, routeNo: $0) } ?? dgbus.routeStore(routeId: routeId)
        return Store(initial: Self.map(s.state.value), updates: Self.stream(s.state) { Self.map($0) },
                     start: { s.start() }, stop: { s.stop() },
                     send: { intent in
            switch intent {
            case .selectBranch(let b): s.selectBranch(routeTCd: b)
            case .followVehicle(let id): s.follow(vehicleId: id)
            default: break
            }
        })
    }

    func stopStore(bsId: String) -> Store<StopUiState> {
        let s = dgbus.stopStore(bsId: bsId)
        return Store(initial: Self.map(s.state.value), updates: Self.stream(s.state) { Self.map($0) },
                     start: { s.start() }, stop: { s.stop() })
    }

    func searchStore() -> Store<SearchUiState> {
        let s = dgbus.searchStore()
        return Store(initial: SearchUiState(), updates: Self.stream(s.state) { Self.map($0) },
                     send: { if case .query(let q) = $0 { s.query(text: q) } })
    }

    func onForeground() { dgbus.onForeground() }
    func onBackground() { dgbus.onBackground() }

    func loginUrl() -> URL? { URL(string: dgbus.auth.loginUrl()) }

    func completeLogin(callbackUrl: String) async -> Bool {
        do {
            try await dgbus.auth.completeLogin(callbackUrl: callbackUrl)
            return true
        } catch {
            return false
        }
    }

    func logout() async { try? await dgbus.auth.logout() }

    // MARK: bridging helpers

    /// SKIE exposes a `StateFlow` as an `AsyncSequence` of its values.
    static func stream<K: AsyncSequence, T>(_ flow: K, _ transform: @escaping (K.Element) -> T) -> AsyncStream<T> {
        AsyncStream { cont in
            let task = Task {
                do { for try await v in flow { cont.yield(transform(v)) } } catch {}
                cont.finish()
            }
            cont.onTermination = { _ in task.cancel() }
        }
    }

    static func map(_ s: Shared.ConnectionState) -> ConnectionState {
        switch onEnum(of: s) {
        case .connecting: return .connecting
        case .live: return .live
        case .polling: return .polling
        case .offline: return .offline
        case .updateRequired: return .updateRequired
        }
    }

    static func map(_ s: Shared.AuthState) -> AuthState {
        switch onEnum(of: s) {
        case .notRequired: return .notRequired
        case .needsLogin: return .needsLogin
        case .authenticated(let a): return .authenticated(expiresAt: a.expiresAt?.int64Value)
        case .expired: return .expired
        }
    }

    static func map(_ s: Shared.ThemePref) -> ThemePref {
        switch s {
        case .system: return .system
        case .light: return .light
        case .dark: return .dark
        }
    }

    static func unmap(_ p: ThemePref) -> Shared.ThemePref {
        switch p {
        case .system: return .system
        case .light: return .light
        case .dark: return .dark
        }
    }

    static func map(_ c: Shared.CatalogStopUi) -> CatalogStopPos {
        CatalogStopPos(id: c.bsId, name: c.name, lat: c.lat, lng: c.lng)
    }

    static func map(_ l: Shared.MapLayers) -> MapLayersUi {
        var u = MapLayersUi()
        u[.stops] = l.stops; u[.names] = l.names; u[.nearby] = l.nearby; u[.followMe] = l.followMe
        u[.tail] = l.tail; u[.strip] = l.strip; u[.detect] = l.detect; u[.rideAlert] = l.rideAlert
        u[.cluster] = l.cluster; u[.stopHi] = l.stopHi; u[.expressHi] = l.expressHi
        u[.approachSort] = l.approachSort; u[.vehType] = l.vehType; u[.showVno] = l.showVno
        u[.showSpeed] = l.showSpeed; u[.showNextBus] = l.showNextBus; u[.showNextStop] = l.showNextStop
        u[.showStopNo] = l.showStopNo; u[.showLiveTime] = l.showLiveTime; u[.showAway] = l.showAway
        return u
    }

    static func unmap(_ k: LayerKeyUi) -> Shared.LayerKey {
        switch k {
        case .stops: return .stops
        case .names: return .names
        case .nearby: return .nearby
        case .followMe: return .followMe
        case .tail: return .tail
        case .strip: return .strip
        case .detect: return .detect
        case .rideAlert: return .rideAlert
        case .cluster: return .cluster
        case .stopHi: return .stopHi
        case .expressHi: return .expressHi
        case .approachSort: return .approachSort
        case .vehType: return .vehType
        case .showVno: return .showVno
        case .showSpeed: return .showSpeed
        case .showNextBus: return .showNextBus
        case .showNextStop: return .showNextStop
        case .showStopNo: return .showStopNo
        case .showLiveTime: return .showLiveTime
        case .showAway: return .showAway
        }
    }

    static func map(_ r: Shared.Region) -> Region {
        switch r {
        case .daegu: return .daegu
        case .gyeongsan: return .gyeongsan
        case .yeongcheon: return .yeongcheon
        case .unknown: return .unknown
        }
    }

    static func unmap(_ r: Region) -> Shared.Region {
        switch r {
        case .daegu: return .daegu
        case .gyeongsan: return .gyeongsan
        case .yeongcheon: return .yeongcheon
        case .unknown: return .unknown
        }
    }

    static func map(_ f: Shared.Favorite) -> Favorite {
        Favorite(id: f.id, kind: f.kind == .route ? .route : .stop, name: f.title,
                 region: map(f.region), routeNo: f.subtitle)
    }

    static func unmap(_ f: Favorite) -> Shared.Favorite {
        Shared.Favorite(id: f.id, kind: f.kind == .route ? .route : .stop, title: f.name,
                        subtitle: f.routeNo, region: unmap(f.region), bsId: nil, alias: "", routes: [],
                        lat: nil, lng: nil, routeNo: nil, routeTCd: nil, dir: nil)
    }

    static func map(_ a: Shared.ArrivalUi, bsId: String, index: Int) -> Arrival {
        // An estimate from the stop position is never shown as an official arrival time.
        let eta = (a.estimated && a.minutes != nil) ? "약 " + a.etaText : a.etaText
        return Arrival(id: "\(bsId)-\(a.routeId ?? a.routeLabel)-\(index)",
                       routeId: a.routeId ?? a.routeLabel, routeNo: a.routeLabel, region: map(a.region),
                       express: a.express, lowFloor: a.lowFloor?.boolValue ?? false,
                       destination: a.direction ?? "", minutesText: eta,
                       stopsLeftText: a.stopsLeftText, ended: a.serviceEnded)
    }

    static func map(_ k: Shared.SeqKind?) -> SeqKind? {
        guard let k else { return nil }
        switch k {
        case .at: return .at
        case .next: return .next
        }
    }

    static func map(_ n: Shared.NearbyStopUi) -> StopSummary {
        StopSummary(id: n.bsId, name: n.name, region: .unknown, lat: n.lat, lng: n.lng, distanceText: n.distText)
    }

    static func map(_ v: Shared.VehicleUi) -> VehiclePos {
        VehiclePos(
            id: v.id,
            routeNo: v.routeNo,
            region: map(v.region),
            express: v.express,
            lowFloor: v.lowFloor?.boolValue ?? false,
            lat: v.lat?.doubleValue,
            lng: v.lng?.doubleValue,
            plate: v.plate,
            moveDir: v.moveDir,
            seqKind: map(v.seqKind),
            stopBsId: v.stopBsId,
            heading: v.heading?.doubleValue,
            gpsTm: v.gpsTm,
            routeId: v.routeId,
            stopLevel: v.basis == .stopLevel
        )
    }

    /// Nearby bus as a list row: distance instead of an arrival time.
    static func nearbyRow(_ v: Shared.VehicleUi) -> Arrival {
        let text: String
        if let d = v.distM?.intValue {
            text = d >= 1000 ? String(format: "%.1fkm", Double(d) / 1000) : "\(d)m"
        } else {
            text = "—"
        }
        return Arrival(id: "near-" + v.id, routeId: v.routeId ?? v.routeNo, routeNo: v.routeNo,
                       region: map(v.region), express: v.express, lowFloor: v.lowFloor?.boolValue ?? false,
                       destination: v.dirLabel ?? "", minutesText: text,
                       stopsLeftText: v.approaching?.boolValue == true ? "접근 중" : "", ended: false)
    }

    static func map(_ s: Shared.RouteUiState) -> RouteUiState {
        let routeNo = s.routeNo.isEmpty ? (s.vehicles.first?.routeNo ?? s.routeId) : s.routeNo
        let branches: [Branch] = s.branches.count >= 2
            ? [Branch(id: "all", routeTCd: nil, label: "전체")] + s.branches.map { b in
                let fallback = routeNo.isEmpty ? b.routeId : routeNo
                return Branch(id: b.routeId, routeTCd: b.routeTCd,
                              label: b.label.isEmpty ? fallback : b.label,
                              express: b.express)
            }
            : []
        let stopsByDir: [String: [RouteStop]] = s.stops.mapValues { list in
            list.map { st in
                let seq = Int(st.seq)
                return RouteStop(
                    id: "\(seq)-\(st.bsId ?? "")",
                    bsId: st.bsId,
                    seq: seq,
                    name: st.name,
                    passed: st.passed,
                    vehicleHere: st.vehicleHere,
                    vehicleNext: st.vehicleNext,
                    vehiclesHere: st.hereIds,
                    vehiclesNext: st.nextIds,
                    lat: st.lat,
                    lng: st.lng
                )
            }
        }
        let firstDir = stopsByDir.keys.sorted().first
        let stops = firstDir.flatMap { stopsByDir[$0] } ?? []
        return RouteUiState(
            routeId: s.routeId,
            routeNo: routeNo,
            region: map(s.region),
            express: s.express,
            title: "",
            branches: branches,
            selectedBranch: s.routeTCd,
            stopsByDir: stopsByDir,
            stops: stops,
            vehicles: s.vehicles.map { map($0) },
            followedId: s.followedId,
            loading: s.mode == .starting,
            lines: s.lines.mapValues { parts in parts.map { part in part.map { MapPoint(lat: $0.lat, lng: $0.lng) } } },
            subtitle: s.subtitle,
            statusText: s.statusText,
            statusStale: s.statusStale
        )
    }

    static func map(_ s: Shared.StopUiState) -> StopUiState {
        StopUiState(
            bsId: s.bsId,
            name: s.name ?? "",
            region: s.arrivals.first.map { map($0.region) } ?? .unknown,
            arrivals: s.arrivals.enumerated().map { map($1, bsId: s.bsId, index: $0) },
            lat: s.lat?.doubleValue,
            lng: s.lng?.doubleValue,
            loading: !s.loaded
        )
    }

    static func map(_ s: Shared.SearchUiState) -> SearchUiState {
        SearchUiState(
            query: s.query,
            routes: s.routes.map {
                RouteHit(id: $0.id, routeNo: $0.title, region: map($0.region), express: $0.express,
                         title: $0.subtitle ?? $0.title)
            },
            stops: s.stops.map {
                StopSummary(id: $0.id, name: $0.title, region: map($0.region),
                            lat: $0.lat?.doubleValue, lng: $0.lng?.doubleValue,
                            distanceText: $0.subtitle ?? "")
            }
        )
    }
}

/// Home screen = the shared nearby/area vehicles + one `StopStore` per favorite stop
/// (the shared `HomeStore` has no arrivals of its own).
@MainActor
private final class HomeBridge {
    let home: Shared.HomeStore
    private let dgbus: Dgbus
    let updates: AsyncStream<HomeUiState>
    private let cont: AsyncStream<HomeUiState>.Continuation
    private var current = HomeUiState()
    private var homeTask: Task<Void, Never>?
    private var favTask: Task<Void, Never>?
    private var stopStores: [String: Shared.StopStore] = [:]   // favorite id -> store
    private var stopTasks: [String: Task<Void, Never>] = [:]

    init(dgbus: Dgbus) {
        self.dgbus = dgbus
        home = dgbus.homeStore()
        let made = AsyncStream<HomeUiState>.makeStream()
        updates = made.stream
        cont = made.continuation
    }

    func start() {
        home.start()
        homeTask?.cancel()
        homeTask = Task { [weak self] in
            guard let flow = self?.home.state else { return }
            for await s in flow {
                guard let self else { return }
                self.current.vehicles = s.vehicles.map { SharedBackend.map($0) }
                self.current.nearbyStops = s.nearbyStops.map { SharedBackend.map($0) }
                self.current.nearbyArrivals = s.vehicles.map { SharedBackend.nearbyRow($0) }
                self.current.loading = s.mode == .starting
                self.current.zoomed = s.zoom
                self.cont.yield(self.current)
            }
        }
        favTask?.cancel()
        favTask = Task { [weak self] in
            guard let flow = self?.dgbus.favorites.items else { return }
            for await items in flow {
                guard let self else { return }
                self.reconcile(items)
            }
        }
    }

    func stop() {
        home.stop()
        homeTask?.cancel(); homeTask = nil
        favTask?.cancel(); favTask = nil
        for (id, s) in stopStores { s.stop(); stopTasks[id]?.cancel() }
        stopStores = [:]; stopTasks = [:]
    }

    /// Starts a stop store for every favorite stop and stops those that are gone.
    private func reconcile(_ items: [Shared.Favorite]) {
        let wanted = items.filter { $0.kind == .stop }
        let ids = Set(wanted.map { $0.id })
        for id in stopStores.keys where !ids.contains(id) {
            stopStores[id]?.stop(); stopTasks[id]?.cancel()
            stopStores[id] = nil; stopTasks[id] = nil
            current.favoriteArrivals[id] = nil
        }
        for f in wanted where stopStores[f.id] == nil {
            let bsId = f.id.hasPrefix("stop-") ? String(f.id.dropFirst("stop-".count)) : f.id
            let s = dgbus.stopStore(bsId: bsId)
            stopStores[f.id] = s
            let favId = f.id
            stopTasks[favId] = Task { [weak self] in
                for await st in s.state {
                    guard let self else { return }
                    self.current.favoriteArrivals[favId] =
                        st.arrivals.enumerated().map { SharedBackend.map($1, bsId: bsId, index: $0) }
                    self.cont.yield(self.current)
                }
            }
            s.start()
        }
        cont.yield(current)
    }
}
#endif
