import SwiftUI

struct HomePanel: View {
    @ObservedObject var home: Store<HomeUiState>
    @EnvironmentObject private var router: Router
    @ObservedObject var favorites: Store<[Favorite]>

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                Capsule().fill(Tokens.line).frame(width: 40, height: 4)
                    .frame(maxWidth: .infinity).padding(.vertical, 8)

                ForEach(favorites.state) { fav in
                    switch fav.kind {
                    case .stop:
                        stopFavoriteHeader(fav)
                        ForEach(home.state.favoriteArrivals[fav.id] ?? []) { a in
                            ArrivalRow(arrival: a).padding(.horizontal, 16)
                                .onTapGesture { router.push(.route(a.routeId)) }
                        }
                    case .route:
                        routeFavoriteRow(fav)
                    }
                }

                ForEach(home.state.nearbyStops) { stop in
                    Button { router.push(.stop(stop.id)) } label: {
                        HStack {
                            Circle().fill(Tokens.region(stop.region)).frame(width: 10, height: 10)
                            Text(stop.name).font(.system(size: 15, weight: .semibold))
                            Spacer()
                            Text(stop.distanceText).font(.system(size: 13)).foregroundStyle(Tokens.muted)
                        }
                        .padding(.horizontal, 16).frame(minHeight: Tokens.touch)
                    }
                    .buttonStyle(.plain)
                }

                if home.state.zoomed {
                    Text("주변 버스는 지도 확대 후 표시")
                        .font(.system(size: 13)).foregroundStyle(Tokens.muted)
                        .frame(maxWidth: .infinity).padding(.vertical, 16)
                }

                ForEach(home.state.nearbyArrivals) { a in
                    ArrivalRow(arrival: a).padding(.horizontal, 16)
                        .onTapGesture { router.push(.route(a.routeId)) }
                }
            }
        }
        .foregroundStyle(Tokens.fg)
    }

    private func stopFavoriteHeader(_ fav: Favorite) -> some View {
        let bsId = fav.id.hasPrefix("stop-") ? String(fav.id.dropFirst("stop-".count)) : fav.id
        return Button { router.push(.stop(bsId)) } label: {
            HStack(spacing: 8) {
                Circle().fill(Tokens.region(fav.region)).frame(width: 10, height: 10)
                Text(fav.name)
                    .font(.system(size: 15, weight: .semibold))
                    .lineLimit(1)
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(Tokens.muted)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func routeFavoriteRow(_ fav: Favorite) -> some View {
        let routeId = fav.id.hasPrefix("route-") ? String(fav.id.dropFirst("route-".count)) : fav.id
        return Button { router.push(.route(routeId)) } label: {
            HStack(spacing: 12) {
                RouteSign(no: fav.routeNo ?? fav.name, region: fav.region)
                if fav.routeNo != nil, fav.name != fav.routeNo {
                    Text(fav.name)
                        .font(.system(size: 15, weight: .semibold))
                        .lineLimit(1)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(Tokens.muted)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
