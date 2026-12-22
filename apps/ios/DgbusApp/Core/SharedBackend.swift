#if DGBUS_SHARED
import Foundation
import Shared   // Shared.xcframework from apps/shared (Kotlin Multiplatform, SKIE)

/// Adapter over the shared Kotlin module (`Dgbus`): talks to the real server.
/// The shared stores hand out already formatted, region-tagged view data; `SharedMapping`
/// reshapes it into the UI models in `Core/Models.swift`.
@MainActor
final class SharedBackend: DgbusBackend {
    var lastError: String? { SwiftSafeKt.lastSwiftSafeError }

    private let dgbus: Dgbus

    let connection: Store<ConnectionState>
    let auth: Store<AuthState>
    let server: Store<ServerUi>
    let update: Store<AppUpdateUi?>
    let updatesEnabled: Bool
    private var pendingLogin: Shared.PendingLogin?
    let favorites: Store<[Favorite]>
    let theme: Store<ThemePref>
    let layers: Store<MapLayersUi>
    let catalog: Store<[CatalogStopPos]>
    let favSort: Store<FavSortUi>
    let recents: Store<[RecentUi]>
    let notices: Store<NoticeUi?>

    private var routeStores: [String: Shared.RouteStore] = [:]
    private var rideControllers: [String: Shared.RideController] = [:]
    private let homeMotion = SharedMotionProvider(source: .around)
    private var routeMotions: [String: SharedMotionProvider] = [:]

    init() {
        let d = Dgbus(config: DgbusConfig(
                          baseUrl: "https://test.hanggok.net", protocolVersion: 2, liveSocket: true,
                          appBuild: Int32(Self.info("CFBundleVersion")) ?? 0,
                          updateBaseUrl: Self.info("DgbusUpdateBaseURL")),
                      platform: PlatformDeps())
        dgbus = d
        connection = Store(initial: .connecting, updates: Self.stream(d.connection) { SharedMapping.map($0) })
        auth = Store(initial: .notRequired, updates: Self.stream(d.auth.state) { SharedMapping.map($0) })
        let servers = d.servers
        server = Store(
            initial: SharedMapping.map(servers.current.value),
            updates: Self.stream(servers.current) { SharedMapping.map($0) },
            send: { if case .setServer(let s) = $0 { servers.select(server: SharedMapping.unmap(s)) } }
        )
        updatesEnabled = d.updates?.enabled ?? false
        if let updates = d.updates {
            update = Store(
                initial: nil,
                updates: Self.stream(updates.prompt) { $0.map { SharedMapping.map($0) } },
                send: { if case .updateLater = $0 { updates.later() } }
            )
        } else {
            update = Store(initial: nil, updates: AsyncStream { $0.finish() })
        }
        favorites = Store(
            initial: d.favorites.items.value.map { SharedMapping.map($0) },
            updates: Self.stream(d.favorites.items) { $0.map { SharedMapping.map($0) } },
            send: { intent in
                switch intent {
                case .addFavorite(let f):
                    d.favorites.add(f: SharedMapping.unmap(f))
                case .removeFavorite(let id):
                    d.favorites.remove(id: id)
                case .moveFavorite(let from, let to):
                    d.favorites.move(from: Int32(from), to: Int32(to))
                case .moveFavoriteBy(let id, let delta):
                    d.favorites.moveFav(id: id, delta: Int32(delta))
                case .updateFavorite(let id, let alias, let routes):
                    d.favorites.update(id: id, alias: alias, routes: routes)
                case .toggleStopFavorite(let bsId, let name, let lat, let lng):
                    _ = d.favorites.toggleStop(
                        bsId: bsId,
                        name: name,
                        lat: lat.map { KotlinDouble(double: $0) },
                        lng: lng.map { KotlinDouble(double: $0) }
                    )
                case .toggleRouteFavorite(let routeNo, let routeId, let routeTCd, let dir):
                    _ = d.favorites.toggleRoute(routeNo: routeNo, routeId: routeId, routeTCd: routeTCd, dir: dir)
                case .setFavSort(let s):
                    d.favorites.setSort(s: SharedMapping.unmap(s))
                default:
                    break
                }
            }
        )
        favSort = Store(
            initial: SharedMapping.map(d.favorites.sort.value),
            updates: Self.stream(d.favorites.sort) { SharedMapping.map($0) },
            send: { intent in
                if case .setFavSort(let s) = intent {
                    d.favorites.setSort(s: SharedMapping.unmap(s))
                }
            }
        )
        layers = Store(
            initial: SharedMapping.map(d.settings.layers.value),
            updates: Self.stream(d.settings.layers) { SharedMapping.map($0) },
            send: { intent in
                if case .setLayer(let k, let v) = intent {
                    d.settings.setLayer(key: SharedMapping.unmap(k), value: v)
                }
            }
        )
        let cat = d.stopCatalog()
        catalog = Store(
            initial: cat.entries.value.map { SharedMapping.map($0) },
            updates: Self.stream(cat.entries) { $0.map { SharedMapping.map($0) } },
            start: { Task { try? await cat.ensure() } }
        )
        theme = Store(
            initial: SharedMapping.map(d.settings.theme.value),
            updates: Self.stream(d.settings.theme) { SharedMapping.map($0) },
            send: { intent in
                if case .setTheme(let p) = intent {
                    d.settings.setTheme(t: SharedMapping.unmap(p))
                }
            }
        )
        let rec = d.recents()
        recents = Store(
            initial: rec.items.value.map { SharedMapping.map($0) },
            updates: Self.stream(rec.items) { $0.map { SharedMapping.map($0) } },
            send: { intent in
                switch intent {
                case .pushRecent(let item):
                    rec.push(item: SharedMapping.unmap(item))
                case .removeRecent(let item):
                    rec.remove(item: SharedMapping.unmap(item))
                case .clearRecents:
                    rec.clear()
                default:
                    break
                }
            }
        )
        let nc = d.notices()
        let noticeUpdates = AsyncStream<NoticeUi?> { cont in
            let task = Task { @MainActor in
                var toastTimer: Task<Void, Never>?
                defer { toastTimer?.cancel() }
                for await n in nc.current {
                    toastTimer?.cancel()
                    toastTimer = nil
                    if let n, n.kind == .toast {
                        // Shared NoticeCenter uses a 0-clock; auto-expire toasts after 3.8 s here.
                        let key = n.key
                        toastTimer = Task { @MainActor in
                            try? await Task.sleep(nanoseconds: 3_800_000_000)
                            if !Task.isCancelled { nc.clear(key: key) }
                        }
                    }
                    cont.yield(n.map { SharedMapping.map($0) })
                }
                cont.finish()
            }
            cont.onTermination = { _ in task.cancel() }
        }
        notices = Store(
            initial: nc.current.value.map { SharedMapping.map($0) },
            updates: noticeUpdates,
            send: { intent in
                switch intent {
                case .noticeTick: nc.tick()
                case .noticeClear(let key): nc.clear(key: key)
                default: break
                }
            }
        )
    }

    func homeStore() -> Store<HomeUiState> {
        let bridge = HomeBridge(dgbus: dgbus, motion: homeMotion)
        let initial = SharedMapping.map(bridge.home.state.value, extras: bridge.home.extras.value)
        return Store(
            initial: initial,
            updates: bridge.updates,
            start: { bridge.start() },
            stop: { bridge.stop() },
            send: { intent in
                switch intent {
                case .location(let lat, let lng):
                    bridge.home.setMe(lat: lat, lng: lng, accM: nil)
                case .meMoved(let lat, let lng, let acc):
                    bridge.home.setMe(lat: lat, lng: lng, accM: acc.map { KotlinDouble(double: $0) })
                case .meLost:
                    bridge.home.clearMe()
                case .mapMoved(let lat, let lng, let r):
                    bridge.home.onMapMoved(lat: lat, lng: lng, r: r)
                case .backToMe:
                    bridge.home.backToMe()
                case .selectNearStop(let bsId):
                    bridge.home.selectNearStop(bsId: bsId)
                case .refreshCards(let force):
                    bridge.home.refreshCards(force: force)
                default:
                    break
                }
            }
        )
    }

    func routeStore(routeId: String, routeNo: String?) -> Store<RouteUiState> {
        let s = cachedRouteStore(routeId: routeId, routeNo: routeNo)
        let motion = routeMotionProvider(for: routeId)
        let favs = dgbus.favorites

        func resolvedRouteNo(_ st: Shared.RouteUiState) -> String {
            st.routeNo.isEmpty ? (st.vehicles.first?.routeNo ?? st.routeId) : st.routeNo
        }
        func mapState(_ st: Shared.RouteUiState, nowMs: Int64) -> RouteUiState {
            let no = resolvedRouteNo(st)
            return SharedMapping.map(st, isFavorite: favs.isRouteFav(routeNo: no), nowMs: nowMs)
        }

        let initial = mapState(s.state.value, nowMs: SharedMapping.nowMs())
        let box = StateBox(s.state.value)
        let updates = AsyncStream<RouteUiState> { cont in
            let stateTask = Task { @MainActor in
                for await st in s.state {
                    box.value = st
                    let now = SharedMapping.nowMs()
                    var protectedIds: Set<String> = []
                    if let f = st.followedId { protectedIds.insert(f) }
                    if let r = s.rideVehicle.value { protectedIds.insert(r) }
                    motion.ingest(vehicles: st.vehicles, nowMs: now, protectedIds: protectedIds)
                    cont.yield(mapState(st, nowMs: now))
                }
                cont.finish()
            }
            let favTask = Task { @MainActor in
                for await _ in favs.items {
                    cont.yield(mapState(box.value, nowMs: SharedMapping.nowMs()))
                }
            }
            cont.onTermination = { _ in
                stateTask.cancel()
                favTask.cancel()
            }
        }
        return Store(
            initial: initial,
            updates: updates,
            start: { s.start() },
            stop: { s.stop() },
            send: { intent in
                switch intent {
                case .selectBranch(let b):
                    s.selectBranch(routeTCd: b)
                case .setBranch(let id):
                    s.setBranch(routeId: id)
                case .setDir(let dir):
                    s.setDir(dir: dir)
                case .toggleFork(let key):
                    s.toggleFork(key: key)
                case .followVehicle(let id):
                    s.follow(vehicleId: id)
                case .meMoved(let lat, let lng, _):
                    s.updateMe(lat: KotlinDouble(double: lat), lng: KotlinDouble(double: lng))
                case .meLost:
                    s.updateMe(lat: nil, lng: nil)
                default:
                    break
                }
            }
        )
    }

    func stopStore(bsId: String, routeContextId: String?) -> Store<StopUiState> {
        let s = dgbus.stopStore(bsId: bsId)
        if let ctx = routeContextId, let rs = routeStores[ctx] {
            s.setRouteContext(route: rs)
        }
        let favs = dgbus.favorites
        let initial = SharedMapping.map(s.state.value, isFavorite: favs.isStopFav(bsId: s.state.value.bsId))
        let box = StateBox(s.state.value)
        let updates = AsyncStream<StopUiState> { cont in
            let stateTask = Task { @MainActor in
                for await st in s.state {
                    box.value = st
                    cont.yield(SharedMapping.map(st, isFavorite: favs.isStopFav(bsId: st.bsId)))
                }
                cont.finish()
            }
            let favTask = Task { @MainActor in
                for await _ in favs.items {
                    let st = box.value
                    cont.yield(SharedMapping.map(st, isFavorite: favs.isStopFav(bsId: st.bsId)))
                }
            }
            cont.onTermination = { _ in
                stateTask.cancel()
                favTask.cancel()
            }
        }
        return Store(
            initial: initial,
            updates: updates,
            start: { s.start() },
            stop: {
                s.setRouteContext(route: nil)
                s.stop()
            },
            send: { intent in
                switch intent {
                case .refresh:
                    s.refresh()
                case .toggleGroup(let routeNo):
                    s.toggleGroup(routeNo: routeNo)
                default:
                    break
                }
            }
        )
    }

    func rideStore(routeId: String) -> Store<RideUiState> {
        let rs = cachedRouteStore(routeId: routeId, routeNo: nil)
        let rc = cachedRideController(routeId: routeId, routeStore: rs)
        let initial = SharedMapping.map(rc.state.value)
        let updates = AsyncStream<RideUiState> { cont in
            let task = Task { @MainActor in
                var syncedVehicle: String? = rs.rideVehicle.value
                var syncedTarget: String? = nil
                for await st in rc.state {
                    // Keep RouteStore's ride vehicle / target highlight aligned with RideController.
                    if (st.phase == .pick || st.phase == .riding), !st.vehicleId.isEmpty {
                        if syncedVehicle != st.vehicleId {
                            syncedVehicle = st.vehicleId
                            rs.startRide(vehicleId: st.vehicleId)
                        }
                        if syncedTarget != st.targetBsId {
                            syncedTarget = st.targetBsId
                            rs.setRideTarget(bsId: st.targetBsId)
                        }
                    } else if syncedVehicle != nil || syncedTarget != nil {
                        syncedVehicle = nil
                        syncedTarget = nil
                        rs.endRide()
                    }
                    cont.yield(SharedMapping.map(st))
                }
                cont.finish()
            }
            cont.onTermination = { _ in task.cancel() }
        }
        return Store(
            initial: initial,
            updates: updates,
            send: { intent in
                switch intent {
                case .rideFix(let lat, let lng, let acc):
                    rc.onFix(
                        lat: lat,
                        lng: lng,
                        accM: acc.map { KotlinDouble(double: $0) },
                        nowMs: SharedMapping.nowMs()
                    )
                case .rideTick:
                    rc.tick(nowMs: SharedMapping.nowMs())
                case .rideAccept:
                    rc.accept()
                case .rideStart(let vehicleId):
                    rc.start(vehicleId: vehicleId)
                case .rideDismiss:
                    rc.dismiss()
                case .ridePick(let bsId):
                    rc.pick(bsId: bsId)
                case .rideConfirm:
                    rc.confirm()
                case .rideChangeTarget:
                    rc.changeTarget()
                case .rideEnd(let msg):
                    rc.end(msg: msg)
                default:
                    break
                }
            }
        )
    }

    func motionHome() -> MotionProviding {
        homeMotion
    }

    func motionRoute(routeId: String) -> MotionProviding {
        routeMotionProvider(for: routeId)
    }

    func startPosition(gpsLat: Double?, gpsLng: Double?) async -> StartPositionUi? {
        let lat = gpsLat.map { KotlinDouble(double: $0) }
        let lng = gpsLng.map { KotlinDouble(double: $0) }
        guard let pos = try? await dgbus.startPosition(gpsLat: lat, gpsLng: lng) else { return nil }
        return StartPositionUi(lat: pos.lat, lng: pos.lng, source: pos.source)
    }

    func searchStore() -> Store<SearchUiState> {
        let s = dgbus.searchStore()
        return Store(
            initial: SearchUiState(),
            updates: Self.stream(s.state) { SharedMapping.map($0) },
            send: { if case .query(let q) = $0 { s.query(text: q) } }
        )
    }

    func onForeground() { dgbus.onForeground() }
    func onBackground() { dgbus.onBackground() }

    func checkForUpdate() async -> UpdateCheckUi {
        guard let updates = dgbus.updates, let result = try? await updates.checkNow() else { return .failed }
        switch result {
        case .newer: return .newer
        case .upToDate: return .upToDate
        case .failed: return .failed
        case .off: return .off
        }
    }

    func beginLogin() async -> URL? {
        pendingLogin = try? await dgbus.auth.beginLogin()
        return pendingLogin.flatMap { URL(string: $0.url) }
    }

    func awaitLogin() async -> Bool {
        guard let login = pendingLogin else { return false }
        do {
            try await dgbus.auth.awaitLogin(login: login)
            pendingLogin = nil
            return true
        } catch {
            return false
        }
    }

    func logout() async { try? await dgbus.auth.logout() }

    // MARK: caches & helpers

    private static func info(_ key: String) -> String {
        Bundle.main.object(forInfoDictionaryKey: key) as? String ?? ""
    }

    private func cachedRouteStore(routeId: String, routeNo: String?) -> Shared.RouteStore {
        if let existing = routeStores[routeId] { return existing }
        let created = routeNo.map { dgbus.routeStore(routeId: routeId, routeNo: $0) }
            ?? dgbus.routeStore(routeId: routeId)
        routeStores[routeId] = created
        return created
    }

    private func cachedRideController(routeId: String, routeStore: Shared.RouteStore) -> Shared.RideController {
        if let existing = rideControllers[routeId] { return existing }
        let created = dgbus.rideController(routeStore: routeStore)
        rideControllers[routeId] = created
        return created
    }

    private func routeMotionProvider(for routeId: String) -> SharedMotionProvider {
        if let existing = routeMotions[routeId] { return existing }
        let created = SharedMotionProvider(source: .route)
        routeMotions[routeId] = created
        return created
    }

    /// SKIE exposes a `StateFlow` as an `AsyncSequence` of its values.
    static func stream<K: AsyncSequence, T>(
        _ flow: K,
        _ transform: @MainActor @escaping (K.Element) -> T
    ) -> AsyncStream<T> {
        AsyncStream { cont in
            let task = Task { @MainActor in
                do { for try await v in flow { cont.yield(transform(v)) } } catch {}
                cont.finish()
            }
            cont.onTermination = { _ in task.cancel() }
        }
    }
}

@MainActor
private final class StateBox<T> {
    var value: T
    init(_ value: T) { self.value = value }
}

/// Combines `HomeStore.state` + `HomeStore.extras` + `FavoritesStore.items` into one `HomeUiState`
/// and feeds `homeMotion` on every vehicle snapshot.
@MainActor
private final class HomeBridge {
    let home: Shared.HomeStore
    private let dgbus: Dgbus
    private let motion: SharedMotionProvider
    let updates: AsyncStream<HomeUiState>
    private let cont: AsyncStream<HomeUiState>.Continuation
    private var latestState: Shared.HomeUiState
    private var latestExtras: Shared.HomeExtras
    private var stateTask: Task<Void, Never>?
    private var extrasTask: Task<Void, Never>?
    private var favTask: Task<Void, Never>?

    init(dgbus: Dgbus, motion: SharedMotionProvider) {
        self.dgbus = dgbus
        self.motion = motion
        let h = dgbus.homeStore()
        home = h
        latestState = h.state.value
        latestExtras = h.extras.value
        let made = AsyncStream<HomeUiState>.makeStream()
        updates = made.stream
        cont = made.continuation
    }

    func start() {
        home.start()
        stateTask?.cancel()
        stateTask = Task { @MainActor [weak self] in
            guard let flow = self?.home.state else { return }
            for await s in flow {
                guard let self else { return }
                self.latestState = s
                let now = SharedMapping.nowMs()
                self.motion.ingest(vehicles: s.vehicles, nowMs: now)
                self.emit(nowMs: now)
            }
        }
        extrasTask?.cancel()
        extrasTask = Task { @MainActor [weak self] in
            guard let flow = self?.home.extras else { return }
            for await e in flow {
                guard let self else { return }
                self.latestExtras = e
                self.emit(nowMs: SharedMapping.nowMs())
            }
        }
        favTask?.cancel()
        favTask = Task { @MainActor [weak self] in
            guard let flow = self?.dgbus.favorites.items else { return }
            for await _ in flow {
                guard let self else { return }
                self.emit(nowMs: SharedMapping.nowMs())
            }
        }
    }

    func stop() {
        home.stop()
        stateTask?.cancel(); stateTask = nil
        extrasTask?.cancel(); extrasTask = nil
        favTask?.cancel(); favTask = nil
    }

    private func emit(nowMs: Int64) {
        cont.yield(SharedMapping.map(latestState, extras: latestExtras, nowMs: nowMs))
    }
}
#endif
