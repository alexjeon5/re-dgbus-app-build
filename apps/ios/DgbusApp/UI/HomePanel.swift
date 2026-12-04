import SwiftUI

/// Home panel (mockup Main/PadHome): search pill, 즐겨찾기 | 내 주변 segments, favourite stop cards or the
/// nearby stops and buses around the map.
struct HomePanel: View {
    @ObservedObject var home: Store<HomeUiState>
    @EnvironmentObject private var router: Router
    @ObservedObject var favorites: Store<[Favorite]>
    @State private var tab: Tab?

    enum Tab: Hashable { case favorites, around }

    private var current: Tab {
        if let tab { return tab }
        return favorites.state.isEmpty ? .around : .favorites
    }

    var body: some View {
        VStack(spacing: 0) {
            searchPill.padding(.horizontal, 14)
            SegmentBar(items: [.init(id: Tab.favorites, title: "즐겨찾기"), .init(id: Tab.around, title: "내 주변")],
                       selection: current) { tab = $0 }
                .padding(.horizontal, 14).padding(.top, 10)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if current == .favorites { favoritesList } else { aroundList }
                }
                .padding(.horizontal, 14).padding(.bottom, 16)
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
            .padding(.horizontal, 14).frame(height: Tokens.touch)
            .background(Tokens.bg2, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("노선 또는 정류장 검색")
    }

    // MARK: favourites

    @ViewBuilder
    private var favoritesList: some View {
        if favorites.state.isEmpty {
            StateLine(text: "즐겨찾는 정류장이나 노선이 없어요")
        }
        ForEach(favorites.state) { fav in
            switch fav.kind {
            case .stop:
                stopFavoriteHeader(fav)
                let rows = home.state.favoriteArrivals[fav.id] ?? []
                ForEach(Array(rows.enumerated()), id: \.element.id) { i, a in
                    RowDivider()
                    ArrivalRow(arrival: a, first: i == 0)
                        .onTapGesture { router.push(.route(a.routeId, routeNo: a.routeNo)) }
                }
            case .route:
                routeFavoriteRow(fav)
            }
        }
    }

    private func stopFavoriteHeader(_ fav: Favorite) -> some View {
        let bsId = fav.id.hasPrefix("stop-") ? String(fav.id.dropFirst("stop-".count)) : fav.id
        return Button { router.push(.stop(bsId)) } label: {
            HStack(spacing: 8) {
                Text(fav.name).font(.system(size: 15, weight: .bold)).lineLimit(1)
                Spacer()
                DgIconView(icon: .chevronRight, size: 16).foregroundStyle(Tokens.muted)
            }
            .frame(minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.top, 8)
    }

    private func routeFavoriteRow(_ fav: Favorite) -> some View {
        let routeId = fav.id.hasPrefix("route-") ? String(fav.id.dropFirst("route-".count)) : fav.id
        return Button { router.push(.route(routeId, routeNo: fav.routeNo)) } label: {
            HStack(spacing: 10) {
                RouteSign(no: fav.routeNo ?? fav.name, region: fav.region)
                if fav.routeNo != nil, fav.name != fav.routeNo {
                    Text(fav.name).font(.system(size: 15, weight: .medium)).lineLimit(1)
                }
                Spacer()
                DgIconView(icon: .chevronRight, size: 16).foregroundStyle(Tokens.muted)
            }
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // MARK: around

    @ViewBuilder
    private var aroundList: some View {
        ForEach(home.state.nearbyStops) { stop in
            Button {
                if let lat = stop.lat, let lng = stop.lng { router.focusMap(lat: lat, lng: lng, zoom: 17) }
                router.push(.stop(stop.id))
            } label: {
                HStack(spacing: 8) {
                    Text(stop.name).font(.system(size: 15, weight: .bold)).lineLimit(1)
                    Spacer()
                    Text(stop.distanceText).font(.system(size: 13)).foregroundStyle(Tokens.muted)
                    DgIconView(icon: .chevronRight, size: 16).foregroundStyle(Tokens.muted)
                }
                .frame(minHeight: Tokens.touch)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }

        if home.state.zoomed {
            StateLine(text: "주변 버스는 지도 확대 후 표시")
        } else if home.state.loading && home.state.nearbyArrivals.isEmpty {
            StateLine(text: "주변 버스를 찾는 중", loading: true)
        } else if home.state.nearbyArrivals.isEmpty {
            StateLine(text: "운행 버스 없음")
        }

        if !home.state.nearbyStops.isEmpty && !home.state.nearbyArrivals.isEmpty { RowDivider() }
        ForEach(Array(home.state.nearbyArrivals.enumerated()), id: \.element.id) { i, a in
            if i > 0 { RowDivider() }
            ArrivalRow(arrival: a, first: false)
                .onTapGesture { router.push(.route(a.routeId, routeNo: a.routeNo)) }
        }
    }
}
