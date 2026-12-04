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
    @EnvironmentObject private var mapModel: MapSceneModel
    @ObservedObject var store: Store<StopUiState>

    private var favId: String { "stop-" + store.state.bsId }
    private var isFavorite: Bool { favorites.state.contains { $0.id == favId } }

    /// First running arrival as the hero block (mockup `.block`); the rest follow in the list.
    private var live: [Arrival] { store.state.arrivals.filter { !$0.ended } }

    var body: some View {
        VStack(spacing: 0) {
            header
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    content
                }
                .padding(.horizontal, 16).padding(.bottom, 16)
            }
        }
        .foregroundStyle(Tokens.fg)
        .onAppear { publish() }
        .onChange(of: store.state.lat) { _, _ in publish() }
        .onChange(of: store.state.name) { _, _ in publish() }
        .onDisappear { if mapModel.stop?.bsId == store.state.bsId { mapModel.stop = nil } }
        .onChange(of: store.state.arrivals) { _, new in
            WidgetSync.refreshApproaches(new, stopId: store.state.bsId)
        }
    }

    private func publish() {
        guard let lat = store.state.lat, let lng = store.state.lng else { return }
        let first = mapModel.stop?.bsId != store.state.bsId
        mapModel.stop = MapPlace(bsId: store.state.bsId, name: store.state.name, lat: lat, lng: lng)
        if first { router.focusMap(lat: lat, lng: lng, zoom: 17) }
    }

    private var header: some View {
        HStack(spacing: 4) {
            IconButton(icon: router.wide ? .close : .back, label: router.wide ? "닫기" : "뒤로 돌아가기") { router.closeStop() }
            VStack(alignment: .leading, spacing: 1) {
                Text(store.state.name).font(.system(size: 18, weight: .bold)).lineLimit(2)
            }
            Spacer(minLength: 4)
            IconButton(icon: .star, label: "즐겨찾기", filled: isFavorite, tint: isFavorite ? Tokens.accent : Tokens.muted) {
                if isFavorite {
                    favorites.send(.removeFavorite(favId))
                } else {
                    favorites.send(.addFavorite(Favorite(id: favId, kind: .stop, name: store.state.name,
                                                         region: store.state.region, routeNo: nil)))
                }
            }
            .accessibilityAddTraits(isFavorite ? .isSelected : [])
            if !router.wide {
                IconButton(icon: .close, label: "닫기") { router.clear() }
            }
        }
        .padding(.horizontal, 8)
        .frame(minHeight: 52)
    }

    @ViewBuilder
    private var content: some View {
        if store.state.loading && store.state.arrivals.isEmpty {
            StateLine(text: "불러오는 중", loading: true)
        } else if store.state.arrivals.isEmpty {
            StateLine(text: "도착 정보 없음")
        } else {
            if let hero = live.first { heroBlock(hero) }
            Text("빠른 순 · \(store.state.arrivals.count)개 노선")
                .font(.system(size: 12, weight: .semibold)).foregroundStyle(Tokens.muted)
                .padding(.top, 14).padding(.bottom, 2)
            ForEach(Array(store.state.arrivals.enumerated()), id: \.element.id) { i, a in
                if i > 0 { RowDivider() }
                ArrivalRow(arrival: a, first: i == 0)
                    .onTapGesture { router.push(.route(a.routeId, routeNo: a.routeNo)) }
                    .contextMenu {
                        Button("접근 알림", systemImage: "bell") {
                            WidgetSync.trackApproach(a, stopId: store.state.bsId, stopName: store.state.name)
                        }
                    }
            }
        }
    }

    private func heroBlock(_ a: Arrival) -> some View {
        HStack(spacing: 12) {
            RouteSign(no: a.routeNo, region: a.region, express: a.express)
            VStack(alignment: .leading, spacing: 1) {
                Text(a.destination).font(.system(size: 15, weight: .medium)).lineLimit(1)
                let caption = [a.stopsLeftText, a.lowFloor ? "저상" : ""].filter { !$0.isEmpty }
                if !caption.isEmpty {
                    Text(caption.joined(separator: " · ")).font(.system(size: 12)).foregroundStyle(Tokens.muted)
                }
            }
            Spacer(minLength: 8)
            Text(a.minutesText).font(.system(size: 26, weight: .bold).monospacedDigit())
                .foregroundStyle(Tokens.accent).lineLimit(1).minimumScaleFactor(0.6)
        }
        .padding(.horizontal, 14).padding(.vertical, 12)
        .background(Tokens.accentSoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .contentShape(Rectangle())
        .onTapGesture { router.push(.route(a.routeId, routeNo: a.routeNo)) }
        .padding(.top, 4)
    }
}
