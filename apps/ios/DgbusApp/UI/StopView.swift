import SwiftUI

struct StopView: View {
    let bsId: String
    @EnvironmentObject private var router: Router

    var body: some View {
        let routeContextId = router.topRoute?.id
        StoreLoader(make: { $0.stopStore(bsId: bsId, routeContextId: routeContextId) }) {
            StopContent(bsId: bsId, routeContextId: routeContextId, store: $0)
        }
        .id("\(bsId)|\(routeContextId ?? "")")
    }
}

private struct StopContent: View {
    let bsId: String
    let routeContextId: String?

    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var favorites: Store<[Favorite]>
    @EnvironmentObject private var layers: Store<MapLayersUi>
    @EnvironmentObject private var mapModel: MapSceneModel
    @ObservedObject var store: Store<StopUiState>

    @State private var refreshCooldown = false
    @State private var cooldownTask: Task<Void, Never>?
    @State private var pushedRecent = false

    private var effectiveBsId: String {
        store.state.bsId.isEmpty ? bsId : store.state.bsId
    }

    private var isFavorite: Bool {
        let id = effectiveBsId
        return favorites.state.contains { f in
            f.kind == .stop && ((f.bsId ?? f.id) == id || f.id == "stop-" + id)
        }
    }

    private var isRefreshDisabled: Bool {
        store.state.refreshing || refreshCooldown
    }

    private var showNextBus: Bool {
        layers.state[.showNextBus]
    }

    /// Previous route below this stop in the navigation stack (phone only).
    private var previousRoute: (id: String, routeNo: String)? {
        guard !router.wide else { return nil }
        let below: ArraySlice<Destination>
        if let idx = router.stack.lastIndex(where: {
            if case .stop(let id) = $0 { return id == bsId }
            return false
        }) {
            below = router.stack[..<idx]
        } else {
            below = router.stack[...]
        }
        for dest in below.reversed() {
            if case .route(let id, let routeNo) = dest {
                let label = (routeNo?.isEmpty == false) ? routeNo! : id
                return (id, label)
            }
        }
        return nil
    }

    private var hasBackBar: Bool {
        !router.wide && (previousRoute != nil || router.stack.count > 1)
    }

    private var displayGroups: [ArrivalGroupUi] {
        if !store.state.groups.isEmpty { return store.state.groups }
        if !store.state.arrivals.isEmpty { return fallbackGroups(from: store.state.arrivals) }
        return []
    }

    private var firstSoonRouteNo: String? {
        displayGroups.first { g in
            let r = g.head
            let t = r.t1
            return !r.ended && !r.closed && !t.preDeparture && !t.estimated
                && !StopFormatting.isInactiveEta(t.text)
        }?.routeNo
    }

    private var visibleFooterLines: [String] {
        let showTime = layers.state[.showLiveTime]
        return store.state.footer.filter { line in
            if line.isEmpty { return false }
            if line.hasSuffix(" 기준") && !showTime { return false }
            return true
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            if hasBackBar {
                crumbBar
                RowDivider()
            }
            stopHeader
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if let block = store.state.currentBlock {
                        StopCurrentBlock(
                            block: block,
                            showVehicleNo: layers.state[.showVno],
                            onTapRoute: router.wide ? nil : { router.closeStop() },
                            onFollow: followVehicle,
                            onReverse: reverseDirection
                        )
                        .padding(.horizontal, 16)
                        .padding(.bottom, 6)
                    }

                    bodyContent

                    footerSection
                }
                .padding(.bottom, 16)
            }
        }
        .foregroundStyle(Tokens.fg)
        .sensoryFeedback(.impact(weight: .light), trigger: isFavorite) { old, new in !old && new }
        .onAppear {
            publish()
            recordRecentIfNeeded()
        }
        .onChange(of: store.state.lat) { _, _ in publish() }
        .onChange(of: store.state.lng) { _, _ in publish() }
        .onChange(of: store.state.name) { _, _ in
            publish()
            recordRecentIfNeeded()
        }
        .onDisappear {
            cooldownTask?.cancel()
            cooldownTask = nil
            if mapModel.stop?.bsId == effectiveBsId { mapModel.stop = nil }
        }
        .onChange(of: store.state.arrivals) { _, new in
            WidgetSync.refreshApproaches(new, stopId: effectiveBsId)
        }
    }

    // MARK: - Current-route actions

    /// "이 버스 따라가기": back to the route screen, then follow that bus.
    private func followVehicle(_ vehicleId: String) {
        guard let rid = routeContextId else { return }
        router.closeStop()
        env.backend.routeStore(routeId: rid).send(.followVehicle(vehicleId))
    }

    /// "반대 방향": back to the route screen, switch direction, focus this stop on the map.
    private func reverseDirection(_ dir: String) {
        guard let rid = routeContextId else { return }
        let lat = store.state.lat
        let lng = store.state.lng
        router.closeStop()
        env.backend.routeStore(routeId: rid).send(.setDir(dir))
        if let lat, let lng { router.focusMap(lat: lat, lng: lng, zoom: 17) }
    }

    // MARK: - Header

    private var crumbBar: some View {
        HStack(spacing: 6) {
            if let prev = previousRoute {
                let matchingGroup = displayGroups.first { $0.routeNo == prev.routeNo }
                let prevExpress = matchingGroup?.express ?? StopFormatting.isExpressRouteNo(prev.routeNo)
                let prevRegion = StopFormatting.region(
                    routeTCd: matchingGroup?.routeTCd,
                    fallback: matchingGroup.map { regionForGroup($0) } ?? .unknown
                )
                Button { router.closeStop() } label: {
                    HStack(spacing: 4) {
                        DgIconView(icon: .back, size: 20)
                            .foregroundStyle(Tokens.fg)
                        RouteSign(no: prev.routeNo, region: prevRegion, express: prevExpress, size: .small)
                    }
                    .padding(.horizontal, 6)
                    .frame(minHeight: Tokens.touch)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressable)
                .accessibilityLabel("\(prev.routeNo) 화면으로 돌아가기")

                DgIconView(icon: .chevronRight, size: 14)
                    .foregroundStyle(Tokens.muted)

                Text(store.state.name)
                    .dgFont(.footnote, weight: .semibold)
                    .foregroundStyle(Tokens.muted)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                Button { router.closeStop() } label: {
                    HStack(spacing: 4) {
                        DgIconView(icon: .back, size: 20)
                        Text("뒤로")
                            .dgFont(.subhead, weight: .semibold)
                    }
                    .foregroundStyle(Tokens.fg)
                    .padding(.horizontal, 6)
                    .frame(minHeight: Tokens.touch)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressable)
                .accessibilityLabel("뒤로 돌아가기")
                Spacer(minLength: 4)
            }

            IconButton(icon: .close, label: "닫기") { router.clear() }
        }
        .padding(.leading, 6)
        .padding(.trailing, 8)
        .frame(minHeight: 48)
    }

    private var stopHeader: some View {
        HStack(alignment: .top, spacing: 4) {
            VStack(alignment: .leading, spacing: 4) {
                if store.state.name.isEmpty && store.state.loading {
                    RoundedRectangle(cornerRadius: 6)
                        .fill(Tokens.bg2)
                        .frame(width: 140, height: 22)
                        .padding(.vertical, 3)
                } else {
                    Text(store.state.name.isEmpty ? "정류장" : store.state.name)
                        .font(.system(size: 20, weight: .bold))
                        .lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if layers.state[.showStopNo], let wincId = store.state.wincId, !wincId.isEmpty {
                    Text("번호 \(wincId)")
                        .dgFont(.caption)
                        .foregroundStyle(Tokens.muted)
                        .lineLimit(1)
                }

                if let opp = store.state.opposite {
                    oppositeButton(opp)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 4)

            HStack(spacing: 0) {
                refreshButton
                IconButton(
                    icon: .star,
                    label: isFavorite ? "즐겨찾기 해제" : "즐겨찾기",
                    filled: isFavorite,
                    tint: isFavorite ? Tokens.accent : Tokens.muted
                ) {
                    favorites.send(.toggleStopFavorite(
                        bsId: effectiveBsId,
                        name: store.state.name,
                        lat: store.state.lat,
                        lng: store.state.lng
                    ))
                }
                .accessibilityAddTraits(isFavorite ? .isSelected : [])

                if !hasBackBar {
                    IconButton(icon: .close, label: "닫기") { router.closeStop() }
                }
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 8)
        .padding(.vertical, 8)
    }

    private var refreshButton: some View {
        Button { triggerRefresh() } label: {
            Group {
                if store.state.refreshing {
                    ProgressView().controlSize(.small)
                } else {
                    DgIconView(icon: .refresh, size: 22)
                        .foregroundStyle(refreshCooldown ? Tokens.muted.opacity(0.4) : Tokens.muted)
                }
            }
            .frame(width: Tokens.touch, height: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressableSmall)
        .disabled(isRefreshDisabled)
        .accessibilityLabel("새로고침")
    }

    private func oppositeButton(_ opp: CatalogStopPos) -> some View {
        let title = opp.name.isEmpty ? "건너편" : "건너편 \(opp.name)"
        return Button {
            router.closeStop()
            router.push(.stop(opp.id))
        } label: {
            Text(title)
                .dgFont(.footnote, weight: .semibold)
                .foregroundStyle(Tokens.fg)
                .lineLimit(1)
                .padding(.horizontal, 10)
                .frame(minHeight: 32)
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .strokeBorder(Tokens.line, lineWidth: 1)
                )
                .frame(minHeight: Tokens.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressableSmall)
        .accessibilityLabel(opp.name.isEmpty ? "건너편 정류장" : "건너편 \(opp.name)")
    }

    // MARK: - Body

    @ViewBuilder
    private var bodyContent: some View {
        if store.state.loading && displayGroups.isEmpty {
            StopListHeader(label: store.state.listLabel, showNextBus: showNextBus)
            RowDivider()
            StopLoadingSkeleton()
        } else if displayGroups.isEmpty {
            if let error = store.state.arrivalError, !error.isEmpty {
                errorState(error)
            } else if store.state.footer.contains("노선 정보 준비 중") {
                StateLine(text: "노선 정보 준비 중")
                    .padding(.horizontal, 16)
            } else {
                StateLine(text: "정차 노선 없음")
                    .padding(.horizontal, 16)
            }
        } else {
            let label = store.state.listLabel.isEmpty
                ? "빠른 순 · \(displayGroups.count)개 노선"
                : store.state.listLabel
            StopListHeader(label: label, showNextBus: showNextBus)
            RowDivider()

            let soonNo = firstSoonRouteNo
            ForEach(Array(displayGroups.enumerated()), id: \.element.id) { idx, group in
                if idx > 0 { RowDivider() }
                StopArrivalGroupView(
                    group: group,
                    region: regionForGroup(group),
                    accentFirst: group.routeNo == soonNo,
                    showNextBus: showNextBus,
                    onToggleGroup: { store.send(.toggleGroup(group.routeNo)) },
                    onOpenRoute: { row in openRoute(group: group, row: row) },
                    approachForRow: { row in approachArrival(group: group, row: row) },
                    onTrackApproach: { arrival in
                        WidgetSync.trackApproach(arrival, stopId: effectiveBsId, stopName: store.state.name)
                    }
                )
            }
        }
    }

    private func errorState(_ message: String) -> some View {
        VStack(spacing: 10) {
            Text(message)
                .dgFont(.footnote)
                .foregroundStyle(Tokens.muted)
                .multilineTextAlignment(.center)
            Button { triggerRefresh() } label: {
                Text("다시 시도")
                    .dgFont(.subhead, weight: .semibold)
                    .foregroundStyle(Tokens.fg)
                    .padding(.horizontal, 16)
                    .frame(minHeight: Tokens.touch)
                    .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .disabled(isRefreshDisabled)
            .accessibilityLabel("다시 시도")
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 16)
        .padding(.vertical, 20)
    }

    @ViewBuilder
    private var footerSection: some View {
        let lines = visibleFooterLines
        let err = store.state.arrivalError?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let showInlineError = !displayGroups.isEmpty && !err.isEmpty
        let needsExtraErrorLine = showInlineError && !lines.contains(where: { $0.contains(err) })

        if !lines.isEmpty || showInlineError {
            VStack(alignment: .leading, spacing: 4) {
                ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                    Text(line)
                        .dgFont(.caption)
                        .foregroundStyle(Tokens.muted)
                }
                if needsExtraErrorLine {
                    Text(err)
                        .dgFont(.caption)
                        .foregroundStyle(Tokens.err)
                }
                if showInlineError {
                    Button { triggerRefresh() } label: {
                        Text("다시 시도")
                            .dgFont(.footnote, weight: .semibold)
                            .foregroundStyle(Tokens.accent)
                            .frame(minHeight: Tokens.touch)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressable)
                    .disabled(isRefreshDisabled)
                    .accessibilityLabel("다시 시도")
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
        }
    }

    // MARK: - Actions & Helpers

    private func triggerRefresh() {
        guard !isRefreshDisabled else { return }
        refreshCooldown = true
        store.send(.refresh)
        cooldownTask?.cancel()
        cooldownTask = Task {
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if !Task.isCancelled { refreshCooldown = false }
        }
    }

    private func publish() {
        guard let lat = store.state.lat, let lng = store.state.lng else { return }
        let id = effectiveBsId
        let first = mapModel.stop?.bsId != id
        mapModel.stop = MapPlace(bsId: id, name: store.state.name, lat: lat, lng: lng)
        // From a route list the stop is centred at 16 (web `focusStop`), otherwise at 17 (`openCatalogStop`).
        if first { router.focusMap(lat: lat, lng: lng, zoom: routeContextId == nil ? 17 : MapCamera.followMinZoom) }
    }

    private func recordRecentIfNeeded() {
        guard !pushedRecent, routeContextId == nil, !store.state.name.isEmpty else { return }
        pushedRecent = true
        env.backend.recents.send(.pushRecent(.stop(bsId: effectiveBsId, name: store.state.name)))
    }

    private func openRoute(group: ArrivalGroupUi, row: ArrivalRowUi) {
        let routeId = (row.routeId?.isEmpty == false) ? row.routeId! : group.routeNo
        guard !routeId.isEmpty else { return }
        if let dir = row.moveDir { env.backend.routeStore(routeId: routeId, routeNo: group.routeNo).send(.setDir(dir)) }
        router.openRoute(routeId, routeNo: group.routeNo, atStop: effectiveBsId, lat: store.state.lat, lng: store.state.lng)
    }

    private func regionForGroup(_ group: ArrivalGroupUi) -> Region {
        let fromArrival = store.state.arrivals.first(where: {
            $0.routeNo == group.routeNo && $0.region != .unknown
        })?.region ?? .unknown
        return StopFormatting.region(routeTCd: group.routeTCd, fallback: fromArrival)
    }

    private func approachArrival(group: ArrivalGroupUi, row: ArrivalRowUi) -> Arrival? {
        if let rid = row.routeId,
           let matched = store.state.arrivals.first(where: { $0.routeId == rid && !$0.ended }) {
            return matched
        }
        if let matched = store.state.arrivals.first(where: { $0.routeNo == group.routeNo && !$0.ended }) {
            return matched
        }
        guard !row.ended && !row.closed && !StopFormatting.isInactiveEta(row.t1.text) else { return nil }
        let eta = (row.t1.estimated && !row.t1.text.hasPrefix("약")) ? "약 \(row.t1.text)" : row.t1.text
        return Arrival(
            id: "\(effectiveBsId)-\(row.routeId ?? group.routeNo)",
            routeId: row.routeId ?? group.routeNo,
            routeNo: group.routeNo,
            region: regionForGroup(group),
            express: group.express,
            lowFloor: row.front?.lowFloor ?? false,
            destination: row.label,
            minutesText: eta,
            stopsLeftText: row.t1.gapText.isEmpty ? (row.front?.gapText ?? "") : row.t1.gapText,
            ended: false,
            estimated: row.t1.estimated,
            preDeparture: row.t1.preDeparture,
            minutes: nil
        )
    }

    /// Fallback when a backend/preview supplies only flat `arrivals` without `groups`.
    private func fallbackGroups(from arrivals: [Arrival]) -> [ArrivalGroupUi] {
        var order: [String] = []
        var grouped: [String: [Arrival]] = [:]
        for a in arrivals {
            if grouped[a.routeNo] == nil { order.append(a.routeNo) }
            grouped[a.routeNo, default: []].append(a)
        }
        return order.compactMap { routeNo in
            guard let list = grouped[routeNo], let first = list.first else { return nil }
            let rows = list.map { a -> ArrivalRowUi in
                let front = BusLineUi(
                    gapText: a.stopsLeftText,
                    text: "",
                    lowFloor: a.lowFloor ? true : nil,
                    vehicleNo: nil
                )
                let t1 = TimeCellUi(
                    gapText: a.stopsLeftText,
                    text: a.minutesText,
                    estimated: a.estimated,
                    preDeparture: a.preDeparture,
                    departClock: nil
                )
                let t2 = TimeCellUi(gapText: "", text: "—", estimated: false, preDeparture: false, departClock: nil)
                return ArrivalRowUi(
                    routeId: a.routeId,
                    moveDir: nil,
                    label: a.destination,
                    front: front,
                    rear: nil,
                    t1: t1,
                    t2: t2,
                    ended: a.ended,
                    closed: false
                )
            }
            return ArrivalGroupUi(
                routeNo: routeNo,
                routeTCd: nil,
                express: first.express,
                head: rows[0],
                children: rows.count > 1 ? rows : [],
                open: false
            )
        }
    }
}
