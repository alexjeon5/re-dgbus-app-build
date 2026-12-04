import SwiftUI

struct RootView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var router: Router
    @StateObject private var home: Store<HomeUiState>
    @ObservedObject private var auth: Store<AuthState>
    @ObservedObject private var connection: Store<ConnectionState>
    @ObservedObject private var favorites: Store<[Favorite]>
    @State private var showLogin = false

    init(env: AppEnvironment) {
        _home = StateObject(wrappedValue: env.backend.homeStore())
        auth = env.backend.auth
        connection = env.backend.connection
        favorites = env.backend.favorites
    }

    var body: some View {
        GeometryReader { geo in
            let wide = geo.size.width >= Tokens.twoPaneMinWidth
            ZStack(alignment: .bottomLeading) {
                MapLayer(home: home, focus: router.mapFocus)
                    .ignoresSafeArea()
                panels(wide: wide, size: geo.size)
                overlayTop
            }
            .onChange(of: wide, initial: true) { _, v in router.wide = v }
        }
        .background(Tokens.bg)
        .sheet(isPresented: $router.showSearch) { SearchView() }
        .sheet(isPresented: $router.showSettings) { SettingsView() }
        .fullScreenCover(isPresented: $showLogin) { LoginView() }
        .onChange(of: auth.state, initial: true) { _, _ in showLogin = needsLogin }
        .onChange(of: home.state, initial: true) { _, _ in publishWidget() }
        .onChange(of: favorites.state) { _, _ in publishWidget() }
        .onAppear { home.start() }
        .onDisappear { home.stop() }
    }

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
            HStack {
                ConnectionBanner(state: connection.state)
                Spacer()
                GlassGroup {
                    HStack(spacing: 8) {
                        IconButton(systemName: "magnifyingglass", label: "검색") { router.showSearch = true }
                        IconButton(systemName: "gearshape", label: "설정") { router.showSettings = true }
                    }
                }
            }
            .padding(.horizontal, 12).padding(.top, 8)
            Spacer()
        }
    }

    @ViewBuilder
    private func panels(wide: Bool, size: CGSize) -> some View {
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
            .padding(.top, 56)
            .frame(maxHeight: size.height, alignment: .bottom)
        } else {
            panel { phoneContent }
                .frame(maxWidth: Tokens.phoneMax * 1.4)
                .frame(maxHeight: size.height * 0.62)
                .padding(.horizontal, 8).padding(.bottom, 4)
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
