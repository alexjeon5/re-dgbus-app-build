import SwiftUI

struct StopView: View {
    let bsId: String

    var body: some View {
        StoreLoader(make: { $0.stopStore(bsId: bsId) }) { StopContent(store: $0) }
    }
}

private struct StopContent: View {
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var favorites: Store<[Favorite]>
    @ObservedObject var store: Store<StopUiState>

    private var favId: String { "stop-" + store.state.bsId }
    private var isFavorite: Bool { favorites.state.contains { $0.id == favId } }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                if router.wide || !router.stack.isEmpty {
                    IconButton(systemName: router.wide ? "xmark" : "chevron.left",
                               label: router.wide ? "닫기" : "뒤로") { router.closeStop() }
                }
                Circle().fill(Tokens.region(store.state.region)).frame(width: 10, height: 10)
                Text(store.state.name).font(.system(size: 17, weight: .semibold)).lineLimit(1)
                Spacer()
                IconButton(systemName: isFavorite ? "star.fill" : "star", label: "즐겨찾기") {
                    if isFavorite {
                        favorites.send(.removeFavorite(favId))
                    } else {
                        favorites.send(.addFavorite(Favorite(id: favId, kind: .stop, name: store.state.name,
                                                             region: store.state.region, routeNo: nil)))
                    }
                }
            }
            .padding(12)
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(store.state.arrivals) { a in
                        ArrivalRow(arrival: a).padding(.horizontal, 16)
                            .onTapGesture { router.push(.route(a.routeId)) }
                            .contextMenu {
                                Button("접근 알림", systemImage: "bell") {
                                    WidgetSync.trackApproach(a, stopId: store.state.bsId, stopName: store.state.name)
                                }
                            }
                    }
                }
            }
        }
        .onChange(of: store.state.arrivals) { _, new in
            WidgetSync.refreshApproaches(new, stopId: store.state.bsId)
        }
    }
}
