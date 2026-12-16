import SwiftUI
import UIKit

struct RouteView: View {
    let routeId: String
    var routeNo: String? = nil

    var body: some View {
        StoreLoader(make: { $0.routeStore(routeId: routeId, routeNo: routeNo) }) { routeStore in
            StoreLoader(make: { $0.rideStore(routeId: routeId) }) { rideStore in
                RouteContent(routeId: routeId, routeNo: routeNo, store: routeStore, rideStore: rideStore)
            }
        }
    }
}

private struct RouteContent: View {
    let routeId: String
    let routeNo: String?

    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var router: Router
    @EnvironmentObject private var favorites: Store<[Favorite]>
    @EnvironmentObject private var layers: Store<MapLayersUi>
    @EnvironmentObject private var mapModel: MapSceneModel
    @EnvironmentObject private var location: LocationModel
    @ObservedObject var store: Store<RouteUiState>
    @ObservedObject var rideStore: Store<RideUiState>

    @State private var observingLocation = false
    @State private var alarmSetTick = 0
    @State private var localDir: String?
    @State private var fitted = false
    @State private var requestedNotifAuth = false
    @State private var pushedRecent = false
    @State private var favDirty = false
    @State private var didInitialScroll = false
    /// Stop opened from an arrival row: highlighted like the near stop until the route closes.
    @State private var focusedBsId: String?
    @State private var routeMotion: MotionProviding?
    @State private var serviceOpenKey: String?

    // MARK: - Derived state

    private var effectiveRouteNo: String {
        if !store.state.routeNo.isEmpty { return store.state.routeNo }
        if let routeNo, !routeNo.isEmpty { return routeNo }
        return store.state.routeId
    }

    private var dirs: [String] {
        if !store.state.dirTabs.isEmpty { return store.state.dirTabs.map(\.dir) }
        return store.state.stopsByDir.keys.sorted()
    }

    private var activeDir: String? {
        if let d = store.state.dir { return d }
        if let localDir, dirs.contains(localDir) { return localDir }
        return dirs.first
    }

    private var activeStops: [RouteStop] {
        if let dir = activeDir, let list = store.state.stopsByDir[dir] { return list }
        return store.state.stops
    }

    private var isRidingPhase: Bool {
        rideStore.state.phase == .pick || rideStore.state.phase == .riding
    }

    private var showFollowBar: Bool {
        store.state.follow != nil || isRidingPhase
    }

    private var effectiveDirTabs: [DirTabUi] {
        if !store.state.dirTabs.isEmpty { return store.state.dirTabs }
        return dirs.map { dir in
            let dest = store.state.stopsByDir[dir]?.last?.name
            let title = dest.map { "\($0) 방면" } ?? (dir == "0" ? "정방향" : "역방향")
            let count = store.state.vehicles.filter { $0.moveDir == dir }.count
            return DirTabUi(dir: dir, title: title, count: count)
        }
    }

    private var branchChips: [Branch] {
        let list = store.state.branches
        guard list.count >= 2 else { return [] }
        if list.contains(where: { $0.id == "all" }) { return list }
        return [Branch(id: "all", routeTCd: nil, label: "전체")] + list
    }

    private var isFavorite: Bool {
        let no = effectiveRouteNo
        let inStore = favorites.state.contains { f in
            f.kind == .route && (
                (!no.isEmpty && (f.routeNo == no || f.id == "route:\(no)"))
                || f.id == "route-\(store.state.routeId)"
            )
        }
        return favDirty ? inStore : (inStore || store.state.isFavorite)
    }

    private var effectiveRows: [RouteRowUi] {
        if !store.state.rows.isEmpty { return store.state.rows }
        guard !activeStops.isEmpty else { return [] }
        let vehicleById = Dictionary(store.state.vehicles.map { ($0.id, $0) },
                                     uniquingKeysWith: { first, _ in first })
        var built: [RouteRowUi] = []
        for stop in activeStops {
            for vid in stop.vehiclesNext {
                if let v = vehicleById[vid] {
                    built.append(.bus(vehicle: v, followed: store.state.followedId == vid,
                                      passedBehind: stop.passed && store.state.followedId != vid,
                                      meta: v.stopLevel ? ["정류장 단위"] : ["실시간"], toMeText: nil))
                }
            }
            built.append(.stop(stop: stop, passed: stop.passed, nearMe: false,
                               rideTarget: rideStore.state.targetBsId != nil && stop.bsId == rideStore.state.targetBsId,
                               distText: nil))
            for vid in stop.vehiclesHere {
                if let v = vehicleById[vid] {
                    built.append(.bus(vehicle: v, followed: store.state.followedId == vid,
                                      passedBehind: stop.passed && store.state.followedId != vid,
                                      meta: v.stopLevel ? ["정류장 단위"] : ["실시간"], toMeText: nil))
                }
            }
        }
        return built
    }

    // MARK: - Body

    var body: some View {
        VStack(spacing: 0) {
            if showFollowBar {
                RouteFollowBar(
                    follow: store.state.follow,
                    region: store.state.region,
                    express: store.state.express,
                    ride: rideStore.state,
                    layers: layers.state,
                    isWide: router.wide,
                    onClose: { router.closeRoute() },
                    onUnfollow: { store.send(.followVehicle(nil)) },
                    onStartRide: startRideTapped,
                    onRidePick: { rideStore.send(.ridePick($0)) },
                    onRideConfirm: {
                        rideStore.send(.rideConfirm)
                        if layers.state[.rideAlert] { alarmSetTick += 1 }
                    },
                    onRideChangeTarget: { rideStore.send(.rideChangeTarget) },
                    onRideEnd: { rideStore.send(.rideEnd(message: $0)) }
                )
            } else {
                header
            }

            if rideStore.state.phase == .prompt {
                RidePromptBanner(
                    ride: rideStore.state,
                    routeNoFallback: effectiveRouteNo,
                    onAccept: acceptRidePrompt,
                    onDismiss: { rideStore.send(.rideDismiss) }
                )
            }

            if !isRidingPhase {
                messageBanner
                if !store.state.circular && effectiveDirTabs.count > 1 {
                    dirBar
                        .padding(.horizontal, 14)
                        .padding(.top, 6)
                }
                if let pin = store.state.nearPin {
                    RouteNearPinView(pin: pin) { openStop(bsId: pin.bsId) }
                        .padding(.horizontal, 14)
                        .padding(.top, 8)
                }
                if let strip = store.state.gapStrip {
                    RouteGapStripView(strip: strip)
                        .padding(.horizontal, 18)
                        .padding(.top, 10)
                }
                if !branchChips.isEmpty {
                    branchBar
                        .padding(.top, 4)
                }
                serviceOrClosedLine
            }

            listBody
        }
        .foregroundStyle(Tokens.fg)
        .onAppear {
            mapModel.follow = { id in
                store.send(.followVehicle(store.state.followedId == id ? nil : id))
            }
            mapModel.unfollow = {
                if store.state.followedId != nil { store.send(.followVehicle(nil)) }
            }
            routeMotion = env.backend.motionRoute(routeId: routeId)
            if !observingLocation {
                observingLocation = true
                location.beginObserving()
            }
            publish()
            recordRecentIfReady()
        }
        .onChange(of: store.state) { _, _ in
            publish()
            recordRecentIfReady()
        }
        .onChange(of: rideStore.state) { _, _ in
            publish()
        }
        .onChange(of: localDir) { _, _ in
            publish()
        }
        .onChange(of: rideStore.state.phase, initial: true) { _, phase in
            UIApplication.shared.isIdleTimerDisabled = (phase == .riding)
            let active = (phase == .pick || phase == .riding)
            location.setRideBackground(active)
            if !active { WidgetSync.endRide(routeId: routeId) }
        }
        .onChange(of: rideStore.state) { _, ride in
            if ride.phase == .riding {
                WidgetSync.trackRide(ride, routeId: store.state.routeId.isEmpty ? routeId : store.state.routeId,
                                     region: store.state.region, express: store.state.express)
            }
        }
        .onChange(of: rideStore.state.vibrate) { oldVal, newVal in
            if !oldVal && newVal {
                RideAlertFeedback.fire(targetName: rideStore.state.targetName)
            }
        }
        // 하차 알림을 건 순간: success. 알림이 울리는 순간(앱이 앞에 있을 때)은 경고 진동을 그대로 둔다 — 그게 알림 자체라서
        .sensoryFeedback(.success, trigger: alarmSetTick)
        .sensoryFeedback(.warning, trigger: rideStore.state.vibrate) { old, new in !old && new }
        .sensoryFeedback(.impact(weight: .light), trigger: isFavorite) { old, new in !old && new }
        .sensoryFeedback(.error, trigger: store.state.mode == .error) { old, new in !old && new }
        .onChange(of: location.fix) { _, fix in
            guard let fix else { return }
            store.send(.meMoved(lat: fix.lat, lng: fix.lng, accuracy: fix.accuracy))
            rideStore.send(.rideFix(lat: fix.lat, lng: fix.lng, accuracy: fix.accuracy))
        }
        .onChange(of: location.denied) { _, denied in
            if denied { store.send(.meLost) }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                if Task.isCancelled { break }
                rideStore.send(.rideTick)
            }
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            if observingLocation {
                observingLocation = false
                location.endObserving()
            }
            location.setRideBackground(false)
            WidgetSync.endRide(routeId: routeId)
            let curId = mapModel.route?.routeId
            guard curId == store.state.routeId || curId == routeId else { return }
            mapModel.route = nil
            mapModel.motion = nil
            mapModel.followedId = nil
            mapModel.followDragged = false
            mapModel.rideTargetBsId = nil
            mapModel.nearPinBsId = nil
            mapModel.follow = nil
            mapModel.unfollow = nil
        }
    }

    // MARK: - Header & controls

    private var headerSubtitle: String {
        let s = store.state
        if !s.subtitle.isEmpty { return s.subtitle }
        if !s.typeLabel.isEmpty { return s.typeLabel }
        if !s.title.isEmpty && s.title != s.routeNo { return s.title }
        return activeStops.last.map { "\($0.name) 방면" } ?? ""
    }

    private var headerStatus: String {
        let s = store.state
        if !s.statusText.isEmpty {
            return RouteStatusFilter.apply(s.statusText, layers: layers.state)
        }
        if s.loading || s.mode == .starting { return "조회 중" }
        let n = s.vehicles.count
        return n > 0 ? "버스 \(n)대 운행 중" : "운행 버스 없음"
    }

    private var header: some View {
        HStack(spacing: 4) {
            IconButton(
                icon: router.wide ? .close : .back,
                label: router.wide ? "노선 닫기" : "뒤로 돌아가기"
            ) { router.closeRoute() }

            RouteSign(
                no: effectiveRouteNo,
                region: store.state.region,
                express: store.state.express,
                size: .large
            )

            VStack(alignment: .leading, spacing: 2) {
                if !headerSubtitle.isEmpty {
                    Text(headerSubtitle)
                        .dgFont(.subhead, weight: .semibold)
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                }
                RouteLiveStatusLine(
                    text: headerStatus,
                    stale: store.state.statusStale
                )
            }
            .padding(.leading, 6)

            Spacer(minLength: 4)

            IconButton(
                icon: .star,
                label: "즐겨찾기",
                filled: isFavorite,
                tint: isFavorite ? Tokens.accent : Tokens.muted
            ) {
                favDirty = true
                favorites.send(.toggleRouteFavorite(
                    routeNo: effectiveRouteNo,
                    routeId: store.state.routeId.isEmpty ? routeId : store.state.routeId,
                    routeTCd: store.state.routeTCd ?? "",
                    dir: activeDir
                ))
            }
            .accessibilityAddTraits(isFavorite ? .isSelected : [])

            if !router.wide {
                IconButton(icon: .close, label: "노선 닫기") { router.clear() }
            }
        }
        .padding(.horizontal, 8)
        .frame(minHeight: 52)
    }

    @ViewBuilder
    private var messageBanner: some View {
        if let err = store.state.infoError, !err.isEmpty {
            Text(err)
                .dgFont(.caption)
                .foregroundStyle(Tokens.err)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.top, 4)
        } else if !store.state.message.isEmpty {
            Text(store.state.message)
                .dgFont(.caption)
                .foregroundStyle(store.state.mode == .error ? Tokens.err : Tokens.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.top, 4)
        }
    }

    private var dirBar: some View {
        SegmentBar(
            items: effectiveDirTabs.map { tab in
                SegmentBar<String>.Item(id: tab.dir, title: tab.title, count: "\(tab.count)대")
            },
            selection: activeDir
        ) { dir in
            localDir = dir
            store.send(.setDir(dir))
        }
    }

    private var branchBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(branchChips) { b in
                    let isAll = b.id == "all"
                    let on = isAll
                        ? (store.state.branchAll && store.state.listBranchId == nil)
                        : (!store.state.branchAll && store.state.listBranchId == b.id)
                    Button {
                        store.send(.setBranch(isAll ? nil : b.id))
                    } label: {
                        Text(b.label)
                            .dgFont(.footnote, weight: .semibold)
                            .foregroundStyle(on ? Tokens.onAccent : Tokens.fg)
                            .padding(.horizontal, 12)
                            .frame(minHeight: Tokens.chip)
                            .background(on ? Tokens.accent : Tokens.bg2, in: Capsule())
                            .frame(minHeight: Tokens.touch)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressableSmall)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, 14)
        }
    }

    @ViewBuilder
    private var serviceOrClosedLine: some View {
        if !store.state.closedLine.isEmpty {
            Text(store.state.closedLine)
                .dgFont(.caption)
                .foregroundStyle(Tokens.warn)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.top, 6)
        } else if !store.state.serviceLine.isEmpty {
            let rows = store.state.serviceRows
            let key = store.state.branchAll ? "all" : (store.state.listBranchId ?? "")
            let open = !rows.isEmpty && serviceOpenKey == key
            VStack(alignment: .leading, spacing: 2) {
                if rows.isEmpty {
                    Text(store.state.serviceLine)
                        .dgFont(.caption)
                        .foregroundStyle(Tokens.muted)
                } else {
                    Button {
                        serviceOpenKey = open ? nil : key
                    } label: {
                        HStack(spacing: 4) {
                            Text(store.state.serviceLine)
                                .dgFont(.caption)
                            DgIconView(icon: .chevronRight, size: 12)
                                .rotationEffect(.degrees(open ? -90 : 90))
                        }
                        .foregroundStyle(Tokens.muted)
                        .frame(minHeight: Tokens.touch, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressable)
                    .accessibilityAddTraits(open ? .isSelected : [])
                    if open {
                        ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                            Text(row)
                                .dgFont(.caption)
                                .foregroundStyle(Tokens.muted)
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14)
            .padding(.top, rows.isEmpty ? 6 : 0)
        }
    }

    // MARK: - Merged list / Ride pick list

    private var listBody: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if rideStore.state.phase == .pick && !rideStore.state.stops.isEmpty {
                        pickStopList
                    } else {
                        mergedRouteList
                    }
                }
                .padding(.horizontal, 10)
                .padding(.top, 8)
                .padding(.bottom, 20)
            }
            .onChange(of: effectiveRows.count, initial: true) { _, _ in applyRouteFocus(proxy) }
            .onChange(of: router.routeFocus) { _, _ in applyRouteFocus(proxy) }
            .onChange(of: effectiveRows.isEmpty, initial: true) { _, isEmpty in
                guard !isEmpty, !didInitialScroll else { return }
                if let targetId = initialScrollTargetId() {
                    didInitialScroll = true
                    proxy.scrollTo(targetId, anchor: .center)
                }
            }
        }
    }

    @ViewBuilder
    private var pickStopList: some View {
        let stops = rideStore.state.stops
        let start = min(max(0, rideStore.state.nextIndex), stops.count)
        let upcoming = Array(stops[start...])
        if upcoming.isEmpty {
            StateLine(text: "선택할 수 있는 정류장이 없어요")
        } else {
            ForEach(Array(upcoming.enumerated()), id: \.element.id) { idx, stop in
                let isTarget = rideStore.state.targetBsId != nil && stop.bsId == rideStore.state.targetBsId
                RouteStopRow(
                    stop: stop,
                    passed: false,
                    nearMe: false,
                    rideTarget: isTarget,
                    distText: nil,
                    isFirst: idx == 0,
                    isLast: idx == upcoming.count - 1,
                    pickMode: true
                ) {
                    if let bsId = stop.bsId {
                        rideStore.send(.ridePick(bsId))
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var mergedRouteList: some View {
        let rows = effectiveRows
        let firstStopId = rows.first(where: { if case .stop = $0 { return true }; return false })?.id
        let lastStopId = rows.last(where: { if case .stop = $0 { return true }; return false })?.id

        if !store.state.repNote.isEmpty {
            Text(store.state.repNote)
                .dgFont(.caption)
                .foregroundStyle(Tokens.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 6)
                .padding(.vertical, 6)
        }

        if rows.isEmpty {
            if let err = store.state.infoError, !err.isEmpty {
                StateLine(text: err)
            } else if store.state.loading || store.state.mode == .starting {
                StateLine(text: "조회 중…", loading: true)
            } else {
                StateLine(text: "정류장 정보 없음")
            }
        } else {
            ForEach(rows) { row in
                rowView(row, isFirstStop: row.id == firstStopId, isLastStop: row.id == lastStopId)
                    .id(row.id)
            }
        }
    }

    @ViewBuilder
    private func rowView(_ row: RouteRowUi, isFirstStop: Bool, isLastStop: Bool) -> some View {
        switch row {
        case .stop(let stop, let passed, let nearMe, let rideTarget, let distText):
            let isTarget = rideTarget || (rideStore.state.targetBsId != nil && stop.bsId == rideStore.state.targetBsId)
            let picking = rideStore.state.phase == .pick
            RouteStopRow(
                stop: stop,
                passed: passed,
                nearMe: nearMe || (stop.bsId != nil && stop.bsId == focusedBsId),
                rideTarget: isTarget,
                distText: distText,
                isFirst: isFirstStop,
                isLast: isLastStop,
                pickMode: picking
            ) {
                if picking {
                    if !passed, let bsId = stop.bsId { rideStore.send(.ridePick(bsId)) }
                } else if let bsId = stop.bsId {
                    openStop(bsId: bsId, lat: stop.lat, lng: stop.lng)
                }
            }
        case .bus(let vehicle, let followed, let passedBehind, let meta, let toMeText):
            RouteBusRow(
                vehicle: vehicle,
                followed: followed,
                passedBehind: passedBehind,
                meta: meta,
                toMeText: toMeText,
                layers: layers.state
            ) {
                store.send(.followVehicle(followed ? nil : vehicle.id))
            }
        case .forkHead(let key, let open, let label, let busCount):
            RouteForkHeadRow(key: key, open: open, label: label, busCount: busCount) {
                store.send(.toggleFork(key))
            }
        case .forkBranch(let label):
            RouteForkBranchRow(label: label)
        }
    }

    // MARK: - Actions & side effects

    private func startRideTapped() {
        guard let id = store.state.followedId, !id.isEmpty else { return }
        requestNotifAuthOnce()
        rideStore.send(.rideStart(vehicleId: id))
        mapModel.kick = FollowKick(keepZoom: false)
    }

    private func acceptRidePrompt() {
        requestNotifAuthOnce()
        rideStore.send(.rideAccept)
        mapModel.kick = FollowKick(keepZoom: false)
    }

    private func requestNotifAuthOnce() {
        guard !requestedNotifAuth else { return }
        requestedNotifAuth = true
        RideAlertFeedback.requestAuthorization()
    }

    private func openStop(bsId: String, lat: Double? = nil, lng: Double? = nil) {
        // Web `focusStop`: the follow is dropped, then the stop is centred at zoom 16 (in only).
        if store.state.followedId != nil { store.send(.followVehicle(nil)) }
        if let lat, let lng {
            router.focusMap(lat: lat, lng: lng, zoom: MapCamera.followMinZoom)
        } else if let coord = stopCoordinate(bsId: bsId) {
            router.focusMap(lat: coord.lat, lng: coord.lng, zoom: MapCamera.followMinZoom)
        }
        router.push(.stop(bsId))
    }

    private func stopCoordinate(bsId: String) -> (lat: Double, lng: Double)? {
        if let dir = activeDir, let hit = store.state.stopsByDir[dir]?.first(where: { $0.bsId == bsId }),
           let lat = hit.lat, let lng = hit.lng {
            return (lat, lng)
        }
        for list in store.state.stopsByDir.values {
            if let hit = list.first(where: { $0.bsId == bsId }), let lat = hit.lat, let lng = hit.lng {
                return (lat, lng)
            }
        }
        if let hit = store.state.stops.first(where: { $0.bsId == bsId }), let lat = hit.lat, let lng = hit.lng {
            return (lat, lng)
        }
        return nil
    }

    /// Web `anchorRouteStop`: scroll the list to the stop, highlight it, centre the map on it (once the rows are there).
    private func applyRouteFocus(_ proxy: ScrollViewProxy) {
        guard let focus = router.routeFocus, focus.routeId == routeId else { return }
        let hit = effectiveRows.first { row in
            if case .stop(let stop, _, _, _, _) = row { return stop.bsId == focus.bsId }
            return false
        }
        guard let hit else { return }
        router.routeFocus = nil
        didInitialScroll = true
        focusedBsId = focus.bsId
        proxy.scrollTo(hit.id, anchor: .center)
        let coord = (focus.lat != nil && focus.lng != nil) ? (lat: focus.lat!, lng: focus.lng!) : stopCoordinate(bsId: focus.bsId)
        guard let coord else { return }
        // After the route's own fit and the sheet's transition.
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 350_000_000)
            router.focusMap(lat: coord.lat, lng: coord.lng, zoom: MapCamera.followMinZoom)
        }
    }

    private func initialScrollTargetId() -> String? {
        for row in effectiveRows {
            if case .bus(_, let followed, _, _, _) = row, followed { return row.id }
        }
        for row in effectiveRows {
            if case .stop(_, _, let nearMe, let rideTarget, _) = row, nearMe || rideTarget { return row.id }
        }
        return nil
    }

    private func recordRecentIfReady() {
        guard !pushedRecent else { return }
        let no = store.state.routeNo.isEmpty ? (routeNo ?? "") : store.state.routeNo
        guard !no.isEmpty, no != routeId else { return }
        pushedRecent = true
        env.backend.recents.send(.pushRecent(.route(
            routeNo: no,
            routeId: store.state.routeId.isEmpty ? routeId : store.state.routeId,
            routeTCd: store.state.routeTCd
        )))
    }

    /// Hand the route to the shared Naver map (stops by tier, lines, buses, followed halo, motion, pins).
    private func publish() {
        let s = store.state
        var scene = RouteScene()
        scene.routeId = s.routeId.isEmpty ? routeId : s.routeId
        scene.activeDir = activeDir
        scene.stops = SceneBuilder.stopInputs(s.stopsByDir)
        let official = SceneBuilder.officialLines(s.lines, activeDir: activeDir)
        scene.lines = official.isEmpty ? SceneBuilder.fallbackLines(s.stopsByDir, activeDir: activeDir) : official
        let effFollow: String? = (isRidingPhase && !rideStore.state.vehicleId.isEmpty)
            ? rideStore.state.vehicleId
            : s.followedId
        scene.buses = SceneBuilder.buses(
            s.vehicles,
            followed: effFollow,
            activeDir: activeDir,
            circular: s.circular || dirs.count < 2
        )
        scene.followedId = effFollow
        scene.express = s.express

        mapModel.route = scene
        let motion = routeMotion ?? env.backend.motionRoute(routeId: routeId)
        routeMotion = motion
        if mapModel.motion !== motion { mapModel.motion = motion }
        if mapModel.followedId != effFollow { mapModel.followDragged = false }
        mapModel.followedId = effFollow
        mapModel.rideTargetBsId = rideStore.state.targetBsId
        mapModel.nearPinBsId = s.nearPin?.bsId

        if !fitted, !scene.stops.isEmpty {
            fitted = true
            let first = scene.stops.filter { $0.dir == (activeDir ?? "0") }
            mapModel.fitRoute(first.isEmpty ? scene.stops : first)
        }
    }
}
