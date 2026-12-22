import SwiftUI

struct RootView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var router: Router
    @StateObject private var home: Store<HomeUiState>
    @StateObject private var mapModel = MapSceneModel()
    @StateObject private var location = LocationModel()
    @ObservedObject private var auth: Store<AuthState>
    @ObservedObject private var connection: Store<ConnectionState>
    @ObservedObject private var favorites: Store<[Favorite]>
    @ObservedObject private var layers: Store<MapLayersUi>
    @ObservedObject private var catalog: Store<[CatalogStopPos]>
    @ObservedObject private var notices: Store<NoticeUi?>
    @ObservedObject private var update: Store<AppUpdateUi?>
    @State private var cover: Cover?
    @State private var snap: SheetSnap = .half
    @State private var liveSheetHeight: CGFloat = 0
    @State private var sheetDragging = false
    @State private var clusterBuses: [MapBus]? = nil
    @State private var startGeoRequested = false
    @State private var startGpsApplied = false

    private enum Cover: String, Identifiable {
        case login, update
        var id: String { rawValue }
    }

    init(env: AppEnvironment) {
        _home = StateObject(wrappedValue: env.backend.homeStore())
        auth = env.backend.auth
        update = env.backend.update
        connection = env.backend.connection
        favorites = env.backend.favorites
        layers = env.backend.layers
        catalog = env.backend.catalog
        notices = env.backend.notices
    }

    private var locationKey: String? {
        guard let c = location.coordinate else { return nil }
        return "\(c.latitude),\(c.longitude)"
    }

    var body: some View {
        GeometryReader { geo in
            // Kit mockup: phone (< 600) bottom sheet; tablet portrait (600..<1000) one 380 pt left panel
            // with screens stacked in it; tablet landscape (>= 1000) two panes.
            let wide = geo.size.width >= Tokens.phoneMax
            let twoPane = geo.size.width >= Tokens.twoPaneMinWidth
            ZStack(alignment: .bottomLeading) {
                MapLayer(home: home, model: mapModel, location: location, layers: layers, catalog: catalog,
                         focus: router.mapFocus)
                    .ignoresSafeArea()
                panels(wide: wide, size: geo.size, safe: geo.safeAreaInsets)
                overlayControls(wide: wide, size: geo.size)
                followChip(wide: wide, size: geo.size)
                overlayNotice(wide: wide)
            }
            .onChange(of: twoPane, initial: true) { _, v in router.wide = v }
            .onChange(of: layoutKey(wide: wide, size: geo.size), initial: true) { _, _ in
                if !sheetDragging {
                    mapModel.insets = insets(wide: wide, size: geo.size, safe: geo.safeAreaInsets)
                }
            }
            .onChange(of: sheetDragging) { _, dragging in
                if !dragging {
                    mapModel.insets = insets(wide: wide, size: geo.size, safe: geo.safeAreaInsets)
                }
            }
            .onChange(of: router.stack) { _, _ in snap = defaultSnap }
        }
        .environmentObject(mapModel)
        .environmentObject(location)
        .background(Tokens.bg)
        .sheet(isPresented: $router.showSearch) { SearchView() }
        .sheet(isPresented: $router.showSettings) { SettingsView() }
        .fullScreenCover(item: $cover) { cover in
            switch cover {
            case .login: LoginView()
            case .update:
                if let new = update.state { UpdateView(update: new) { update.send(.updateLater) } }
            }
        }
        .confirmationDialog(
            "겹친 버스 선택",
            isPresented: Binding(get: { clusterBuses != nil }, set: { if !$0 { clusterBuses = nil } }),
            titleVisibility: .visible
        ) {
            ForEach(clusterBuses ?? []) { bus in
                Button(clusterBusTitle(bus)) {
                    clusterBuses = nil
                    openRouteFollowing(bus)
                }
            }
            Button("닫기", role: .cancel) { clusterBuses = nil }
        }
        .sensoryFeedback(.error, trigger: router.errorTick)
        .onChange(of: auth.state, initial: true) { _, _ in showCover() }
        .onChange(of: update.state) { _, _ in showCover() }
        .onChange(of: home.state, initial: true) { _, _ in publishWidget() }
        .onChange(of: favorites.state) { _, _ in publishWidget() }
        .onChange(of: location.denied) { _, d in if d { router.toast("위치 권한이 꺼져 있어요. 설정에서 켜 주세요", error: true) } }
        .onChange(of: location.errorMessage) { _, msg in if let msg { router.toast(msg, error: true) } }
        .onChange(of: locationKey) { _, _ in handleFirstGpsFix() }
        .onChange(of: mapModel.route == nil) { _, isHome in
            if isHome { mapModel.motion = env.backend.motionHome() }
        }
        .task {
            await applyInitialGeoPosition()
        }
        .task(id: notices.state?.key) {
            guard notices.state != nil else { return }
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if Task.isCancelled { break }
                notices.send(.noticeTick)
            }
        }
        .onAppear {
            home.start()
            catalog.start()
            notices.start()
            if mapModel.route == nil {
                mapModel.motion = env.backend.motionHome()
            }
            mapModel.onBusTap = { b in
                if mapModel.route != nil {
                    mapModel.follow?(b.id)
                } else {
                    openRouteFollowing(b)
                }
            }
            mapModel.onStopTap = { id in
                // Opening a stop from the open route drops the follow (web `focusStop`).
                if mapModel.followedId != nil { mapModel.unfollow?() }
                router.push(.stop(id))
            }
            mapModel.onClusterTap = { buses in clusterBuses = buses }
        }
        .onDisappear {
            home.stop()
            notices.stop()
        }
    }

    /// Login first, then the new version. An open sheet has to go before a cover can show.
    @MainActor
    private func showCover() {
        guard wantedCover != nil, router.showSettings || router.showSearch else {
            cover = wantedCover
            return
        }
        router.showSettings = false
        router.showSearch = false
        Task {
            try? await Task.sleep(nanoseconds: 600_000_000)
            cover = wantedCover
        }
    }

    private var wantedCover: Cover? {
        needsLogin ? .login : (update.state != nil ? .update : nil)
    }

    // MARK: start position (MP1)

    @MainActor
    private func applyInitialGeoPosition() async {
        guard !startGeoRequested else { return }
        startGeoRequested = true
        guard !startGpsApplied, location.coordinate == nil, router.stack.isEmpty else { return }
        if let pos = await env.backend.startPosition(gpsLat: nil, gpsLng: nil),
           !startGpsApplied, !mapModel.userPanned, router.stack.isEmpty {
            let z = pos.source == "gps" ? 15.0 : MapMath.defaultZoom
            router.focusMap(lat: pos.lat, lng: pos.lng, zoom: z)
        }
    }

    @MainActor
    private func handleFirstGpsFix() {
        guard !startGpsApplied, let c = location.coordinate else { return }
        startGpsApplied = true
        Task {
            let pos = await env.backend.startPosition(gpsLat: c.latitude, gpsLng: c.longitude)
            guard !mapModel.userPanned, router.stack.isEmpty else { return }
            let lat = pos?.lat ?? c.latitude
            let lng = pos?.lng ?? c.longitude
            router.focusMap(lat: lat, lng: lng, zoom: 15)
        }
    }

    /// Home bus tap / cluster pick: open its route and follow that bus without changing the zoom (web `goRoute`).
    @MainActor
    private func openRouteFollowing(_ bus: MapBus) {
        guard let id = bus.routeId else { return }
        mapModel.armKeepZoomFollow(bus.id)
        env.backend.routeStore(routeId: id, routeNo: bus.routeNo).send(.followVehicle(bus.id))
        router.push(.route(id, routeNo: bus.routeNo))
    }

    private func clusterBusTitle(_ bus: MapBus) -> String {
        if !bus.label.isEmpty && bus.label != bus.routeNo {
            return "\(bus.routeNo) · \(bus.label)"
        }
        return bus.routeNo
    }

    // MARK: layout / insets

    private var defaultSnap: SheetSnap {
        switch router.stack.last {
        case .route: return .info
        case .stop: return .tall
        case nil: return .half
        }
    }

    private var phoneSnaps: [SheetSnap] {
        switch router.stack.last {
        case .route: return [.peek, .info, .half, .full]
        case .stop: return [.peek, .half, .tall, .full]
        case nil: return [.peek, .half, .full]
        }
    }

    private func layoutKey(wide: Bool, size: CGSize) -> String {
        "\(wide)-\(Int(size.width))x\(Int(size.height))-\(snap)-\(router.stack.count)-\(router.topRoute != nil)-\(router.topStop != nil)"
    }

    /// Area of the map covered by panels. Wide: the left stack of 380 pt panels with 12 pt gaps. Phone: the bottom sheet.
    private func insets(wide: Bool, size: CGSize, safe: EdgeInsets) -> ViewInsets {
        if wide {
            let n = size.width < Tokens.twoPaneMinWidth ? 1 : panelCount
            let width = Double(n) * 380 + Double(max(0, n - 1)) * 12
            return ViewInsets(top: 0, right: 0, bottom: 0, left: Double(safe.leading) + 12 + width + 12)
        }
        let sheet = snap.height(in: size.height)
        return ViewInsets(top: 0, right: 0, bottom: Double(sheet + safe.bottom), left: 0)
    }

    private var panelCount: Int {
        router.topRoute != nil || router.topStop != nil ? 2 : 1
    }

    private func currentSheetBottomSpace(size: CGSize) -> CGFloat {
        liveSheetHeight > 0 ? liveSheetHeight : snap.height(in: size.height)
    }

    // MARK: pieces

    private func publishWidget() {
        WidgetSync.publish(favorites: favorites.state, arrivals: home.state.favoriteArrivals)
    }

    private var needsLogin: Bool {
        switch auth.state {
        case .needsLogin, .expired: return true
        default: return false
        }
    }

    /// Single notice bar priority: shared alert/prompt > shared toast > local toast > shared update/status > zoom-out status.
    private var activeNotice: NoticeUi? {
        if let n = notices.state, n.kind == .alert || n.kind == .prompt {
            return n
        }
        if let n = notices.state, n.kind == .toast {
            return n
        }
        if let local = router.notice, !local.isEmpty {
            return NoticeUi(kind: .toast, key: "local-toast", text: local, sub: nil, actions: [])
        }
        if let n = notices.state {
            return n
        }
        if mapModel.route == nil && mapModel.stop == nil && home.state.zoomed {
            return NoticeUi(kind: .status, key: "home-zoom", text: "주변 버스는 지도 확대 후 표시", sub: nil, actions: [])
        }
        return nil
    }

    @MainActor
    private func handleNoticeAction(_ notice: NoticeUi, action: String) {
        if action == "새로고침" {
            home.send(.refreshCards(force: true))
        }
        notices.send(.noticeClear(notice.key))
    }

    private var mapButtons: some View {
        GlassGroup(spacing: 8) {
            VStack(spacing: 8) {
                MapControlButton(icon: .settings, label: "지도 표시와 설정") { router.showSettings = true }
                MapControlButton(icon: .locate, label: "내 위치",
                                 tint: location.coordinate == nil ? Tokens.fg : Tokens.accent,
                                 busy: location.locating && location.coordinate == nil) { locate() }
                    .accessibilityAddTraits(location.coordinate != nil ? .isSelected : [])
            }
        }
    }

    @ViewBuilder
    private func overlayControls(wide: Bool, size: CGSize) -> some View {
        if wide {
            VStack {
                HStack(alignment: .top) {
                    ConnectionBanner(state: connection.state)
                    Spacer()
                    mapButtons
                }
                .padding(.leading, CGFloat(mapModel.insets.left))
                .padding(.trailing, 12)
                .padding(.top, 20)
                Spacer()
            }
        } else {
            let sheetTop = currentSheetBottomSpace(size: size)
            let roomAboveSheet = size.height - sheetTop
            let showControls = roomAboveSheet >= 112

            ZStack {
                // Connection banner stays near top-left
                VStack {
                    HStack {
                        ConnectionBanner(state: connection.state)
                        Spacer()
                    }
                    .padding(.horizontal, 12)
                    .padding(.top, 8)
                    Spacer()
                }

                // Floating map controls ride 12 pt above the sheet top and never overlap it.
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        mapButtons
                            .opacity(showControls ? 1 : 0)
                            .allowsHitTesting(showControls)
                            .accessibilityHidden(!showControls)
                    }
                    .padding(.trailing, 12)
                    .padding(.bottom, sheetTop + 12)
                }
            }
        }
    }

    /// Chip above the sheet: "다시 따라가기" for the bus the user dragged away from (web `offerRefollow`, 30 s),
    /// or "내 위치 따라가기" after a drag on home with the follow-me setting on.
    @ViewBuilder
    private func followChip(wide: Bool, size: CGSize) -> some View {
        if mapModel.followDragged, mapModel.refollowChip, let id = mapModel.followedId,
           let b = mapModel.route?.buses.first(where: { $0.id == id }) {
            mapChip("다시 따라가기 · \(b.routeNo) \(b.label)", wide: wide, size: size) {
                mapModel.followDragged = false
            }
        } else if mapModel.meTrackPaused, layers.state[.followMe], mapModel.route == nil, mapModel.stop == nil,
                  let c = location.coordinate {
            mapChip("내 위치 따라가기", wide: wide, size: size) {
                mapModel.meTrackPaused = false
                router.focusMap(lat: c.latitude, lng: c.longitude, zoom: MapCamera.followMinZoom)
            }
        }
    }

    @ViewBuilder
    private func mapChip(_ title: String, wide: Bool, size: CGSize, action: @escaping () -> Void) -> some View {
        let sheetTop = currentSheetBottomSpace(size: size)
        let roomAboveSheet = size.height - sheetTop
        if wide || roomAboveSheet >= 64 {
            VStack {
                Spacer()
                Button(action: action) {
                    Text(title)
                        .dgFont(.subhead, weight: .semibold)
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                        .padding(.horizontal, 16).frame(minHeight: Tokens.touch)
                        .glassSurface(cornerRadius: Tokens.touch / 2, interactive: true)
                }
                .buttonStyle(.pressable)
                .padding(.horizontal, wide ? 12 : 68)
                .padding(.bottom, wide ? 12 : sheetTop + 12)
            }
            .frame(maxWidth: .infinity)
            .padding(.leading, wide ? CGFloat(mapModel.insets.left) : 0)
        }
    }

    @ViewBuilder
    private func overlayNotice(wide: Bool) -> some View {
        VStack {
            if let notice = activeNotice {
                NoticeBar(notice: notice) { action in
                    handleNoticeAction(notice, action: action)
                }
                .transition(.opacity)
                .padding(.top, 8)
                .padding(.horizontal, 12)
            }
            Spacer()
        }
        .frame(maxWidth: .infinity)
        .padding(.leading, wide ? CGFloat(mapModel.insets.left) : 0)
        .allowsHitTesting(!(activeNotice?.actions.isEmpty ?? true))
        .animation(.easeOut(duration: 0.2), value: activeNotice)
    }

    @MainActor
    private func locate() {
        if let c = location.coordinate {
            mapModel.meTrackPaused = false
            router.focusMap(lat: c.latitude, lng: c.longitude, zoom: 16)
            home.send(.backToMe)
        } else if location.denied {
            router.toast("위치 권한이 꺼져 있어요. 설정에서 켜 주세요", error: true)
        } else {
            location.request()
            router.toast("현재 위치를 확인하는 중이에요")
        }
    }

    @ViewBuilder
    private func panels(wide: Bool, size: CGSize, safe: EdgeInsets) -> some View {
        if wide {
            HStack(alignment: .bottom, spacing: 12) {
                if size.width < Tokens.twoPaneMinWidth {
                    panel { phoneContent }.frame(width: 380)
                } else if let route = router.topRoute, let stopId = router.topStop {
                    panel { RouteView(routeId: route.id, routeNo: route.routeNo) }.frame(width: 380).id(route.id)
                    panel { StopView(bsId: stopId) }.frame(width: 380).id(stopId)
                } else {
                    panel { HomePanel(home: home, favorites: favorites) }.frame(width: 380)
                    if let route = router.topRoute {
                        panel { RouteView(routeId: route.id, routeNo: route.routeNo) }.frame(width: 380).id(route.id)
                    } else if let stopId = router.topStop {
                        panel { StopView(bsId: stopId) }.frame(width: 380).id(stopId)
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 12)
            .padding(.top, 20)
            .frame(maxHeight: size.height, alignment: .bottom)
        } else {
            BottomSheet(snap: $snap, snaps: phoneSnaps, container: size.height,
                        onHeightChange: { height, dragging in
                            liveSheetHeight = height
                            sheetDragging = dragging
                        }) {
                phoneContent
            }
            .frame(maxWidth: Tokens.phoneMax * 1.4)
            .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder
    private var phoneContent: some View {
        switch router.stack.last {
        case .route(let id, let routeNo): RouteView(routeId: id, routeNo: routeNo).id(id)
        case .stop(let id): StopView(bsId: id).id(id)
        case nil: HomePanel(home: home, favorites: favorites, peek: snap == .peek)
        }
    }

    private func panel<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        content()
            .padding(.top, 10)  // mockup .panel padding-top; the phone sheet gets this room from its grab handle
            .frame(maxHeight: .infinity, alignment: .top)
            .contentPanel()
    }
}
