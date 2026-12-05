import SwiftUI

/// Around (내 주변 / 이 지역) tab of the home panel (web `around-list.js`, `home.js` near chips / PARITY.md I6, HM2–HM9):
/// back-to-me chip, nearby stop chips with 5-row arrival card + "전체 보기", and live around buses with trend.
struct HomeAroundView: View {
    @ObservedObject var home: Store<HomeUiState>
    @ObservedObject var recents: Store<[RecentUi]>
    @ObservedObject var layers: Store<MapLayersUi>
    /// Phone sheet at its smallest snap: header and a swipeable strip of bus cards instead of the list.
    var peek = false
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var mapModel: MapSceneModel
    @EnvironmentObject private var location: LocationModel
    /// Card the strip is scrolled to (leading edge); picks the map's selected bus (web `setSelAround`).
    @State private var stripId: String?
    /// Bus kept selected while a re-sort moves its card: scroll events are ignored until the strip is back on it.
    @State private var restoringId: String?

    private var nearStopChips: [StopSummary] {
        home.state.nearChips.isEmpty ? home.state.nearbyStops : home.state.nearChips
    }

    private var selectedChipId: String? {
        home.state.selectedNearBsId ?? nearStopChips.first?.id
    }

    private var selectedChip: StopSummary? {
        guard let id = selectedChipId else { return nil }
        return nearStopChips.first { $0.id == id }
    }

    private var headerTitle: String {
        if !home.state.title.isEmpty { return home.state.title }
        return home.state.aroundSource == .map ? "이 지역" : "내 주변"
    }

    private var headerCountText: String {
        if !home.state.countText.isEmpty { return home.state.countText }
        if !home.state.rows.isEmpty { return "\(home.state.rows.count)대" }
        return ""
    }

    private var isZoomedOut: Bool {
        home.state.zoomed || home.state.mode == .zoom
    }

    private var stripShown: Bool {
        peek && !isZoomedOut && !home.state.rows.isEmpty
    }

    private var combinedAroundMessage: String {
        var parts: [String] = []
        let base = home.state.aroundMessage.isEmpty ? home.state.message : home.state.aroundMessage
        if !base.isEmpty { parts.append(base) }
        if home.state.clamped, let km = home.state.clampedRadiusKm {
            let note = String(format: "가운데 %.1fkm 안의 버스", km)
            if !base.contains("안의 버스") {
                parts.append(note)
            }
        }
        return parts.joined(separator: " · ")
    }

    var body: some View {
        if peek {
            peekCards
                .onChange(of: stripShown) { _, shown in
                    if !shown { clearSelection() }
                }
                .onChange(of: home.state.rows.map(\.id)) { old, ids in
                    keepSelection(old: old, ids: ids)
                }
                .onChange(of: stripId) { _, id in
                    stripScrolled(to: id)
                }
                .onDisappear { clearSelection() }
        } else {
            fullBody
        }
    }

    private var fullBody: some View {
        VStack(alignment: .leading, spacing: 0) {
            if home.state.paused {
                backToMeChip
                    .padding(.top, 10)
            }

            if !nearStopChips.isEmpty {
                nearStopsSection
            }

            aroundHeader
            aroundStatusAndRows

            if home.state.budgetWarn {
                Text("오늘 조회량 증가로 갱신 지연")
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
                    .padding(.top, 10)
            }
        }
    }

    // MARK: peek card strip (web `renderAroundCards`)

    private var peekCards: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 6) {
                Text(headerTitle)
                    .font(.system(size: 15, weight: .bold))
                if !headerCountText.isEmpty {
                    Text(headerCountText)
                        .font(.system(size: 13, weight: .semibold).monospacedDigit())
                        .foregroundStyle(Tokens.muted)
                }
                Spacer()
                if home.state.refreshing {
                    ProgressView().controlSize(.small)
                }
            }
            .padding(.horizontal, 14)
            .frame(minHeight: Tokens.chip)

            if isZoomedOut {
                StateLine(text: "주변 버스는 지도 확대 후 표시")
                    .padding(.horizontal, 14)
            } else if home.state.rows.isEmpty {
                let msg = combinedAroundMessage
                let busy = home.state.loading || home.state.mode == .starting
                StateLine(text: msg.isEmpty ? (busy ? "찾는 중" : "운행 버스 없음") : msg, loading: busy && msg.isEmpty)
                    .padding(.horizontal, 14)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(spacing: 12) {
                        ForEach(home.state.rows) { row in
                            AroundBusCard(row: row, layers: layers.state,
                                          selected: row.id == mapModel.selAroundId) {
                                openAroundVehicle(row.vehicle)
                            }
                        }
                    }
                    .scrollTargetLayout()
                }
                .scrollPosition(id: $stripId, anchor: .leading)
                .scrollTargetBehavior(.viewAligned)
                .contentMargins(.horizontal, 14, for: .scrollContent)
                .padding(.bottom, 8)
            }
        }
    }

    // MARK: back-to-me chip

    private var backToMeChip: some View {
        Button {
            mapModel.meTrackPaused = false
            if let c = location.coordinate {
                router.focusMap(lat: c.latitude, lng: c.longitude, zoom: MapCamera.followMinZoom)
            }
            home.send(.backToMe)
        } label: {
            HStack(spacing: 6) {
                DgIconView(icon: .locate, size: 16)
                Text("내 주변으로")
                    .font(.system(size: 13, weight: .semibold))
            }
            .foregroundStyle(Tokens.accent)
            .padding(.horizontal, 14)
            .frame(minHeight: Tokens.touch)
            .background(Tokens.accentSoft, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("내 주변으로 돌아가기")
    }

    // MARK: 내 근처 정류장 chips + 5-row card

    private var nearStopsSection: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 8) {
                Text("내 근처 정류장")
                    .font(.system(size: 15, weight: .bold))
                Spacer()
                Text("가까운 순")
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
            }
            .frame(minHeight: Tokens.touch)
            .padding(.top, 6)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(nearStopChips) { stop in
                        let selected = stop.id == selectedChipId
                        Button {
                            home.send(.selectNearStop(stop.id))
                        } label: {
                            HStack(spacing: 6) {
                                Text(stop.name)
                                    .font(.system(size: 13, weight: .semibold))
                                    .lineLimit(1)
                                if !stop.distanceText.isEmpty {
                                    Text(stop.distanceText)
                                        .font(.system(size: 12).monospacedDigit())
                                        .foregroundStyle(selected ? Tokens.bg.opacity(0.8) : Tokens.muted)
                                }
                            }
                            .foregroundStyle(selected ? Tokens.bg : Tokens.fg)
                            .padding(.horizontal, 12)
                            .frame(minHeight: Tokens.touch)
                            .background(
                                RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                                    .fill(selected ? Tokens.fg : Tokens.bg)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                                    .stroke(selected ? Tokens.fg : Tokens.line, lineWidth: 1)
                            )
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("\(stop.name) \(stop.distanceText)")
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                }
            }
            .padding(.bottom, 8)

            if let card = home.state.nearCard {
                nearCardRows(card)
            } else if let stop = selectedChip {
                openStopAllButton(stop: stop, title: stop.name)
            }

            RowDivider()
                .padding(.top, 4)
        }
    }

    @ViewBuilder
    private func nearCardRows(_ card: StopCard) -> some View {
        let rows = Array(card.arrivals.prefix(5))
        ForEach(Array(rows.enumerated()), id: \.element.id) { idx, arrival in
            if idx > 0 { RowDivider() }
            let formatted = HomeHelpers.formattedArrival(arrival)
            Button {
                openRoute(arrival, atStop: card.bsId)
            } label: {
                ArrivalRow(arrival: formatted, first: idx == 0 && !arrival.preDeparture && !arrival.ended)
            }
            .buttonStyle(.plain)
        }

        if let err = card.error, !err.isEmpty {
            Button {
                home.send(.refreshCards(force: true))
            } label: {
                Text(err)
                    .font(.system(size: 13))
                    .foregroundStyle(Tokens.muted)
                    .frame(maxWidth: .infinity, minHeight: Tokens.touch, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(err), 탭하여 새로고침")
        } else if card.loading && rows.isEmpty {
            StateLine(text: "불러오는 중…", loading: true)
        } else if rows.isEmpty {
            StateLine(text: "도착 정보 없음")
        }

        if let stop = selectedChip {
            openStopAllButton(stop: stop, title: card.title.isEmpty ? stop.name : card.title)
        } else {
            Button {
                recents.send(.pushRecent(.stop(bsId: card.bsId, name: card.title)))
                router.push(.stop(card.bsId))
            } label: {
                HStack(spacing: 6) {
                    Text("\(card.title) 정류장 전체 보기")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    Spacer()
                    DgIconView(icon: .chevronRight, size: 16)
                        .foregroundStyle(Tokens.muted)
                }
                .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(card.title) 정류장 전체 보기")
        }
    }

    private func openStopAllButton(stop: StopSummary, title: String) -> some View {
        Button {
            if let lat = stop.lat, let lng = stop.lng {
                router.focusMap(lat: lat, lng: lng, zoom: 17)
            }
            recents.send(.pushRecent(.stop(bsId: stop.id, name: stop.name)))
            router.push(.stop(stop.id))
        } label: {
            HStack(spacing: 6) {
                Text("\(title) 정류장 전체 보기")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Tokens.fg)
                    .lineLimit(1)
                Spacer()
                DgIconView(icon: .chevronRight, size: 16)
                    .foregroundStyle(Tokens.muted)
            }
            .frame(maxWidth: .infinity, minHeight: Tokens.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title) 정류장 전체 보기")
    }

    // MARK: around buses header + rows

    private var aroundHeader: some View {
        HStack(spacing: 6) {
            Text(headerTitle)
                .font(.system(size: 15, weight: .bold))
            if !headerCountText.isEmpty {
                Text(headerCountText)
                    .font(.system(size: 13, weight: .semibold).monospacedDigit())
                    .foregroundStyle(Tokens.muted)
            }
            Spacer()
            if home.state.refreshing {
                ProgressView().controlSize(.small)
            }
        }
        .frame(minHeight: Tokens.touch)
        .padding(.top, 4)
    }

    @ViewBuilder
    private var aroundStatusAndRows: some View {
        if isZoomedOut {
            StateLine(text: "주변 버스는 지도 확대 후 표시")
        } else {
            if !combinedAroundMessage.isEmpty {
                let busy = home.state.mode == .starting
                    || combinedAroundMessage == "찾는 중"
                    || combinedAroundMessage == "다시 찾는 중"
                StateLine(text: combinedAroundMessage, loading: busy)
            } else if home.state.loading && home.state.rows.isEmpty && home.state.nearbyArrivals.isEmpty {
                StateLine(text: "찾는 중", loading: true)
            }

            if !home.state.rows.isEmpty {
                ForEach(Array(home.state.rows.enumerated()), id: \.element.id) { idx, row in
                    if idx > 0 { RowDivider() }
                    HomeAroundBusRow(row: row, layers: layers.state) {
                        openAroundVehicle(row.vehicle)
                    }
                }
            } else if !home.state.nearbyArrivals.isEmpty {
                ForEach(Array(home.state.nearbyArrivals.enumerated()), id: \.element.id) { idx, arrival in
                    if idx > 0 { RowDivider() }
                    Button {
                        openRoute(arrival, atStop: selectedChip?.id)
                    } label: {
                        ArrivalRow(arrival: HomeHelpers.formattedArrival(arrival), first: false)
                    }
                    .buttonStyle(.plain)
                }
            }

            if !home.state.awayNote.isEmpty {
                StateLine(text: home.state.awayNote)
            } else if !home.state.emptyText.isEmpty {
                StateLine(text: home.state.emptyText)
            } else if home.state.rows.isEmpty && home.state.nearbyArrivals.isEmpty
                        && !home.state.loading && combinedAroundMessage.isEmpty {
                StateLine(text: "운행 버스 없음")
            }
        }
    }

    // MARK: peek strip selection (web `setSelAround`, `renderAroundCards` re-sort handling)

    private func clearSelection() {
        restoringId = nil
        stripId = nil
        if mapModel.selAroundId != nil { mapModel.selAroundId = nil }
    }

    private func stripScrolled(to id: String?) {
        guard stripShown else { return }
        if let target = restoringId {
            if id == target { restoringId = nil }
            return
        }
        guard let id, id != mapModel.selAroundId else { return }
        mapModel.selAroundId = id
    }

    /// Rows re-sorted: the selected bus stays selected and its card is scrolled back into view.
    private func keepSelection(old: [String], ids: [String]) {
        guard let sel = mapModel.selAroundId else { return }
        guard let now = ids.firstIndex(of: sel) else {
            clearSelection()
            return
        }
        guard old.firstIndex(of: sel) != now, stripId != sel else { return }
        restoringId = sel
        stripId = sel
        // The last cards cannot always reach the leading edge; stop waiting for the strip after a moment.
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 600_000_000)
            if restoringId == sel { restoringId = nil }
        }
    }

    // MARK: navigation

    private func openAroundVehicle(_ vehicle: VehiclePos) {
        let routeId = vehicle.routeId ?? vehicle.routeNo
        // Web `goRoute(r, vehicleId)`: the route opens, then the camera centres on the bus keeping the user's zoom.
        mapModel.armKeepZoomFollow(vehicle.id)
        env.backend.routeStore(routeId: routeId, routeNo: vehicle.routeNo).send(.followVehicle(vehicle.id))
        recents.send(.pushRecent(.route(routeNo: vehicle.routeNo, routeId: routeId, routeTCd: vehicle.routeTCd)))
        router.push(.route(routeId, routeNo: vehicle.routeNo))
    }

    /// An arrival row of a stop: the route opens in the row's direction with that stop focused.
    private func openRoute(_ arrival: Arrival, atStop bsId: String?) {
        let id = arrival.routeId.isEmpty ? arrival.routeNo : arrival.routeId
        recents.send(.pushRecent(.route(routeNo: arrival.routeNo, routeId: id, routeTCd: nil)))
        guard let bsId else {
            router.push(.route(id, routeNo: arrival.routeNo))
            return
        }
        if let dir = arrival.moveDir { env.backend.routeStore(routeId: id, routeNo: arrival.routeNo).send(.setDir(dir)) }
        let chip = selectedChip?.id == bsId ? selectedChip : nil
        router.openRoute(id, routeNo: arrival.routeNo, atStop: bsId, lat: chip?.lat, lng: chip?.lng)
    }

    private func openRoute(routeId: String, routeNo: String, routeTCd: String?) {
        let id = routeId.isEmpty ? routeNo : routeId
        recents.send(.pushRecent(.route(routeNo: routeNo, routeId: id, routeTCd: routeTCd)))
        router.push(.route(id, routeNo: routeNo))
    }
}

/// Meta pieces of an around bus filtered by the map-display toggles.
private func aroundVisibleMeta(_ row: AroundRow, layers: MapLayersUi) -> String {
    let plate = row.vehicle.plate
    return row.meta.filter { piece in
        if !layers[.showNextStop] && piece.hasPrefix("다음 ") { return false }
        if !layers[.showSpeed] && piece.hasSuffix("km/h") { return false }
        if !layers[.showVno] && !plate.isEmpty && piece == plate { return false }
        return true
    }.joined(separator: " · ")
}

/// One card of the peek strip (web `.ac-card`): 200 pt wide, route sign and distance, direction and state, meta.
private struct AroundBusCard: View {
    let row: AroundRow
    let layers: MapLayersUi
    let selected: Bool
    let onTap: () -> Void

    private var meta: String { aroundVisibleMeta(row, layers: layers) }

    private var accessibilityText: String {
        [row.vehicle.routeNo, row.title, row.distText, row.stateText, meta]
            .filter { !$0.isEmpty }
            .joined(separator: ", ")
    }

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    RouteSign(no: row.vehicle.routeNo, region: row.vehicle.region, express: row.vehicle.express)
                    Spacer(minLength: 0)
                    if !row.distText.isEmpty {
                        Text(row.distText)
                            .font(.system(size: 17, weight: .bold).monospacedDigit())
                            .foregroundStyle(row.trend == .toward ? Tokens.accent : Tokens.fg)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                    }
                }
                HStack(spacing: 8) {
                    Text(row.title)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    if !row.stateText.isEmpty {
                        Text(row.stateText)
                            .font(.system(size: 12, weight: row.trend == .toward ? .semibold : .regular))
                            .foregroundStyle(row.trend == .toward ? Tokens.accent : Tokens.muted)
                            .lineLimit(1)
                            .fixedSize()
                    }
                }
                if !meta.isEmpty {
                    Text(meta)
                        .font(.system(size: 12))
                        .foregroundStyle(Tokens.muted)
                        .lineLimit(1)
                }
            }
            .padding(12)
            .frame(width: 200, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous).fill(Tokens.bg)
            )
            .overlay(
                RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous)
                    .stroke(selected ? Tokens.fg : Tokens.line, lineWidth: selected ? 2 : 1.5)
            )
            .opacity(row.trend == .away && !selected ? 0.6 : 1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// One bus row in the around list (web `around-list.js` / mockup `Nearby.dc.html`).
private struct HomeAroundBusRow: View {
    let row: AroundRow
    let layers: MapLayersUi
    let onTap: () -> Void

    private var visibleMeta: String { aroundVisibleMeta(row, layers: layers) }

    private var accessibilityText: String {
        [row.vehicle.routeNo, row.title, row.distText, row.stateText, visibleMeta]
            .filter { !$0.isEmpty }
            .joined(separator: ", ")
    }

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 10) {
                RouteSign(no: row.vehicle.routeNo, region: row.vehicle.region, express: row.vehicle.express)

                VStack(alignment: .leading, spacing: 2) {
                    Text(row.title)
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    if !visibleMeta.isEmpty {
                        Text(visibleMeta)
                            .font(.system(size: 12))
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 8)

                VStack(alignment: .trailing, spacing: 2) {
                    if !row.distText.isEmpty {
                        Text(row.distText)
                            .font(.system(size: 20, weight: .bold).monospacedDigit())
                            .foregroundStyle(row.trend == .toward ? Tokens.accent : Tokens.fg)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                    }
                    if row.trend != nil || !row.stateText.isEmpty {
                        HStack(spacing: 3) {
                            if let trend = row.trend {
                                DgIconView(icon: trend == .toward ? .arrowUp : .arrowDown, size: 11)
                            }
                            if !row.stateText.isEmpty {
                                Text(row.stateText)
                                    .font(.system(size: 12, weight: row.trend == .toward ? .semibold : .regular))
                                    .lineLimit(1)
                            }
                        }
                        .foregroundStyle(row.trend == .toward ? Tokens.accent : Tokens.muted)
                    }
                }
            }
            .padding(.vertical, 7)
            .frame(minHeight: 52)
            .opacity(row.trend == .away ? 0.6 : 1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityText)
    }
}
