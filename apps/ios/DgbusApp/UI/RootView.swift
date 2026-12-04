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
    @State private var showLogin = false
    @State private var snap: SheetSnap = .half

    init(env: AppEnvironment) {
        _home = StateObject(wrappedValue: env.backend.homeStore())
        auth = env.backend.auth
        connection = env.backend.connection
        favorites = env.backend.favorites
        layers = env.backend.layers
        catalog = env.backend.catalog
    }

    var body: some View {
        GeometryReader { geo in
            let wide = geo.size.width >= Tokens.twoPaneMinWidth
            ZStack(alignment: .bottomLeading) {
                MapLayer(home: home, model: mapModel, location: location, layers: layers, catalog: catalog,
                         focus: router.mapFocus)
                    .ignoresSafeArea()
                panels(wide: wide, size: geo.size, safe: geo.safeAreaInsets)
                overlayTop
                followChip(wide: wide, size: geo.size)
                overlayNotice(wide: wide)
            }
            .onChange(of: wide, initial: true) { _, v in router.wide = v }
            .onChange(of: layoutKey(wide: wide, size: geo.size), initial: true) { _, _ in
                mapModel.insets = insets(wide: wide, size: geo.size, safe: geo.safeAreaInsets)
            }
            .onChange(of: router.stack) { _, _ in snap = defaultSnap }
        }
        .environmentObject(mapModel)
        .background(Tokens.bg)
        .sheet(isPresented: $router.showSearch) { SearchView() }
        .sheet(isPresented: $router.showSettings) { SettingsView() }
        .fullScreenCover(isPresented: $showLogin) { LoginView() }
        .onChange(of: auth.state, initial: true) { _, _ in showLogin = needsLogin }
        .onChange(of: home.state, initial: true) { _, _ in publishWidget() }
        .onChange(of: favorites.state) { _, _ in publishWidget() }
        .onChange(of: location.denied) { _, d in if d { router.toast("위치 권한이 꺼져 있어요. 설정에서 켜 주세요") } }
        .onAppear {
            home.start()
            catalog.start()
            mapModel.onBusTap = { b in
                if mapModel.route != nil {
                    mapModel.follow?(b.id)
                } else if let id = b.routeId {
                    router.push(.route(id, routeNo: b.routeNo))
                }
            }
            mapModel.onStopTap = { id in router.push(.stop(id)) }
        }
        .onDisappear { home.stop() }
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

    /// Area of the map covered by panels. Wide: the left stack of 380 pt panels. Phone: the bottom sheet.
    private func insets(wide: Bool, size: CGSize, safe: EdgeInsets) -> ViewInsets {
        if wide {
            let n = panelCount
            let width = Double(n) * 380 + Double(max(0, n - 1)) * 12
            return ViewInsets(top: 0, right: 0, bottom: 0, left: Double(safe.leading) + 12 + width + 12)
        }
        let sheet = snap.height(in: size.height)
        return ViewInsets(top: 0, right: 0, bottom: Double(sheet + 8 + safe.bottom), left: 0)
    }

    private var panelCount: Int {
        router.topRoute != nil || router.topStop != nil ? 2 : 1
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

    private var overlayTop: some View {
        VStack {
            HStack(alignment: .top) {
                ConnectionBanner(state: connection.state)
                Spacer()
                GlassGroup(spacing: 8) {
                    VStack(spacing: 8) {
                        MapControlButton(icon: .settings, label: "지도 표시와 설정") { router.showSettings = true }
                        MapControlButton(icon: .locate, label: "내 위치",
                                         tint: location.coordinate == nil ? Tokens.fg : Tokens.accent,
                                         busy: false) { locate() }
                    }
                }
            }
            .padding(.horizontal, 12).padding(.top, 8)
            Spacer()
        }
    }

    /// "다시 따라가기" for the bus the user dragged away from (web `offerRefollow`).
    @ViewBuilder
    private func followChip(wide: Bool, size: CGSize) -> some View {
        if mapModel.followDragged, let id = mapModel.followedId, let b = mapModel.route?.buses.first(where: { $0.id == id }) {
            VStack {
                Spacer()
                Button { mapModel.followDragged = false } label: {
                    Text("다시 따라가기 · \(b.routeNo) \(b.label)")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .padding(.horizontal, 16).frame(minHeight: Tokens.touch)
                        .glassSurface(cornerRadius: Tokens.touch / 2, interactive: true)
                }
                .buttonStyle(.plain)
                .padding(.bottom, wide ? 12 : snap.height(in: size.height) + 24)
            }
            .frame(maxWidth: .infinity)
            .padding(.leading, wide ? CGFloat(mapModel.insets.left) : 0)
        }
    }

    @ViewBuilder
    private func overlayNotice(wide: Bool) -> some View {
        VStack {
            if let n = router.notice {
                NoticePill(text: n)
                    .transition(.opacity)
                    .padding(.top, 8)
            }
            Spacer()
        }
        .frame(maxWidth: .infinity)
        .allowsHitTesting(false)
        .animation(.easeOut(duration: 0.2), value: router.notice)
    }

    private func locate() {
        if let c = location.coordinate {
            router.focusMap(lat: c.latitude, lng: c.longitude, zoom: 16)
        } else if location.denied {
            router.toast("위치 권한이 꺼져 있어요. 설정에서 켜 주세요")
        } else {
            location.request()
            router.toast("현재 위치를 확인하는 중이에요")
        }
    }

    @ViewBuilder
    private func panels(wide: Bool, size: CGSize, safe: EdgeInsets) -> some View {
        if wide {
            HStack(alignment: .bottom, spacing: 12) {
                if let route = router.topRoute, let stopId = router.topStop {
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
            .padding(.top, 12)
            .frame(maxHeight: size.height, alignment: .bottom)
        } else {
            BottomSheet(snap: $snap, snaps: phoneSnaps, container: size.height) { phoneContent }
                .frame(maxWidth: Tokens.phoneMax * 1.4)
                .padding(.horizontal, 8).padding(.bottom, 8)
                .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder
    private var phoneContent: some View {
        switch router.stack.last {
        case .route(let id, let routeNo): RouteView(routeId: id, routeNo: routeNo).id(id)
        case .stop(let id): StopView(bsId: id).id(id)
        case nil: HomePanel(home: home, favorites: favorites)
        }
    }

    private func panel<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        content()
            .frame(maxHeight: .infinity, alignment: .top)
            .contentPanel()
    }
}
