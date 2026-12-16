import SwiftUI

/// Home panel (mockup Main/PadHome): search pill, 즐겨찾기 | 내 주변 segments, favourite stop cards or the
/// nearby stops and buses around the map.
struct HomePanel: View {
    @ObservedObject var home: Store<HomeUiState>
    @ObservedObject var favorites: Store<[Favorite]>
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var layers: Store<MapLayersUi>
    /// Phone sheet at its smallest snap: the around bus cards replace the tabs.
    var peek = false
    @State private var tab: Tab?

    enum Tab: Hashable { case favorites, around }

    init(home: Store<HomeUiState>, favorites: Store<[Favorite]>, peek: Bool = false) {
        self.peek = peek
        self._home = ObservedObject(wrappedValue: home)
        self._favorites = ObservedObject(wrappedValue: favorites)
    }

    private var current: Tab {
        if let tab { return tab }
        return favorites.state.isEmpty ? .around : .favorites
    }

    var body: some View {
        if peek {
            HomeAroundView(home: home, recents: env.backend.recents, layers: layers, peek: true)
        } else {
            fullBody
        }
    }

    private var fullBody: some View {
        VStack(spacing: 0) {
            searchPill.padding(.horizontal, 14)
            SegmentBar(
                items: [
                    .init(id: Tab.favorites, title: "즐겨찾기"),
                    .init(id: Tab.around, title: "내 주변"),
                ],
                selection: current
            ) { tab = $0 }
                .padding(.horizontal, 14)
                .padding(.top, 10)

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if current == .favorites {
                        HomeFavoritesView(
                            home: home,
                            favorites: favorites,
                            favSort: env.backend.favSort,
                            recents: env.backend.recents
                        )
                    } else {
                        HomeAroundView(
                            home: home,
                            recents: env.backend.recents,
                            layers: layers
                        )
                    }
                }
                .padding(.horizontal, 14)
                .padding(.bottom, 16)
            }
        }
        .foregroundStyle(Tokens.fg)
    }

    private var searchPill: some View {
        Button { router.showSearch = true } label: {
            HStack(spacing: 8) {
                DgIconView(icon: .search, size: 18)
                Text("노선 번호 · 정류장").font(.system(size: 16))
                Spacer()
            }
            .foregroundStyle(Tokens.muted)
            .padding(.horizontal, 14)
            .frame(height: Tokens.touch)
            .background(Tokens.bg2, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.pressable)
        .accessibilityLabel("노선 또는 정류장 검색")
    }
}
