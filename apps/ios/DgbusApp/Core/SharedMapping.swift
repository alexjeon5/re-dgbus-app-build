#if DGBUS_SHARED
import Foundation
import Shared

/// Pure value mappers between `Shared` Kotlin models and UI-side models in `Core/Models.swift`.
enum SharedMapping {
    static func nowMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000.0)
    }

    // MARK: Connection / Auth / Settings / Region

    static func map(_ s: Shared.ConnectionState) -> ConnectionState {
        switch onEnum(of: s) {
        case .connecting: return .connecting
        case .live: return .live
        case .polling: return .polling
        case .offline: return .offline
        case .updateRequired: return .updateRequired
        }
    }

    static func map(_ s: Shared.AuthState) -> AuthState {
        switch onEnum(of: s) {
        case .notRequired: return .notRequired
        case .needsLogin: return .needsLogin
        case .authenticated(let a): return .authenticated(expiresAt: a.expiresAt?.int64Value)
        case .expired: return .expired
        }
    }

    static func map(_ s: Shared.ServerId) -> ServerUi {
        switch s {
        case .test: return .test
        case .original: return .original
        }
    }

    static func unmap(_ s: ServerUi) -> Shared.ServerId {
        switch s {
        case .test: return .test
        case .original: return .original
        }
    }

    static func map(_ u: Shared.AppUpdate) -> AppUpdateUi {
        AppUpdateUi(versionName: u.versionName, notes: u.notes, ipaUrl: u.fileUrl, manifestUrl: u.manifestUrl)
    }

    static func map(_ s: Shared.ThemePref) -> ThemePref {
        switch s {
        case .system: return .system
        case .light: return .light
        case .dark: return .dark
        }
    }

    static func unmap(_ p: ThemePref) -> Shared.ThemePref {
        switch p {
        case .system: return .system
        case .light: return .light
        case .dark: return .dark
        }
    }

    static func map(_ c: Shared.CatalogStopUi) -> CatalogStopPos {
        CatalogStopPos(id: c.bsId, name: c.name, lat: c.lat, lng: c.lng)
    }

    static func map(_ l: Shared.MapLayers) -> MapLayersUi {
        var u = MapLayersUi()
        u[.stops] = l.stops; u[.names] = l.names; u[.nearby] = l.nearby; u[.followMe] = l.followMe
        u[.tail] = l.tail; u[.strip] = l.strip; u[.detect] = l.detect; u[.rideAlert] = l.rideAlert
        u[.cluster] = l.cluster; u[.stopHi] = l.stopHi; u[.expressHi] = l.expressHi
        u[.approachSort] = l.approachSort; u[.vehType] = l.vehType; u[.showVno] = l.showVno
        u[.showSpeed] = l.showSpeed; u[.showNextBus] = l.showNextBus; u[.showNextStop] = l.showNextStop
        u[.showStopNo] = l.showStopNo; u[.showLiveTime] = l.showLiveTime; u[.showAway] = l.showAway
        return u
    }

    static func unmap(_ k: LayerKeyUi) -> Shared.LayerKey {
        switch k {
        case .stops: return .stops
        case .names: return .names
        case .nearby: return .nearby
        case .followMe: return .followMe
        case .tail: return .tail
        case .strip: return .strip
        case .detect: return .detect
        case .rideAlert: return .rideAlert
        case .cluster: return .cluster
        case .stopHi: return .stopHi
        case .expressHi: return .expressHi
        case .approachSort: return .approachSort
        case .vehType: return .vehType
        case .showVno: return .showVno
        case .showSpeed: return .showSpeed
        case .showNextBus: return .showNextBus
        case .showNextStop: return .showNextStop
        case .showStopNo: return .showStopNo
        case .showLiveTime: return .showLiveTime
        case .showAway: return .showAway
        }
    }

    static func map(_ r: Shared.Region) -> Region {
        switch r {
        case .daegu: return .daegu
        case .gyeongsan: return .gyeongsan
        case .yeongcheon: return .yeongcheon
        case .unknown: return .unknown
        }
    }

    static func unmap(_ r: Region) -> Shared.Region {
        switch r {
        case .daegu: return .daegu
        case .gyeongsan: return .gyeongsan
        case .yeongcheon: return .yeongcheon
        case .unknown: return .unknown
        }
    }

    static func map(_ s: Shared.FavSort) -> FavSortUi {
        switch s {
        case .near: return .near
        case .custom: return .custom
        }
    }

    static func unmap(_ s: FavSortUi) -> Shared.FavSort {
        switch s {
        case .near: return .near
        case .custom: return .custom
        }
    }

    static func map(_ m: Shared.LiveMode) -> LiveModeUi {
        switch m {
        case .precise: return .precise
        case .fallback: return .fallback
        case .stop: return .stop
        case .partial: return .partial
        case .starting: return .starting
        case .error: return .error
        case .zoom: return .zoom
        case .unknown: return .unknown
        }
    }

    static func map(_ s: Shared.AroundSource) -> AroundSourceUi {
        switch s {
        case .none: return .none
        case .me: return .me
        case .map: return .map
        }
    }

    static func map(_ t: Shared.Trend?) -> TrendUi? {
        guard let t else { return nil }
        switch t {
        case .toward: return .toward
        case .away: return .away
        }
    }

    static func map(_ k: Shared.SeqKind?) -> SeqKind? {
        guard let k else { return nil }
        switch k {
        case .at: return .at
        case .next: return .next
        }
    }

    static func map(_ p: Shared.RidePhase) -> RidePhaseUi {
        switch p {
        case .idle: return .idle
        case .prompt: return .prompt
        case .pick: return .pick
        case .riding: return .riding
        }
    }

    static func map(_ k: Shared.NoticeKind) -> NoticeKindUi {
        switch k {
        case .alert: return .alert
        case .prompt: return .prompt
        case .toast: return .toast
        case .update: return .update
        case .status: return .status
        }
    }

    // MARK: Favorites, Recents, Notices

    static func map(_ f: Shared.Favorite) -> Favorite {
        Favorite(
            id: f.id,
            kind: f.kind == .route ? .route : .stop,
            name: f.title,
            region: map(f.region),
            routeNo: f.routeNo ?? f.subtitle,
            bsId: f.bsId,
            alias: f.alias,
            routes: f.routes,
            lat: f.lat?.doubleValue,
            lng: f.lng?.doubleValue,
            routeTCd: f.routeTCd,
            dir: f.dir,
            routeId: f.routeId
        )
    }

    static func unmap(_ f: Favorite) -> Shared.Favorite {
        Shared.Favorite(
            id: f.id,
            kind: f.kind == .route ? .route : .stop,
            title: f.name,
            subtitle: f.routeNo,
            region: unmap(f.region),
            bsId: f.bsId,
            alias: f.alias,
            routes: f.routes,
            lat: f.lat.map { KotlinDouble(double: $0) },
            lng: f.lng.map { KotlinDouble(double: $0) },
            routeNo: f.routeNo,
            routeTCd: f.routeTCd,
            dir: f.dir,
            routeId: f.routeId
        )
    }

    static func map(_ item: Shared.RecentItem) -> RecentUi {
        switch onEnum(of: item) {
        case .stop(let s):
            return .stop(bsId: s.bsId, name: s.bsNm)
        case .route(let r):
            return .route(routeNo: r.routeNo, routeId: r.routeId, routeTCd: r.routeTCd)
        }
    }

    static func unmap(_ item: RecentUi) -> Shared.RecentItem {
        switch item {
        case .stop(let bsId, let name):
            return RecentItemStop(bsId: bsId, bsNm: name)
        case .route(let routeNo, let routeId, let routeTCd):
            return RecentItemRoute(routeNo: routeNo, routeId: routeId, routeTCd: routeTCd)
        }
    }

    static func map(_ n: Shared.Notice) -> NoticeUi {
        NoticeUi(
            kind: map(n.kind),
            key: n.key,
            text: n.text,
            sub: n.sub,
            actions: n.actions
        )
    }

    // MARK: Vehicles & Arrivals

    /// Exact mirror of shared `VehicleUi.ageSec(nowMs)` (KST `gpsTm` "HHMMSS").
    static func ageSec(gpsTm: String?, stopLevel: Bool, nowMs: Int64) -> Int? {
        if stopLevel { return nil }
        guard let t = gpsTm, t.count >= 6 else { return nil }
        let idx2 = t.index(t.startIndex, offsetBy: 2)
        let idx4 = t.index(t.startIndex, offsetBy: 4)
        let idx6 = t.index(t.startIndex, offsetBy: 6)
        guard let h = Int64(t[t.startIndex..<idx2]),
              let m = Int64(t[idx2..<idx4]),
              let s = Int64(t[idx4..<idx6]) else { return nil }
        let daySec: Int64 = 86_400
        let kstOffsetSec: Int64 = 9 * 3_600
        let fix = h * 3_600 + m * 60 + s
        let nowSec = floorMod(Int64(floor(Double(nowMs) / 1000.0)) + kstOffsetSec, daySec)
        let age = floorMod(nowSec - fix, daySec)
        return age > daySec / 2 ? nil : Int(age)
    }

    private static func floorMod(_ a: Int64, _ b: Int64) -> Int64 {
        ((a % b) + b) % b
    }

    /// Exact mirror of shared `VehicleUi.freshness(nowMs)`: <=10s live, <=30s delayed, else lost.
    static func freshness(ageSec: Int?, stopLevel: Bool) -> FreshnessUi {
        if stopLevel { return .stopLevel }
        guard let age = ageSec else { return .live }
        if age <= 10 { return .live }
        if age <= 30 { return .delayed }
        return .lost
    }

    /// Exact mirror of shared `VehicleUi.markerLabel()`.
    static func markerLabel(plate: String, vhcNo: String?, lowFloor: Bool) -> String {
        let base = plate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? (vhcNo ?? "") : plate
        return base + (lowFloor ? " 저상" : "")
    }

    static func map(_ v: Shared.VehicleUi, nowMs: Int64 = nowMs()) -> VehiclePos {
        let stopLevel = v.basis == .stopLevel
        let low = v.lowFloor?.boolValue ?? false
        let age = ageSec(gpsTm: v.gpsTm, stopLevel: stopLevel, nowMs: nowMs)
        let fresh = freshness(ageSec: age, stopLevel: stopLevel)
        let chunks = v.chunks.map { c in
            TrackChunkUi(
                posNo: Int(c.posNo),
                speedKmh: c.speedKmh?.doubleValue,
                points: c.points.map { MapPoint(lat: $0.lat, lng: $0.lng) }
            )
        }
        return VehiclePos(
            id: v.id,
            routeNo: v.routeNo,
            region: map(v.region),
            express: v.express,
            lowFloor: low,
            lat: v.lat?.doubleValue,
            lng: v.lng?.doubleValue,
            plate: v.plate,
            moveDir: v.moveDir,
            seqKind: map(v.seqKind),
            stopBsId: v.stopBsId,
            heading: v.heading?.doubleValue,
            gpsTm: v.gpsTm,
            routeId: v.routeId,
            stopLevel: stopLevel,
            speedKmh: v.speedKmh?.doubleValue,
            model: v.model,
            modelYear: v.modelYear?.intValue,
            dirLabel: v.dirLabel,
            dstBsNm: v.dstBsNm,
            routeTCd: v.routeTCd,
            approaching: v.approaching?.boolValue,
            distM: v.distM?.intValue,
            seq: v.seq?.intValue,
            vhcNo: v.vhcNo,
            chunks: chunks,
            stopPos: v.stopPos.map { MapPoint(lat: $0.lat, lng: $0.lng) },
            freshness: fresh,
            ageSec: age,
            markerLabel: markerLabel(plate: v.plate, vhcNo: v.vhcNo, lowFloor: low)
        )
    }

    static func map(_ a: Shared.ArrivalUi, bsId: String, index: Int) -> Arrival {
        // An estimate from the stop position is never shown as an official arrival time.
        let eta = (a.estimated && a.minutes != nil) ? "약 " + a.etaText : a.etaText
        return Arrival(
            id: "\(bsId)-\(a.routeId ?? a.routeLabel)-\(index)",
            routeId: a.routeId ?? a.routeLabel,
            routeNo: a.routeLabel,
            region: map(a.region),
            express: a.express,
            lowFloor: a.lowFloor?.boolValue ?? false,
            destination: a.direction ?? "",
            minutesText: eta,
            stopsLeftText: a.stopsLeftText,
            ended: a.serviceEnded,
            estimated: a.estimated,
            preDeparture: a.preDeparture,
            minutes: a.minutes?.intValue,
            moveDir: a.moveDir
        )
    }

    static func map(_ n: Shared.NearbyStopUi) -> StopSummary {
        StopSummary(id: n.bsId, name: n.name, region: .unknown, lat: n.lat, lng: n.lng, distanceText: n.distText)
    }

    /// Nearby bus as a legacy list row: distance instead of an arrival time.
    static func nearbyRow(_ v: Shared.VehicleUi) -> Arrival {
        let text: String
        if let d = v.distM?.intValue {
            text = d >= 1000 ? String(format: "%.1fkm", Double(d) / 1000.0) : "\(d)m"
        } else {
            text = "—"
        }
        return Arrival(
            id: "near-" + v.id,
            routeId: v.routeId ?? v.routeNo,
            routeNo: v.routeNo,
            region: map(v.region),
            express: v.express,
            lowFloor: v.lowFloor?.boolValue ?? false,
            destination: v.dirLabel ?? "",
            minutesText: text,
            stopsLeftText: v.approaching?.boolValue == true ? "접근 중" : "",
            ended: false
        )
    }

    // MARK: Home

    static func map(_ r: Shared.AroundRowUi, nowMs: Int64) -> AroundRow {
        AroundRow(
            vehicle: map(r.vehicle, nowMs: nowMs),
            trend: map(r.trend),
            distText: r.distText,
            stateText: r.stateText,
            title: r.title,
            meta: r.meta
        )
    }

    static func map(_ c: Shared.StopCardUi) -> StopCard {
        StopCard(
            favoriteId: c.favoriteId,
            bsId: c.bsId,
            title: c.title,
            subtitle: c.subtitle,
            arrivals: c.arrivals.enumerated().map { map($1, bsId: c.bsId, index: $0) },
            loading: c.loading,
            error: c.error
        )
    }

    static func map(_ s: Shared.HomeUiState, extras: Shared.HomeExtras, nowMs: Int64 = nowMs()) -> HomeUiState {
        let cards = s.favoriteCards.map { map($0) }
        var favArrivals: [String: [Arrival]] = [:]
        for card in cards where !card.favoriteId.isEmpty {
            favArrivals[card.favoriteId] = card.arrivals
        }
        return HomeUiState(
            vehicles: s.vehicles.map { map($0, nowMs: nowMs) },
            nearbyStops: s.nearbyStops.map { map($0) },
            nearbyArrivals: s.vehicles.map { nearbyRow($0) },
            favoriteArrivals: favArrivals,
            loading: s.mode == .starting,
            zoomed: s.zoom,
            mode: map(s.mode),
            message: s.message,
            refreshing: s.refreshing,
            aroundSource: map(s.aroundSource),
            aroundMessage: s.aroundMessage,
            title: s.title,
            rows: s.rows.map { map($0, nowMs: nowMs) },
            paused: s.paused,
            clamped: s.clamped,
            clampedRadiusKm: s.clampedRadiusKm?.doubleValue,
            favoriteCards: cards,
            nearChips: s.nearChips.map { map($0) },
            selectedNearBsId: s.selectedNearBsId,
            nearCard: extras.nearCard.map { map($0) },
            budgetWarn: s.budgetWarn,
            countText: extras.countText,
            awayNote: extras.awayNote,
            emptyText: extras.emptyText,
            radius: s.radius?.intValue
        )
    }

    // MARK: Route

    static func map(_ st: Shared.RouteStopUi) -> RouteStop {
        let seq = Int(st.seq)
        return RouteStop(
            id: "\(seq)-\(st.bsId ?? "")",
            bsId: st.bsId,
            seq: seq,
            name: st.name,
            passed: st.passed,
            vehicleHere: st.vehicleHere,
            vehicleNext: st.vehicleNext,
            vehiclesHere: st.hereIds,
            vehiclesNext: st.nextIds,
            lat: st.lat,
            lng: st.lng
        )
    }

    static func map(_ row: Shared.RouteListRowUi, nowMs: Int64) -> RouteRowUi {
        switch onEnum(of: row) {
        case .stop(let r):
            return .stop(
                stop: map(r.stop),
                passed: r.passed,
                nearMe: r.nearMe,
                rideTarget: r.rideTarget,
                distText: r.distText
            )
        case .bus(let r):
            return .bus(
                vehicle: map(r.vehicle, nowMs: nowMs),
                followed: r.followed,
                passedBehind: r.passedBehind,
                meta: r.meta,
                toMeText: r.toMeText
            )
        case .forkHead(let r):
            return .forkHead(
                key: r.key,
                open: r.open,
                label: r.label,
                busCount: Int(r.busCount)
            )
        case .forkBranch(let r):
            return .forkBranch(label: r.label)
        }
    }

    static func map(_ s: Shared.RouteUiState, isFavorite: Bool, nowMs: Int64 = nowMs()) -> RouteUiState {
        let routeNo = s.routeNo.isEmpty ? (s.vehicles.first?.routeNo ?? "") : s.routeNo
        let branches: [Branch] = s.branches.count >= 2
            ? [Branch(id: "all", routeTCd: nil, label: "전체")] + s.branches.map { b in
                let fallback = routeNo.isEmpty ? b.routeId : routeNo
                return Branch(
                    id: b.routeId,
                    routeTCd: b.routeTCd,
                    label: b.label.isEmpty ? fallback : b.label,
                    express: b.express
                )
            }
            : []
        let stopsByDir: [String: [RouteStop]] = s.stops.mapValues { list in list.map { map($0) } }
        let activeStops = s.dir.flatMap { stopsByDir[$0] }
            ?? stopsByDir.keys.sorted().first.flatMap { stopsByDir[$0] }
            ?? []
        return RouteUiState(
            routeId: s.routeId,
            routeNo: routeNo,
            region: map(s.region),
            express: s.express,
            title: "",
            branches: branches,
            selectedBranch: s.routeTCd,
            stopsByDir: stopsByDir,
            stops: activeStops,
            vehicles: s.vehicles.map { map($0, nowMs: nowMs) },
            followedId: s.followedId,
            loading: s.mode == .starting,
            lines: s.lines.mapValues { parts in
                parts.map { part in part.map { MapPoint(lat: $0.lat, lng: $0.lng) } }
            },
            subtitle: s.subtitle,
            statusText: s.statusText,
            statusStale: s.statusStale,
            typeLabel: s.typeLabel,
            circular: s.circular,
            rows: s.rows.map { map($0, nowMs: nowMs) },
            dir: s.dir,
            dirTabs: s.dirTabs.map { DirTabUi(dir: $0.dir, title: $0.title, count: Int($0.count)) },
            serviceLine: s.serviceLine,
            serviceRows: s.serviceRows,
            closedLine: s.closedLine,
            repNote: s.repNote,
            nearPin: s.nearPin.map {
                NearPinUi(label: $0.label, stopName: $0.stopName, meta: $0.meta,
                          eta: $0.eta, pre: $0.pre, bsId: $0.bsId)
            },
            gapStrip: s.gapStrip.map {
                GapStripUi(
                    startName: $0.startName,
                    endName: $0.endName,
                    busFractions: $0.busFractions.map { $0.doubleValue },
                    meFraction: $0.meFraction?.doubleValue
                )
            },
            follow: s.follow.map {
                FollowBarUi(
                    routeNo: $0.routeNo,
                    title: $0.title,
                    status: $0.status,
                    stale: $0.stale,
                    detail: $0.detail,
                    toMe: $0.toMe,
                    vehLine: $0.vehLine,
                    canRide: $0.canRide
                )
            },
            branchAll: s.branchAll,
            listBranchId: s.listBranchId,
            routeTCd: s.routeTCd,
            mode: map(s.mode),
            message: s.message,
            infoError: s.infoError,
            isFavorite: isFavorite
        )
    }

    // MARK: Stop

    static func map(_ b: Shared.BusLineUi) -> BusLineUi {
        BusLineUi(
            gapText: b.gapText,
            text: b.text,
            lowFloor: b.lowFloor?.boolValue,
            vehicleNo: b.vehicleNo
        )
    }

    static func map(_ t: Shared.TimeCellUi) -> TimeCellUi {
        TimeCellUi(
            gapText: t.gapText,
            text: t.text,
            estimated: t.estimated,
            preDeparture: t.preDeparture,
            departClock: t.departClock
        )
    }

    static func map(_ r: Shared.ArrivalRowUi) -> ArrivalRowUi {
        ArrivalRowUi(
            routeId: r.routeId,
            moveDir: r.moveDir,
            label: r.label,
            front: r.front.map { map($0) },
            rear: r.rear.map { map($0) },
            t1: map(r.t1),
            t2: map(r.t2),
            ended: r.ended,
            closed: r.closed
        )
    }

    static func map(_ g: Shared.ArrivalGroupUi) -> ArrivalGroupUi {
        ArrivalGroupUi(
            routeNo: g.routeNo,
            routeTCd: g.routeTCd,
            express: g.express,
            head: map(g.head),
            children: g.children.map { map($0) },
            open: g.open
        )
    }

    static func map(_ b: Shared.CurRouteBlockUi) -> CurRouteBlockUi {
        CurRouteBlockUi(
            title: b.title,
            buses: b.buses.map { map($0) },
            trackIndex: b.trackIndex?.intValue,
            trackLength: Int(b.trackLength),
            followVehicleId: b.followVehicleId,
            reverseDir: b.reverseDir
        )
    }

    static func map(_ s: Shared.StopUiState, isFavorite: Bool) -> StopUiState {
        StopUiState(
            bsId: s.bsId,
            name: s.name ?? "",
            region: s.arrivals.first.map { map($0.region) } ?? .unknown,
            arrivals: s.arrivals.enumerated().map { map($1, bsId: s.bsId, index: $0) },
            lat: s.lat?.doubleValue,
            lng: s.lng?.doubleValue,
            loading: !s.loaded,
            opposite: s.opposite.map { map($0) },
            wincId: s.wincId,
            currentBlock: s.currentBlock.map { map($0) },
            groups: s.groups.map { map($0) },
            listLabel: s.listLabel,
            footer: s.footer,
            refreshing: s.refreshing,
            arrivalError: s.arrivalError,
            isFavorite: isFavorite
        )
    }

    // MARK: Search

    static func map(_ s: Shared.SearchUiState) -> SearchUiState {
        SearchUiState(
            query: s.query,
            routes: s.routes.map {
                RouteHit(
                    id: $0.id,
                    routeNo: $0.title,
                    region: map($0.region),
                    express: $0.express,
                    title: $0.subtitle ?? $0.title,
                    routeTCd: $0.routeTCd,
                    branchLabel: $0.branchLabel,
                    roundTrip: $0.roundTrip,
                    startName: $0.startName,
                    endName: $0.endName,
                    typeLabel: $0.typeLabel
                )
            },
            stops: s.stops.map {
                StopSummary(
                    id: $0.id,
                    name: $0.title,
                    region: map($0.region),
                    lat: $0.lat?.doubleValue,
                    lng: $0.lng?.doubleValue,
                    distanceText: $0.subtitle ?? "",
                    wincId: $0.wincId,
                    routesText: $0.routesText
                )
            },
            searching: s.searching,
            error: s.error
        )
    }

    // MARK: Ride

    static func map(_ s: Shared.RideUiState) -> RideUiState {
        RideUiState(
            phase: map(s.phase),
            vehicleId: s.vehicleId,
            routeNo: s.routeNo,
            targetBsId: s.targetBsId,
            targetName: s.targetName,
            nextStopName: s.nextStopName,
            stopsLeft: s.stopsLeft?.intValue,
            recents: s.recents.map { StopRefUi(bsId: $0.bsId, name: $0.name) },
            note: s.note,
            alerted: s.alerted,
            stops: s.stops.map { map($0) },
            nextIndex: Int(s.nextIndex),
            vehicleLabel: s.vehicleLabel,
            vibrate: s.vibrate
        )
    }
}
#endif
