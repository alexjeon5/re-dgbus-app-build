import SwiftUI

/// Favourites tab of the home panel (web `home.js` / PARITY.md I5, FV1–FV4):
/// stop arrival cards, sort toggle (가까운 순 / 직접 정렬), inline edit mode,
/// favourite route chips, recent searches, and budget warning.
struct HomeFavoritesView: View {
    @ObservedObject var home: Store<HomeUiState>
    @ObservedObject var favorites: Store<[Favorite]>
    @ObservedObject var favSort: Store<FavSortUi>
    @ObservedObject var recents: Store<[RecentUi]>
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var env: AppEnvironment
    @State private var editing = false

    private var stopFavorites: [Favorite] {
        favorites.state.filter { $0.kind == .stop }
    }

    private var routeFavorites: [Favorite] {
        favorites.state.filter { $0.kind == .route }
    }

    private var resolvedCards: [StopCard] {
        let stopIds = Set(stopFavorites.map(\.id))
        var cards = home.state.favoriteCards.filter { stopIds.contains($0.favoriteId) }
        let presentIds = Set(cards.map(\.favoriteId))
        for fav in stopFavorites where !presentIds.contains(fav.id) {
            let bsId = HomeHelpers.stopBsId(for: fav)
            let title = fav.alias.isEmpty ? fav.name : fav.alias
            let subtitle = fav.routes.isEmpty ? "전체 노선" : fav.routes.joined(separator: " · ")
            cards.append(StopCard(
                favoriteId: fav.id,
                bsId: bsId,
                title: title,
                subtitle: subtitle,
                arrivals: home.state.favoriteArrivals[fav.id] ?? [],
                loading: false,
                error: nil
            ))
        }
        return cards
    }

    private var isRefreshing: Bool {
        home.state.refreshing || resolvedCards.contains(where: \.loading)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !favorites.state.isEmpty {
                headerBar
            }

            if stopFavorites.isEmpty {
                StateLine(text: "정류장 ☆로 즐겨찾기 추가")
            } else {
                ForEach(Array(resolvedCards.enumerated()), id: \.element.id) { index, card in
                    let fav = stopFavorites.first { $0.id == card.favoriteId }
                    HomeStopCardView(
                        card: card,
                        favorite: fav,
                        editing: editing,
                        canMoveOrder: favSort.state == .custom,
                        isFirst: index == 0,
                        isLast: index == resolvedCards.count - 1,
                        onOpenStop: { openStop(card: card, favorite: fav) },
                        onOpenRoute: { arrival in openRoute(arrival, atStop: card.bsId, favorite: fav) },
                        onRefresh: { home.send(.refreshCards(force: true)) },
                        onUpdateFavorite: { alias, routes in
                            if let fav {
                                favorites.send(.updateFavorite(id: fav.id, alias: alias, routes: routes))
                            }
                        },
                        onMove: { delta in
                            if let fav {
                                favorites.send(.moveFavoriteBy(id: fav.id, delta: delta))
                            }
                        },
                        onDelete: {
                            if let fav {
                                favorites.send(.removeFavorite(fav.id))
                            }
                        }
                    )
                }
            }

            if !routeFavorites.isEmpty {
                favoriteRoutesSection
            }

            if !recents.state.isEmpty {
                HomeRecentsSection(
                    recents: recents,
                    onSelectStop: { bsId, _ in
                        router.push(.stop(bsId))
                    },
                    onSelectRoute: { routeNo, routeId, _ in
                        let id = routeId.isEmpty ? routeNo : routeId
                        router.push(.route(id, routeNo: routeNo))
                    }
                )
            }

            if home.state.budgetWarn {
                Text("오늘 조회량 증가로 갱신 지연")
                    .dgFont(.caption)
                    .foregroundStyle(Tokens.muted)
                    .padding(.top, 10)
            }
        }
        .onChange(of: favorites.state.isEmpty) { _, empty in
            if empty { editing = false }
        }
    }

    // MARK: header

    private var headerBar: some View {
        HStack(spacing: 6) {
            if !stopFavorites.isEmpty {
                sortToggle
            }
            Spacer(minLength: 4)
            if !stopFavorites.isEmpty && !editing {
                Button {
                    home.send(.refreshCards(force: true))
                } label: {
                    Group {
                        if isRefreshing {
                            ProgressView().controlSize(.small)
                        } else {
                            DgIconView(icon: .refresh, size: 20)
                        }
                    }
                    .foregroundStyle(Tokens.muted)
                    .frame(width: Tokens.touch, height: Tokens.touch)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressableSmall)
                .accessibilityLabel("새로고침")
            }

            Button {
                editing.toggle()
            } label: {
                Text(editing ? "완료" : "편집")
                    .dgFont(.footnote, weight: .semibold)
                    .foregroundStyle(editing ? Tokens.accent : Tokens.fg)
                    .padding(.horizontal, 10)
                    .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressableSmall)
            .accessibilityLabel(editing ? "즐겨찾기 편집 완료" : "즐겨찾기 편집")
        }
        .padding(.top, 6)
    }

    private var sortToggle: some View {
        HStack(spacing: 4) {
            sortButton(mode: .near, title: "가까운 순")
            sortButton(mode: .custom, title: "직접 정렬")
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("즐겨찾기 정렬")
    }

    private func sortButton(mode: FavSortUi, title: String) -> some View {
        let selected = favSort.state == mode
        return Button {
            favSort.send(.setFavSort(mode))
            favorites.send(.setFavSort(mode))
        } label: {
            Text(title)
                .dgFont(.caption, weight: selected ? .semibold : .regular)
                .foregroundStyle(selected ? Tokens.bg : Tokens.fg)
                .padding(.horizontal, 10)
                .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
                .background(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(selected ? Tokens.fg : Tokens.bg)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .stroke(selected ? Tokens.fg : Tokens.line, lineWidth: 1)
                )
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressableSmall)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    // MARK: favourite routes

    private var favoriteRoutesSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("즐겨찾는 노선")
                .dgFont(.footnote, weight: .semibold)
                .foregroundStyle(Tokens.muted)
                .padding(.top, 14)

            if editing {
                VStack(spacing: 6) {
                    ForEach(Array(routeFavorites.enumerated()), id: \.element.id) { index, fav in
                        HStack(spacing: 8) {
                            routeFavoriteChip(fav)
                            Spacer(minLength: 4)
                            moveButtons(
                                isFirst: index == 0,
                                isLast: index == routeFavorites.count - 1,
                                onUp: { favorites.send(.moveFavoriteBy(id: fav.id, delta: -1)) },
                                onDown: { favorites.send(.moveFavoriteBy(id: fav.id, delta: 1)) }
                            )
                            deleteButton(label: "\(fav.routeNo ?? fav.name) 삭제") {
                                favorites.send(.removeFavorite(fav.id))
                            }
                        }
                    }
                }
            } else {
                HomeFlowLayout(spacing: 8) {
                    ForEach(routeFavorites) { fav in
                        routeFavoriteChip(fav)
                    }
                }
            }
        }
    }

    private func routeFavoriteChip(_ fav: Favorite) -> some View {
        let routeNo = fav.routeNo ?? fav.name
        let routeId = HomeHelpers.routeId(for: fav)
        let express = HomeHelpers.isExpress(routeNo: routeNo, routeTCd: fav.routeTCd)
        return Button {
            openRoute(routeId: routeId, routeNo: routeNo, routeTCd: fav.routeTCd)
        } label: {
            RouteSign(no: routeNo, region: fav.region, express: express)
                .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressableSmall)
        .accessibilityLabel("\(routeNo)번 노선")
    }

    private func moveButtons(isFirst: Bool, isLast: Bool, onUp: @escaping () -> Void, onDown: @escaping () -> Void) -> some View {
        HStack(spacing: 4) {
            Button(action: onUp) {
                DgIconView(icon: .arrowUp, size: 18)
                    .foregroundStyle(Tokens.fg)
                    .frame(width: Tokens.touch, height: Tokens.touch)
                    .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressableSmall)
            .disabled(isFirst)
            .opacity(isFirst ? 0.4 : 1)
            .accessibilityLabel("위로 이동")

            Button(action: onDown) {
                DgIconView(icon: .arrowDown, size: 18)
                    .foregroundStyle(Tokens.fg)
                    .frame(width: Tokens.touch, height: Tokens.touch)
                    .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressableSmall)
            .disabled(isLast)
            .opacity(isLast ? 0.4 : 1)
            .accessibilityLabel("아래로 이동")
        }
    }

    private func deleteButton(label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text("삭제")
                .dgFont(.footnote, weight: .medium)
                .foregroundStyle(Tokens.err)
                .padding(.horizontal, 12)
                .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
                .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressableSmall)
        .accessibilityLabel(label)
    }

    // MARK: navigation

    private func openStop(card: StopCard, favorite: Favorite?) {
        if let lat = favorite?.lat, let lng = favorite?.lng {
            router.focusMap(lat: lat, lng: lng, zoom: 17)
        }
        let name = favorite?.name ?? card.title
        recents.send(.pushRecent(.stop(bsId: card.bsId, name: name)))
        router.push(.stop(card.bsId))
    }

    /// An arrival row of a favourite stop card: the route opens in the row's direction with that stop focused.
    private func openRoute(_ arrival: Arrival, atStop bsId: String, favorite: Favorite?) {
        let id = arrival.routeId.isEmpty ? arrival.routeNo : arrival.routeId
        recents.send(.pushRecent(.route(routeNo: arrival.routeNo, routeId: id, routeTCd: nil)))
        if let dir = arrival.moveDir { env.backend.routeStore(routeId: id, routeNo: arrival.routeNo).send(.setDir(dir)) }
        router.openRoute(id, routeNo: arrival.routeNo, atStop: bsId, lat: favorite?.lat, lng: favorite?.lng)
    }

    private func openRoute(routeId: String, routeNo: String, routeTCd: String?) {
        let id = routeId.isEmpty ? routeNo : routeId
        recents.send(.pushRecent(.route(routeNo: routeNo, routeId: id, routeTCd: routeTCd)))
        router.push(.route(id, routeNo: routeNo))
    }
}

/// One favourite stop card with its arrivals, error/loading states, and inline edit controls.
private struct HomeStopCardView: View {
    let card: StopCard
    let favorite: Favorite?
    let editing: Bool
    let canMoveOrder: Bool
    let isFirst: Bool
    let isLast: Bool
    let onOpenStop: () -> Void
    let onOpenRoute: (Arrival) -> Void
    let onRefresh: () -> Void
    let onUpdateFavorite: (_ alias: String?, _ routes: [String]?) -> Void
    let onMove: (Int) -> Void
    let onDelete: () -> Void

    @State private var aliasText = ""

    private var knownRouteNumbers: [String] {
        let fromArrivals = card.arrivals.map(\.routeNo)
        let fromFavorite = favorite?.routes ?? []
        return Array(Set(fromArrivals).union(fromFavorite))
            .sorted { $0.localizedStandardCompare($1) == .orderedAscending }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button(action: onOpenStop) {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(card.title)
                            .dgFont(.body, weight: .bold)
                            .foregroundStyle(Tokens.fg)
                            .lineLimit(1)
                        if !card.subtitle.isEmpty {
                            Text(card.subtitle)
                                .dgFont(.caption)
                                .foregroundStyle(Tokens.muted)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 8)
                    DgIconView(icon: .chevronRight, size: 16)
                        .foregroundStyle(Tokens.muted)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(minHeight: Tokens.touch)
                .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressableRow)
            .padding(.top, 10)
            .accessibilityLabel("\(card.title) 정류장")

            ForEach(Array(card.arrivals.enumerated()), id: \.element.id) { idx, arrival in
                if idx > 0 { RowDivider() }
                let formatted = HomeHelpers.formattedArrival(arrival)
                Button {
                    onOpenRoute(arrival)
                } label: {
                    ArrivalRow(arrival: formatted, first: idx == 0 && !arrival.preDeparture && !arrival.ended)
                }
                .buttonStyle(.pressableRow)
            }

            if let errorText = card.error, !errorText.isEmpty {
                Button(action: onRefresh) {
                    Text(errorText)
                        .dgFont(.footnote)
                        .foregroundStyle(Tokens.muted)
                        .frame(maxWidth: .infinity, minHeight: Tokens.touch, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.pressableRow)
                .accessibilityLabel("\(errorText), 탭하여 새로고침")
            } else if card.loading && card.arrivals.isEmpty {
                StateLine(text: "불러오는 중…", loading: true)
            } else if card.arrivals.isEmpty {
                StateLine(text: "도착 정보 없음")
            }

            if editing, let fav = favorite {
                editSection(for: fav)
            }
        }
    }

    private func editSection(for fav: Favorite) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            RowDivider()

            TextField("별명 (12자까지)", text: $aliasText)
                .dgFont(.body)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(.horizontal, 10)
                .frame(minHeight: Tokens.touch)
                .background(Tokens.bg, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .stroke(Tokens.line, lineWidth: 1)
                )
                .accessibilityLabel("\(fav.name) 별명")
                .onAppear { aliasText = fav.alias }
                .onChange(of: fav.alias) { _, next in
                    if aliasText != next { aliasText = next }
                }
                .onChange(of: aliasText) { _, next in
                    let clamped = String(next.prefix(12))
                    if clamped != next {
                        aliasText = clamped
                        return
                    }
                    if clamped != fav.alias {
                        onUpdateFavorite(clamped, nil)
                    }
                }

            if !knownRouteNumbers.isEmpty {
                HomeFlowLayout(spacing: 8) {
                    ForEach(knownRouteNumbers, id: \.self) { routeNo in
                        routeCheckbox(routeNo: routeNo, selectedRoutes: fav.routes)
                    }
                }
            }

            HStack(spacing: 4) {
                Spacer()
                if canMoveOrder {
                    Button { onMove(-1) } label: {
                        DgIconView(icon: .arrowUp, size: 18)
                            .foregroundStyle(Tokens.fg)
                            .frame(width: Tokens.touch, height: Tokens.touch)
                            .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressableSmall)
                    .disabled(isFirst)
                    .opacity(isFirst ? 0.4 : 1)
                    .accessibilityLabel("위로 이동")

                    Button { onMove(1) } label: {
                        DgIconView(icon: .arrowDown, size: 18)
                            .foregroundStyle(Tokens.fg)
                            .frame(width: Tokens.touch, height: Tokens.touch)
                            .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressableSmall)
                    .disabled(isLast)
                    .opacity(isLast ? 0.4 : 1)
                    .accessibilityLabel("아래로 이동")
                }

                Button(action: onDelete) {
                    Text("삭제")
                        .dgFont(.footnote, weight: .medium)
                        .foregroundStyle(Tokens.err)
                        .padding(.horizontal, 12)
                        .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
                        .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.pressableSmall)
                .accessibilityLabel("\(card.title) 즐겨찾기 삭제")
            }
        }
        .padding(.vertical, 8)
    }

    private func routeCheckbox(routeNo: String, selectedRoutes: [String]) -> some View {
        let checked = selectedRoutes.contains(routeNo)
        return Button {
            var next = selectedRoutes
            if checked {
                next.removeAll { $0 == routeNo }
            } else {
                next.append(routeNo)
            }
            onUpdateFavorite(nil, next)
        } label: {
            HStack(spacing: 6) {
                ZStack {
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(checked ? Tokens.fg : Tokens.bg)
                        .frame(width: 20, height: 20)
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .stroke(checked ? Tokens.fg : Tokens.line, lineWidth: 1.5)
                        .frame(width: 20, height: 20)
                    if checked {
                        HomeCheckmarkShape()
                            .stroke(Tokens.bg, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                            .frame(width: 11, height: 11)
                            .accessibilityHidden(true)
                    }
                }
                Text(routeNo)
                    .dgFont(.footnote, weight: .medium)
                    .foregroundStyle(Tokens.fg)
            }
            .padding(.horizontal, 8)
            .frame(minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressableSmall)
        .accessibilityLabel("\(routeNo)번 노선 표시")
        .accessibilityAddTraits(checked ? .isSelected : [])
    }
}

private struct HomeCheckmarkShape: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + rect.width * 0.15, y: rect.minY + rect.height * 0.55))
        path.addLine(to: CGPoint(x: rect.minX + rect.width * 0.42, y: rect.minY + rect.height * 0.82))
        path.addLine(to: CGPoint(x: rect.minX + rect.width * 0.88, y: rect.minY + rect.height * 0.22))
        return path
    }
}
