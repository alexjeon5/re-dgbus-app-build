#if DGBUS_SHARED
import Foundation
import Shared   // Shared.xcframework from apps/shared (Kotlin Multiplatform, SKIE)

// Adapter over the shared module. NOT compiled in CI until Shared.xcframework exists.
// TODO(integration): field names of the *UiState classes below follow apps/ARCHITECTURE.md's
// description ("already-formatted, region-tagged view data"); align them with the real
// generated Swift headers when the shared bundle lands.

@MainActor
final class SharedBackend: DgbusBackend {
    private let dgbus: Dgbus

    let connection: Store<ConnectionState>
    let auth: Store<AuthState>
    let favorites: Store<[Favorite]>
    let theme: Store<ThemePref>

    init() {
        let d = Dgbus(config: DgbusConfig(baseUrl: "https://test.hanggok.net", protocolVersion: 2),
                      platform: PlatformDeps())
        dgbus = d
        // SKIE exposes StateFlow as an AsyncSequence of its values.
        connection = Store(initial: .connecting, updates: Self.stream(d.connection) { Self.map($0) })
        auth = Store(initial: .notRequired, updates: Self.stream(d.auth.state) { Self.map($0) })
        favorites = Store(initial: [], updates: Self.stream(d.favorites.items) { $0.map(Self.map) },
                          send: { intent in
            switch intent {
            case .addFavorite(let f): d.favorites.add(f: Self.unmap(f))
            case .removeFavorite(let id): d.favorites.remove(id: id)
            case .moveFavorite(let from, let to): d.favorites.move(from: Int32(from), to: Int32(to))
            default: break
            }
        })
        theme = Store(initial: .system, updates: Self.stream(d.settings.theme) { Self.map($0) },
                      send: { intent in
            if case .setTheme(let p) = intent { d.settings.setTheme(t: Self.unmap(p)) }
        })
    }

    func homeStore() -> Store<HomeUiState> {
        let s = dgbus.homeStore()
        return Store(initial: HomeUiState(), updates: Self.stream(s.state) { Self.map($0) },
                     start: { s.start() }, stop: { s.stop() },
                     send: { intent in
            switch intent {
            case .location(let lat, let lng): s.onLocation(lat: lat, lng: lng)
            case .mapMoved(let lat, let lng, let r): s.onMapMoved(lat: lat, lng: lng, r: r)
            default: break
            }
        })
    }

    func routeStore(routeId: String) -> Store<RouteUiState> {
        let s = dgbus.routeStore(routeId: routeId)
        return Store(initial: RouteUiState(routeId: routeId), updates: Self.stream(s.state) { Self.map($0) },
                     start: { s.start() }, stop: { s.stop() },
                     send: { if case .selectBranch(let b) = $0 { s.selectBranch(routeTCd: b) } })
    }

    func stopStore(bsId: String) -> Store<StopUiState> {
        let s = dgbus.stopStore(bsId: bsId)
        return Store(initial: StopUiState(bsId: bsId), updates: Self.stream(s.state) { Self.map($0) },
                     start: { s.start() }, stop: { s.stop() })
    }

    func searchStore() -> Store<SearchUiState> {
        let s = dgbus.searchStore()
        return Store(initial: SearchUiState(), updates: Self.stream(s.state) { Self.map($0) },
                     send: { if case .query(let q) = $0 { s.query(text: q) } })
    }

    func loginUrl() -> URL? { URL(string: dgbus.auth.loginUrl()) }
    func completeLogin(callbackUrl: String) async -> Bool {
        // TODO(integration): ARCHITECTURE.md should declare completeLogin as @Throws or return Boolean; Kotlin Result is not inspectable from Swift
        do {
            _ = try await dgbus.auth.completeLogin(callbackUrl: callbackUrl)
            return true
        } catch {
            return false
        }
    }
    func logout() async { try? await dgbus.auth.logout() }

    // MARK: bridging helpers

    private static func stream<K: AsyncSequence, T>(_ flow: K, _ transform: @escaping (K.Element) -> T) -> AsyncStream<T> {
        AsyncStream { cont in
            let task = Task {
                do { for try await v in flow { cont.yield(transform(v)) } } catch {}
                cont.finish()
            }
            cont.onTermination = { _ in task.cancel() }
        }
    }

    // TODO(integration): fill in the field-by-field mapping once the Swift headers exist.
    private static func map(_ s: Shared.ConnectionState) -> ConnectionState {
        switch onEnum(of: s) {
        case .connecting: return .connecting
        case .live: return .live
        case .polling: return .polling
        case .offline: return .offline
        case .updateRequired: return .updateRequired
        }
    }
    private static func map(_ s: Shared.AuthState) -> AuthState {
        switch onEnum(of: s) {
        case .notRequired: return .notRequired
        case .needsLogin: return .needsLogin
        case .authenticated(let a): return .authenticated(expiresAt: a.expiresAt?.int64Value)
        case .expired: return .expired
        }
    }
    private static func map(_ s: Shared.ThemePref) -> ThemePref { ThemePref(rawValue: s.name.lowercased()) ?? .system }
    private static func unmap(_ p: ThemePref) -> Shared.ThemePref {
        switch p {
        case .system: return .system
        case .light: return .light
        case .dark: return .dark
        }
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ r: Shared.Region) -> Region {
        Region(rawValue: r.name.lowercased()) ?? .daegu
    }

    private static func unmap(_ r: Region) -> Shared.Region {
        switch r {
        case .daegu: return .daegu
        case .gyeongsan: return .gyeongsan
        case .yeongcheon: return .yeongcheon
        }
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ k: Shared.FavoriteKind) -> Favorite.Kind {
        Favorite.Kind(rawValue: k.name.lowercased()) ?? .stop
    }

    private static func unmap(_ k: Favorite.Kind) -> Shared.FavoriteKind {
        switch k {
        case .stop: return .stop
        case .route: return .route
        }
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ f: Shared.Favorite) -> Favorite {
        Favorite(id: f.id, kind: map(f.kind), name: f.name, region: map(f.region), routeNo: f.routeNo)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func unmap(_ f: Favorite) -> Shared.Favorite {
        Shared.Favorite(id: f.id, kind: unmap(f.kind), name: f.name, region: unmap(f.region), routeNo: f.routeNo)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ a: Shared.Arrival) -> Arrival {
        Arrival(id: a.id, routeId: a.routeId, routeNo: a.routeNo, region: map(a.region),
                express: a.express, lowFloor: a.lowFloor, destination: a.destination,
                minutesText: a.minutesText, stopsLeftText: a.stopsLeftText, ended: a.ended)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ v: Shared.VehiclePos) -> VehiclePos {
        VehiclePos(id: v.id, routeNo: v.routeNo, region: map(v.region),
                   express: v.express, lowFloor: v.lowFloor, lat: v.lat, lng: v.lng)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ s: Shared.StopSummary) -> StopSummary {
        StopSummary(id: s.id, name: s.name, region: map(s.region),
                    lat: s.lat, lng: s.lng, distanceText: s.distanceText)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ b: Shared.Branch) -> Branch {
        Branch(routeTCd: b.routeTCd, label: b.label)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ s: Shared.RouteStop) -> RouteStop {
        RouteStop(id: s.id, seq: Int(s.seq), name: s.name, passed: s.passed, vehicleHere: s.vehicleHere)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ r: Shared.RouteHit) -> RouteHit {
        RouteHit(id: r.id, routeNo: r.routeNo, region: map(r.region), express: r.express, title: r.title)
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ s: Shared.HomeUiState) -> HomeUiState {
        HomeUiState(
            vehicles: s.vehicles.map(Self.map),
            nearbyStops: s.nearbyStops.map(Self.map),
            nearbyArrivals: s.nearbyArrivals.map(Self.map),
            favoriteArrivals: s.favoriteArrivals.mapValues { $0.map(Self.map) },
            loading: s.loading
        )
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ s: Shared.RouteUiState) -> RouteUiState {
        RouteUiState(
            routeId: s.routeId,
            routeNo: s.routeNo,
            region: map(s.region),
            express: s.express,
            title: s.title,
            branches: s.branches.map(Self.map),
            selectedBranch: s.selectedBranch,
            stops: s.stops.map(Self.map),
            vehicles: s.vehicles.map(Self.map),
            loading: s.loading
        )
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ s: Shared.StopUiState) -> StopUiState {
        StopUiState(
            bsId: s.bsId,
            name: s.name,
            region: map(s.region),
            arrivals: s.arrivals.map(Self.map),
            loading: s.loading
        )
    }

    // TODO(integration): verify field names against Shared.xcframework
    private static func map(_ s: Shared.SearchUiState) -> SearchUiState {
        SearchUiState(
            query: s.query,
            routes: s.routes.map(Self.map),
            stops: s.stops.map(Self.map)
        )
    }
}
#endif
