import Foundation

/// Sample-data backend so the app builds and runs without `Shared.xcframework`.
@MainActor
final class FakeBackend: DgbusBackend {
    let connection: Store<ConnectionState>
    let auth: Store<AuthState>
    let server: Store<ServerUi>
    let update: Store<AppUpdateUi?>
    let updatesEnabled = true
    private let updateCont: AsyncStream<AppUpdateUi?>.Continuation
    let favorites: Store<[Favorite]>
    let theme: Store<ThemePref>
    let layers: Store<MapLayersUi>
    let catalog: Store<[CatalogStopPos]>
    let favSort: Store<FavSortUi>
    let recents: Store<[RecentUi]>
    let notices: Store<NoticeUi?>

    private let authCont: AsyncStream<AuthState>.Continuation
    private let favSortCont: AsyncStream<FavSortUi>.Continuation
    private let noticeCont: AsyncStream<NoticeUi?>.Continuation
    private var currentNotice: NoticeUi?
    private var toastTimer: Task<Void, Never>?

    private let favList: FavoriteList
    private let homeMotion = FakeMotionProvider(vehicles: FakeData.homeVehicles)
    private var routeMotions: [String: FakeMotionProvider] = [:]
    private var rideStores: [String: Store<RideUiState>] = [:]

    init() {
        let c = AsyncStream<ConnectionState>.makeStream()
        let a = AsyncStream<AuthState>.makeStream()
        let f = AsyncStream<[Favorite]>.makeStream()
        let t = AsyncStream<ThemePref>.makeStream()
        let l = AsyncStream<MapLayersUi>.makeStream()
        let fs = AsyncStream<FavSortUi>.makeStream()
        let rec = AsyncStream<[RecentUi]>.makeStream()
        let n = AsyncStream<NoticeUi?>.makeStream()

        authCont = a.continuation
        favSortCont = fs.continuation
        noticeCont = n.continuation

        connection = Store(initial: .live, updates: c.stream)
        auth = Store(initial: .notRequired, updates: a.stream)
        let sv = AsyncStream<ServerUi>.makeStream()
        server = Store(initial: .test, updates: sv.stream, send: { intent in
            if case .setServer(let s) = intent {
                sv.continuation.yield(s)
                a.continuation.yield(s == .original ? .needsLogin : .notRequired)
            }
        })
        let up = AsyncStream<AppUpdateUi?>.makeStream()
        updateCont = up.continuation
        update = Store(initial: nil, updates: up.stream, send: { intent in
            if case .updateLater = intent { up.continuation.yield(nil) }
        })
        theme = Store(initial: .system, updates: t.stream, send: { intent in
            if case .setTheme(let p) = intent { t.continuation.yield(p) }
        })
        var currentLayers = MapLayersUi()
        layers = Store(initial: currentLayers, updates: l.stream, send: { intent in
            if case .setLayer(let k, let v) = intent {
                currentLayers[k] = v
                l.continuation.yield(currentLayers)
            }
        })
        catalog = Store(initial: FakeData.catalogStops, updates: AsyncStream<[CatalogStopPos]>.makeStream().stream)

        let list = FavoriteList(FakeData.favorites)
        favList = list
        favorites = Store(initial: list.items, updates: f.stream, send: { intent in
            if case .setFavSort(let s) = intent {
                fs.continuation.yield(s)
                return
            }
            if list.apply(intent) { f.continuation.yield(list.items) }
        })
        favSort = Store(initial: .near, updates: fs.stream, send: { intent in
            if case .setFavSort(let s) = intent { fs.continuation.yield(s) }
        })

        var recentItems = FakeData.recents
        recents = Store(initial: recentItems, updates: rec.stream, send: { intent in
            switch intent {
            case .pushRecent(let item):
                recentItems = ([item] + recentItems.filter { $0.id != item.id }).prefix(6).map { $0 }
                rec.continuation.yield(recentItems)
            case .removeRecent(let item):
                recentItems.removeAll { $0.id == item.id }
                rec.continuation.yield(recentItems)
            case .clearRecents:
                recentItems = []
                rec.continuation.yield(recentItems)
            default:
                break
            }
        })

        var clearHandler: ((String) -> Void)?
        notices = Store(initial: nil, updates: n.stream, send: { intent in
            switch intent {
            case .noticeClear(let key):
                clearHandler?(key)
            case .noticeTick:
                break
            default:
                break
            }
        })
        clearHandler = { [weak self] key in
            self?.clearNotice(key: key)
        }
    }

    func homeStore() -> Store<HomeUiState> {
        let s = AsyncStream<HomeUiState>.makeStream()
        let cont = s.continuation
        var current = FakeData.home(favorites: favList.items)
        homeMotion.update(current.vehicles)
        cont.yield(current)
        return Store(initial: current, updates: s.stream, send: { [weak self] intent in
            guard let self else { return }
            switch intent {
            case .location, .meMoved:
                current.aroundSource = .me
                current.title = "내 주변"
                current.paused = false
                current.zoomed = false
                current.mode = .precise
                current.aroundMessage = ""
                cont.yield(current)
            case .meLost:
                current.aroundSource = .map
                current.title = "이 지역"
                current.paused = false
                cont.yield(current)
            case .mapMoved(_, _, let r):
                if r > 2500 {
                    current.zoomed = true
                    current.mode = .zoom
                    current.aroundMessage = "주변 버스는 지도 확대 후 표시"
                } else {
                    current.zoomed = false
                    current.mode = .precise
                    current.clamped = r > 1000
                    current.clampedRadiusKm = r > 1000 ? 1.0 : nil
                    current.aroundMessage = current.clamped ? "가운데 1.0km 안의 버스" : ""
                }
                cont.yield(current)
            case .backToMe:
                current.paused = false
                current.aroundSource = .me
                current.title = "내 주변"
                cont.yield(current)
            case .selectNearStop(let bsId):
                current = FakeData.home(favorites: self.favList.items, selectedNearBsId: bsId)
                cont.yield(current)
            case .refreshCards:
                current.favoriteCards = FakeData.homeCards(from: self.favList.items)
                cont.yield(current)
            default:
                break
            }
        })
    }

    func routeStore(routeId: String, routeNo: String?) -> Store<RouteUiState> {
        let s = AsyncStream<RouteUiState>.makeStream()
        let cont = s.continuation
        var dir = "0"
        var followedId: String? = "v1"
        var forkOpen: Set<String> = []
        var branchAll = true
        var listBranchId: String? = nil
        var selectedBranch: String? = nil
        var showNearPin = true

        func make() -> RouteUiState {
            let isFav = favList.items.contains { $0.kind == .route && ($0.routeId == routeId || $0.routeNo == routeNo) }
            var st = FakeData.route(
                routeId,
                routeNo: routeNo,
                dir: dir,
                followedId: followedId,
                forkOpen: forkOpen,
                branchAll: branchAll,
                listBranchId: listBranchId,
                isFavorite: isFav,
                showNearPin: showNearPin
            )
            st.selectedBranch = selectedBranch
            return st
        }

        let initial = make()
        routeMotionProvider(for: routeId).update(initial.vehicles)
        return Store(initial: initial, updates: s.stream, send: { [weak self] intent in
            guard let self else { return }
            switch intent {
            case .selectBranch(let b):
                selectedBranch = b
            case .setBranch(let id):
                branchAll = (id == nil)
                listBranchId = id
            case .setDir(let d):
                dir = d
            case .toggleFork(let key):
                if forkOpen.contains(key) { forkOpen.remove(key) } else { forkOpen.insert(key) }
            case .followVehicle(let vid):
                followedId = vid
            case .meMoved:
                showNearPin = true
            case .meLost:
                showNearPin = false
            default:
                return
            }
            let next = make()
            self.routeMotionProvider(for: routeId).update(next.vehicles)
            cont.yield(next)
        })
    }

    func stopStore(bsId: String, routeContextId: String?) -> Store<StopUiState> {
        let s = AsyncStream<StopUiState>.makeStream()
        let cont = s.continuation
        var openGroups: Set<String> = []
        var timestamp = "14:20:05 기준"

        func make() -> StopUiState {
            let isFav = favList.items.contains { $0.kind == .stop && ($0.bsId ?? $0.id) == bsId }
            return FakeData.stop(
                bsId,
                routeContextId: routeContextId,
                openGroups: openGroups,
                isFavorite: isFav,
                timestamp: timestamp
            )
        }

        return Store(initial: make(), updates: s.stream, send: { intent in
            switch intent {
            case .toggleGroup(let routeNo):
                if openGroups.contains(routeNo) { openGroups.remove(routeNo) } else { openGroups.insert(routeNo) }
                cont.yield(make())
            case .refresh:
                var refreshing = make()
                refreshing.refreshing = true
                cont.yield(refreshing)
                let formatter = DateFormatter()
                formatter.dateFormat = "HH:mm:ss"
                timestamp = formatter.string(from: Date()) + " 기준"
                cont.yield(make())
            default:
                break
            }
        })
    }

    func rideStore(routeId: String) -> Store<RideUiState> {
        if let existing = rideStores[routeId] { return existing }
        let route = FakeData.route(routeId)
        let s = AsyncStream<RideUiState>.makeStream()
        let cont = s.continuation
        var current = RideUiState(
            phase: .idle,
            vehicleId: "",
            routeNo: route.routeNo,
            recents: [StopRefUi(bsId: "7001", name: "반월당")],
            stops: route.stops,
            nextIndex: 2,
            vehicleLabel: "4102"
        )
        let store = Store(initial: current, updates: s.stream, send: { [weak self] intent in
            guard let self else { return }
            switch intent {
            case .rideFix:
                if current.phase == .idle {
                    current.phase = .prompt
                    current.vehicleId = "v1"
                    current.routeNo = route.routeNo
                    current.vehicleLabel = "4102"
                    current.stops = route.stops
                    current.nextIndex = 2
                    current.nextStopName = route.stops.indices.contains(2) ? route.stops[2].name : nil
                    self.postNotice(NoticeUi(
                        kind: .prompt,
                        key: "ride-prompt",
                        text: "\(route.routeNo) · 4102 에 타셨나요?",
                        sub: "1분째 이 버스와 같이 움직이고 있어요",
                        actions: ["네, 내릴 곳 고르기", "아니요"]
                    ))
                    cont.yield(current)
                }
            case .rideAccept, .rideStart:
                if current.phase == .prompt || current.phase == .idle {
                    current.phase = .pick
                    if case .rideStart(let vid) = intent, !vid.isEmpty {
                        current.vehicleId = vid
                    } else {
                        current.vehicleId = "v1"
                    }
                    current.routeNo = route.routeNo
                    current.vehicleLabel = "4102"
                    current.stops = route.stops
                    current.nextIndex = min(2, max(0, route.stops.count - 1))
                    current.nextStopName = route.stops.indices.contains(current.nextIndex)
                        ? route.stops[current.nextIndex].name : nil
                    current.alerted = false
                    current.vibrate = false
                    self.clearNotice(key: "ride-prompt")
                    cont.yield(current)
                }
            case .rideDismiss:
                guard current.phase == .prompt else { return }
                current.phase = .idle
                current.vehicleId = ""
                self.clearNotice(key: "ride-prompt")
                cont.yield(current)
            case .ridePick(let bsId):
                guard current.phase == .pick,
                      let idx = current.stops.firstIndex(where: { $0.bsId == bsId }),
                      idx >= current.nextIndex else { return }
                current.targetBsId = bsId
                current.targetName = current.stops[idx].name
                current.stopsLeft = idx - current.nextIndex + 1
                cont.yield(current)
            case .rideConfirm:
                guard current.phase == .pick, let id = current.targetBsId, let name = current.targetName else { return }
                current.phase = .riding
                current.alerted = false
                current.vibrate = false
                current.note = "한 정거장 전에 화면 위 알림과 진동으로 알려드려요"
                current.recents = ([StopRefUi(bsId: id, name: name)] + current.recents.filter { $0.bsId != id })
                    .prefix(5).map { $0 }
                self.postNotice(NoticeUi(
                    kind: .toast,
                    key: "toast",
                    text: "탑승 모드 시작 · \(name) 전에 알려드려요",
                    sub: nil,
                    actions: []
                ))
                cont.yield(current)
            case .rideChangeTarget:
                guard current.phase == .riding else { return }
                current.phase = .pick
                current.vibrate = false
                self.clearNotice(key: "ride-alert")
                cont.yield(current)
            case .rideTick:
                guard current.phase == .riding, let left = current.stopsLeft else { return }
                if left <= 1 && !current.alerted {
                    current.alerted = true
                    current.vibrate = true
                    self.postNotice(NoticeUi(
                        kind: .alert,
                        key: "ride-alert",
                        text: "다음 정류장에서 내리세요",
                        sub: "\(current.targetName ?? "") · 약 180m · 진동 ✓",
                        actions: []
                    ))
                    cont.yield(current)
                }
            case .rideEnd(let msg):
                guard current.phase != .idle else { return }
                let savedRecents = current.recents
                current = RideUiState(phase: .idle, routeNo: route.routeNo, recents: savedRecents)
                self.clearNotice(key: "ride-prompt")
                self.clearNotice(key: "ride-alert")
                if let msg, !msg.isEmpty {
                    self.postNotice(NoticeUi(kind: .toast, key: "toast", text: msg, sub: nil, actions: []))
                }
                cont.yield(current)
            default:
                break
            }
        })
        rideStores[routeId] = store
        return store
    }

    func motionHome() -> MotionProviding {
        homeMotion
    }

    func motionRoute(routeId: String) -> MotionProviding {
        routeMotionProvider(for: routeId)
    }

    func startPosition(gpsLat: Double?, gpsLng: Double?) async -> StartPositionUi? {
        if let lat = gpsLat, let lng = gpsLng, lat.isFinite, lng.isFinite, abs(lat) <= 90, abs(lng) <= 180 {
            return StartPositionUi(lat: lat, lng: lng, source: "gps")
        }
        return StartPositionUi(lat: 35.8656, lng: 128.5934, source: "cf")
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
                stops: t.isEmpty ? [] : FakeData.stops.filter { $0.name.contains(t) || ($0.wincId?.contains(t) ?? false) },
                searching: false,
                error: nil
            ))
        })
    }

    func onForeground() {}
    func onBackground() {}

    func checkForUpdate() async -> UpdateCheckUi {
        updateCont.yield(AppUpdateUi(versionName: "0.1.0 (99)", notes: ["서버 전환", "앱 업데이트"], ipaUrl: "", manifestUrl: ""))
        return .newer
    }

    func beginLogin() async -> URL? { URL(string: "https://example.com/") }
    func awaitLogin() async -> Bool { authCont.yield(.authenticated(expiresAt: nil)); return true }
    func logout() async { authCont.yield(.needsLogin) }

    // MARK: helpers

    private func routeMotionProvider(for routeId: String) -> FakeMotionProvider {
        if let existing = routeMotions[routeId] { return existing }
        let created = FakeMotionProvider(vehicles: FakeData.route(routeId).vehicles)
        routeMotions[routeId] = created
        return created
    }

    private func postNotice(_ notice: NoticeUi) {
        toastTimer?.cancel()
        toastTimer = nil
        currentNotice = notice
        noticeCont.yield(notice)
        if notice.kind == .toast {
            let key = notice.key
            toastTimer = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 3_800_000_000)
                if !Task.isCancelled { self?.clearNotice(key: key) }
            }
        }
    }

    private func clearNotice(key: String) {
        guard currentNotice?.key == key else { return }
        toastTimer?.cancel()
        toastTimer = nil
        currentNotice = nil
        noticeCont.yield(nil)
    }
}

/// Static-position motion provider for previews and builds without `Shared.xcframework`.
@MainActor
final class FakeMotionProvider: MotionProviding {
    private var vehicles: [String: VehiclePos] = [:]

    init(vehicles: [VehiclePos] = []) {
        update(vehicles)
    }

    var knownIds: Set<String> { Set(vehicles.keys) }

    func update(_ list: [VehiclePos]) {
        vehicles = Dictionary(uniqueKeysWithValues: list.map { ($0.id, $0) })
    }

    func frame(id: String, nowMs: Int64, metersPerPx: Double) -> MotionFrameUi? {
        guard let v = vehicles[id], let lat = v.lat, let lng = v.lng else { return nil }
        let trail: [MapPoint] = v.chunks.flatMap { $0.points }
        return MotionFrameUi(
            lat: lat,
            lng: lng,
            headingDeg: v.heading ?? 0,
            trail: trail,
            stopLevel: v.stopLevel
        )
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
            if let idx = items.firstIndex(where: { $0.id == f.id }) {
                items[idx] = f
            } else {
                items.append(f)
            }
        case .removeFavorite(let id):
            let before = items.count
            items.removeAll { $0.id == id }
            return items.count != before
        case .moveFavorite(let from, let to):
            guard items.indices.contains(from), items.indices.contains(to),
                  from != to, items[from].kind == items[to].kind else { return false }
            items.insert(items.remove(at: from), at: to)
        case .moveFavoriteBy(let id, let delta):
            guard delta != 0, let i = items.firstIndex(where: { $0.id == id }) else { return false }
            let step = delta < 0 ? -1 : 1
            var j = i + step
            while items.indices.contains(j) && items[j].kind != items[i].kind { j += step }
            guard items.indices.contains(j) else { return false }
            items.swapAt(i, j)
        case .updateFavorite(let id, let alias, let routes):
            guard let i = items.firstIndex(where: { $0.id == id && $0.kind == .stop }) else { return false }
            if let alias { items[i].alias = String(alias.prefix(12)) }
            if let routes {
                var seen: Set<String> = []
                items[i].routes = routes.filter { !$0.isEmpty && seen.insert($0).inserted }
            }
        case .toggleStopFavorite(let bsId, let name, let lat, let lng):
            guard !bsId.isEmpty else { return false }
            if items.contains(where: { $0.kind == .stop && ($0.bsId ?? $0.id) == bsId }) {
                items.removeAll { $0.kind == .stop && ($0.bsId ?? $0.id) == bsId }
            } else {
                items.removeAll { $0.id == bsId }
                items.append(Favorite(
                    id: bsId, kind: .stop, name: name, region: .unknown, routeNo: nil,
                    bsId: bsId, lat: lat, lng: lng
                ))
            }
        case .toggleRouteFavorite(let routeNo, let routeId, let routeTCd, let dir):
            guard !routeNo.isEmpty else { return false }
            if items.contains(where: { $0.kind == .route && $0.routeNo == routeNo }) {
                items.removeAll { $0.kind == .route && $0.routeNo == routeNo }
            } else {
                let id = "route:\(routeNo)"
                items.removeAll { $0.id == id }
                let region: Region = switch routeTCd {
                case "G", "91": .gyeongsan
                case "Y", "93": .yeongcheon
                case "1", "2", "3", "4", "6", "7": .daegu
                default: .unknown
                }
                items.append(Favorite(
                    id: id, kind: .route, name: routeNo, region: region, routeNo: routeNo,
                    routeTCd: routeTCd.isEmpty ? nil : routeTCd,
                    dir: (dir == "0" || dir == "1") ? dir : nil,
                    routeId: routeId.isEmpty ? nil : routeId
                ))
            }
        default:
            return false
        }
        return true
    }
}
