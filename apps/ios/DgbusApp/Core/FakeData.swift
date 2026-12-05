import Foundation

/// Realistic sample data used by `FakeBackend` for SwiftUI previews and builds without `Shared.xcframework`.
enum FakeData {
    static let stops: [StopSummary] = [
        StopSummary(id: "7001", name: "반월당", region: .daegu, lat: 35.8656, lng: 128.5934, distanceText: "120m",
                    wincId: "02145", routesText: "경유 401, 급행1, 순환2"),
        StopSummary(id: "gs-12", name: "경산시청", region: .gyeongsan, lat: 35.8251, lng: 128.7415, distanceText: "310m",
                    wincId: "14012", routesText: "경유 800, 990"),
        StopSummary(id: "7002", name: "칠곡운암역", region: .daegu, lat: 35.9308, lng: 128.5553, distanceText: "6.8km",
                    wincId: "05102", routesText: "경유 401, 724"),
        StopSummary(id: "7003", name: "칠곡경대병원", region: .daegu, lat: 35.9565, lng: 128.5637, distanceText: "9.5km",
                    wincId: "05211", routesText: "경유 401, 급행3"),
        StopSummary(id: "7004", name: "북구청", region: .daegu, lat: 35.8858, lng: 128.5829, distanceText: "2.3km",
                    wincId: "03118", routesText: "경유 401, 순환2"),
        StopSummary(id: "7005", name: "대구역", region: .daegu, lat: 35.8760, lng: 128.5961, distanceText: "1.2km",
                    wincId: "02001", routesText: "경유 401, 급행1, 순환2"),
        StopSummary(id: "7006", name: "계명대", region: .daegu, lat: 35.8558, lng: 128.4882, distanceText: "8.9km",
                    wincId: "06310", routesText: "경유 401, 503"),
    ]

    static let catalogStops: [CatalogStopPos] = stops.compactMap { s in
        guard let lat = s.lat, let lng = s.lng else { return nil }
        return CatalogStopPos(id: s.id, name: s.name, lat: lat, lng: lng)
    }

    static let routes: [RouteHit] = [
        RouteHit(id: "401", routeNo: "401", region: .daegu, express: false, title: "칠곡 ↔ 계명대",
                 routeTCd: "2", branchLabel: "본선", roundTrip: false, startName: "칠곡운암역", endName: "계명대", typeLabel: "간선"),
        RouteHit(id: "ex1", routeNo: "급행1", region: .daegu, express: true, title: "성서 ↔ 동대구",
                 routeTCd: "1", branchLabel: "", roundTrip: false, startName: "성서", endName: "동대구역", typeLabel: "급행"),
        RouteHit(id: "c2", routeNo: "순환2", region: .daegu, express: false, title: "대구역 순환",
                 routeTCd: "4", branchLabel: "", roundTrip: false, startName: "대구역", endName: "대구역", typeLabel: "순환"),
        RouteHit(id: "gs800", routeNo: "800", region: .gyeongsan, express: false, title: "경산 ↔ 대구",
                 routeTCd: "G", branchLabel: "", roundTrip: false, startName: "경산시청", endName: "반월당", typeLabel: "경산"),
        RouteHit(id: "yc100", routeNo: "100", region: .yeongcheon, express: false, title: "영천시내 순환",
                 routeTCd: "Y", branchLabel: "", roundTrip: true, startName: "영천역", endName: "영천역", typeLabel: "영천"),
    ]

    static let favorites: [Favorite] = [
        Favorite(id: "7001", kind: .stop, name: "반월당", region: .daegu, routeNo: nil,
                 bsId: "7001", alias: "회사 앞", routes: ["401", "급행1"], lat: 35.8656, lng: 128.5934),
        Favorite(id: "gs-12", kind: .stop, name: "경산시청", region: .gyeongsan, routeNo: nil,
                 bsId: "gs-12", alias: "", routes: [], lat: 35.8251, lng: 128.7415),
        Favorite(id: "route:100", kind: .route, name: "100", region: .yeongcheon, routeNo: "100",
                 routeTCd: "Y", dir: "0", routeId: "yc100"),
    ]

    static let recents: [RecentUi] = [
        .route(routeNo: "401", routeId: "401", routeTCd: "2"),
        .stop(bsId: "7001", name: "반월당"),
        .route(routeNo: "급행1", routeId: "ex1", routeTCd: "1"),
    ]

    static func arrival(
        _ id: String,
        routeId: String,
        low: Bool = true,
        to dest: String,
        _ min: String,
        _ left: String,
        estimated: Bool = false,
        preDeparture: Bool = false,
        minutes: Int? = nil
    ) -> Arrival {
        let r = routes.first { $0.id == routeId } ?? routes[0]
        return Arrival(
            id: id,
            routeId: r.id,
            routeNo: r.routeNo,
            region: r.region,
            express: r.express,
            lowFloor: low,
            destination: dest,
            minutesText: min,
            stopsLeftText: left,
            ended: min == "운행종료",
            estimated: estimated,
            preDeparture: preDeparture,
            minutes: minutes
        )
    }

    static let arrivalsA: [Arrival] = [
        arrival("a1", routeId: "401", to: "계명대 방면", "3분", "2정거장 전", minutes: 3),
        arrival("a2", routeId: "ex1", low: false, to: "동대구 방면", "7분", "5정거장 전", minutes: 7),
        arrival("a3", routeId: "c2", to: "대구역 방면", "곧 도착", "1정거장 전", minutes: 1),
        arrival("a4", routeId: "gs800", to: "경산 방면", "약 11분", "6정거장 전", estimated: true, minutes: 11),
    ]

    static let arrivalsB: [Arrival] = [
        arrival("g1", routeId: "gs800", to: "반월당 방면", "9분", "4정거장 전", minutes: 9),
        arrival("g2", routeId: "yc100", low: false, to: "영천역 방면", "14:45 출발", "기점 출발 전", preDeparture: true, minutes: 18),
    ]

    static let homeVehicles: [VehiclePos] = [
        VehiclePos(
            id: "v1", routeNo: "401", region: .daegu, express: false, lowFloor: true,
            lat: 35.8664, lng: 128.5950, plate: "4102", moveDir: "0", seqKind: .next, stopBsId: "7001",
            heading: 215, gpsTm: "142002", routeId: "401", stopLevel: false, speedKmh: 28,
            model: "일렉시티", modelYear: 2023, dirLabel: "계명대 방면", dstBsNm: "반월당",
            routeTCd: "2", approaching: true, distM: 180, seq: 4, vhcNo: "대구70자4102",
            chunks: [TrackChunkUi(posNo: 1, speedKmh: 28, points: [MapPoint(lat: 35.8672, lng: 128.5956), MapPoint(lat: 35.8664, lng: 128.5950)])],
            freshness: .live, ageSec: 3, markerLabel: "4102 저상"
        ),
        VehiclePos(
            id: "v2", routeNo: "급행1", region: .daegu, express: true, lowFloor: false,
            lat: 35.8642, lng: 128.5912, plate: "7318", moveDir: "0", seqKind: .at, stopBsId: "7005",
            heading: 82, gpsTm: "141955", routeId: "ex1", stopLevel: false, speedKmh: 0,
            model: "유니버스", modelYear: 2022, dirLabel: "동대구 방면", dstBsNm: "대구역",
            routeTCd: "1", approaching: true, distM: 290, seq: 3, vhcNo: "대구70자7318",
            freshness: .live, ageSec: 9, markerLabel: "7318"
        ),
        VehiclePos(
            id: "v3", routeNo: "800", region: .gyeongsan, express: false, lowFloor: true,
            lat: 35.8691, lng: 128.5978, plate: "9041", moveDir: "1", seqKind: .next, stopBsId: "gs-12",
            heading: 120, gpsTm: "141948", routeId: "gs800", stopLevel: false, speedKmh: 36,
            model: "뉴슈퍼에어로시티", modelYear: 2021, dirLabel: "경산 방면", dstBsNm: "경산시청",
            routeTCd: "G", approaching: false, distM: 460, seq: 2, vhcNo: "경북70자9041",
            freshness: .delayed, ageSec: 17, markerLabel: "9041 저상"
        ),
    ]

    static func homeCards(from favs: [Favorite]) -> [StopCard] {
        favs.filter { $0.kind == .stop }.map { f in
            let bsId = f.bsId ?? (f.id.hasPrefix("stop-") ? String(f.id.dropFirst(5)) : f.id)
            let base = bsId == "gs-12" ? arrivalsB : arrivalsA
            let filtered = f.routes.isEmpty ? base : base.filter { f.routes.contains($0.routeNo) }
            return StopCard(
                favoriteId: f.id,
                bsId: bsId,
                title: f.alias.isEmpty ? f.name : f.alias,
                subtitle: f.routes.isEmpty ? "전체 노선" : f.routes.joined(separator: " · "),
                arrivals: filtered,
                loading: false,
                error: nil
            )
        }
    }

    static func home(favorites favs: [Favorite] = favorites, selectedNearBsId: String? = "7001") -> HomeUiState {
        let cards = homeCards(from: favs)
        var favArrivals: [String: [Arrival]] = [:]
        for card in cards { favArrivals[card.favoriteId] = card.arrivals }
        let chips = Array(stops.prefix(3))
        let selId = selectedNearBsId ?? chips.first?.id
        let selStop = chips.first { $0.id == selId }
        let nearCard = selStop.map { s in
            StopCard(
                favoriteId: "",
                bsId: s.id,
                title: s.name,
                subtitle: "전체 노선",
                arrivals: s.id == "gs-12" ? arrivalsB : arrivalsA,
                loading: false,
                error: nil
            )
        }
        let rows: [AroundRow] = [
            AroundRow(vehicle: homeVehicles[0], trend: .toward, distText: "180m", stateText: "다가오는 중",
                      title: "계명대 방면", meta: ["4102", "저상", "28km/h", "다음 반월당"]),
            AroundRow(vehicle: homeVehicles[1], trend: .toward, distText: "290m", stateText: "정차",
                      title: "동대구 방면", meta: ["7318", "다음 대구역"]),
            AroundRow(vehicle: homeVehicles[2], trend: .away, distText: "460m", stateText: "멀어지는 중",
                      title: "경산 방면", meta: ["9041", "저상", "36km/h"]),
        ]
        return HomeUiState(
            vehicles: homeVehicles,
            nearbyStops: chips,
            nearbyArrivals: arrivalsA,
            favoriteArrivals: favArrivals,
            loading: false,
            zoomed: false,
            mode: .precise,
            message: "",
            refreshing: false,
            aroundSource: .me,
            aroundMessage: "",
            title: "내 주변",
            rows: rows,
            paused: false,
            clamped: false,
            clampedRadiusKm: nil,
            favoriteCards: cards,
            nearChips: chips,
            selectedNearBsId: selId,
            nearCard: nearCard,
            budgetWarn: false,
            countText: "\(rows.count)대",
            awayNote: "",
            emptyText: "",
            radius: 500
        )
    }

    static func route(
        _ id: String,
        routeNo: String? = nil,
        dir: String = "0",
        followedId: String? = "v1",
        forkOpen: Set<String> = [],
        branchAll: Bool = true,
        listBranchId: String? = nil,
        isFavorite: Bool = false,
        rideTargetBsId: String? = nil,
        showNearPin: Bool = true
    ) -> RouteUiState {
        let hit = routes.first { $0.id == id } ?? routes[0]
        let resolvedNo = (routeNo?.isEmpty == false ? routeNo! : hit.routeNo)
        let stopIds = hit.region == .gyeongsan
            ? ["gs-12", "7005", "7001"]
            : ["7002", "7003", "7004", "7005", "7001", "7006"]
        let routeStops = stopIds.compactMap { stopId in stops.first { $0.id == stopId } }
        let revStops = Array(routeStops.reversed())
        let circular = hit.id == "c2" || hit.id == "yc100"

        func buildStops(_ list: [StopSummary], d: String) -> [RouteStop] {
            let cut: Int = {
                guard let f = followedId else { return -1 }
                if d == "0" && f == "v1" { return 2 }
                if d == "0" && f == "v2" { return 4 }
                if d == "1" && f == "v3" { return 2 }
                return -1
            }()
            return list.enumerated().map { idx, st in
                let here = (d == "0" && idx == 2) ? ["v1"] : ((d == "1" && idx == 2) ? ["v3"] : [])
                let next = (d == "0" && idx == 4) ? ["v2"] : []
                return RouteStop(
                    id: "\(idx)-\(st.id)",
                    bsId: st.id,
                    seq: idx,
                    name: st.name,
                    passed: cut >= 0 && idx < cut,
                    vehicleHere: !here.isEmpty,
                    vehicleNext: !next.isEmpty,
                    vehiclesHere: here,
                    vehiclesNext: next,
                    lat: st.lat,
                    lng: st.lng
                )
            }
        }

        let dir0 = buildStops(routeStops, d: "0")
        let dir1 = buildStops(revStops, d: "1")
        let stopsByDir: [String: [RouteStop]] = circular ? ["0": dir0] : ["0": dir0, "1": dir1]
        let activeDir = circular ? "0" : (stopsByDir[dir] != nil ? dir : "0")
        let activeStops = stopsByDir[activeDir] ?? dir0

        let vehicles: [VehiclePos] = [
            VehiclePos(
                id: "v1", routeNo: resolvedNo, region: hit.region, express: hit.express, lowFloor: true,
                lat: 35.8858, lng: 128.5829, plate: "4102", moveDir: "0", seqKind: .at,
                stopBsId: routeStops.count > 2 ? routeStops[2].id : nil, heading: 175, gpsTm: "142002",
                routeId: hit.id, stopLevel: false, speedKmh: 24, model: "일렉시티", modelYear: 2023,
                dirLabel: "\(routeStops.last?.name ?? "") 방면", dstBsNm: routeStops.count > 3 ? routeStops[3].name : nil,
                routeTCd: hit.routeTCd, seq: 2, vhcNo: "대구70자4102",
                freshness: .live, ageSec: 3, markerLabel: "4102 저상"
            ),
            VehiclePos(
                id: "v2", routeNo: resolvedNo, region: hit.region, express: hit.express, lowFloor: false,
                lat: 35.8702, lng: 128.5944, plate: "7318", moveDir: "0", seqKind: .next,
                stopBsId: routeStops.count > 4 ? routeStops[4].id : nil, heading: 190, gpsTm: "141956",
                routeId: hit.id, stopLevel: false, speedKmh: 31, model: "유니버스", modelYear: 2022,
                dirLabel: "\(routeStops.last?.name ?? "") 방면", dstBsNm: routeStops.count > 4 ? routeStops[4].name : nil,
                routeTCd: hit.routeTCd, seq: 4, vhcNo: "대구70자7318",
                freshness: .live, ageSec: 8, markerLabel: "7318"
            ),
            VehiclePos(
                id: "v3", routeNo: resolvedNo, region: hit.region, express: hit.express, lowFloor: true,
                lat: 35.8760, lng: 128.5961, plate: "5510", moveDir: "1", seqKind: .at,
                stopBsId: revStops.count > 2 ? revStops[2].id : nil, heading: 350, gpsTm: "141950",
                routeId: hit.id, stopLevel: false, speedKmh: 19, model: "일렉시티", modelYear: 2024,
                dirLabel: "\(revStops.last?.name ?? "") 방면", dstBsNm: revStops.count > 3 ? revStops[3].name : nil,
                routeTCd: hit.routeTCd, seq: 2, vhcNo: "대구70자5510",
                freshness: .delayed, ageSec: 15, markerLabel: "5510 저상"
            ),
        ]

        let lines: [String: [[MapPoint]]] = stopsByDir.mapValues { list in
            let pts = list.compactMap { s -> MapPoint? in
                guard let lat = s.lat, let lng = s.lng else { return nil }
                return MapPoint(lat: lat, lng: lng)
            }
            return pts.isEmpty ? [] : [pts]
        }

        let dirTabs: [DirTabUi] = circular ? [] : [
            DirTabUi(dir: "0", title: "\(routeStops.last?.name ?? "계명대") 방면", count: 2),
            DirTabUi(dir: "1", title: "\(revStops.last?.name ?? "칠곡운암역") 방면", count: 1),
        ]

        let rows = buildRouteRows(
            stops: activeStops,
            vehicles: vehicles.filter { $0.moveDir == activeDir },
            followedId: followedId,
            forkOpen: forkOpen,
            branchAll: branchAll,
            rideTargetBsId: rideTargetBsId
        )

        let followedVehicle = vehicles.first { $0.id == followedId }
        let followBar: FollowBarUi? = followedVehicle.map { v in
            FollowBarUi(
                routeNo: resolvedNo,
                title: "\(v.plate) 따라가는 중",
                status: "실시간 · \(v.ageSec ?? 3)초 전 · 저상",
                stale: (v.ageSec ?? 0) > 10,
                detail: "다음 \(v.dstBsNm ?? "반월당") · \(v.dirLabel ?? "")",
                toMe: "반월당 · 2정거장 전",
                vehLine: v.model.map { "저상 · \(v.modelYear ?? 2023) \($0)" },
                canRide: true
            )
        }

        let nearPin: NearPinUi? = showNearPin ? NearPinUi(
            label: "내 근처 120m",
            stopName: "반월당",
            meta: "4102 · 2정거장 전",
            eta: "3분",
            pre: false,
            bsId: "7001"
        ) : nil

        let gapStrip = GapStripUi(
            startName: activeStops.first?.name ?? "",
            endName: activeStops.last?.name ?? "",
            busFractions: activeDir == "0" ? [0.38, 0.76] : [0.42],
            meFraction: showNearPin ? 0.80 : nil
        )

        return RouteUiState(
            routeId: hit.id,
            routeNo: resolvedNo,
            region: hit.region,
            express: hit.express,
            title: hit.title,
            branches: [
                Branch(id: "all", routeTCd: nil, label: "전체"),
                Branch(id: hit.id, routeTCd: hit.routeTCd, label: "본선", express: hit.express),
                Branch(id: "\(hit.id)-short", routeTCd: "3", label: "단축", express: false),
            ],
            selectedBranch: nil,
            stopsByDir: stopsByDir,
            stops: activeStops,
            vehicles: vehicles,
            followedId: followedId,
            loading: false,
            lines: lines,
            subtitle: hit.title,
            statusText: "실시간 · 3초 전",
            statusStale: false,
            typeLabel: hit.typeLabel,
            circular: circular,
            rows: rows,
            dir: activeDir,
            dirTabs: dirTabs,
            serviceLine: "첫차 05:30 · 막차 22:40 · 배차 12분",
            serviceRows: [],
            closedLine: "",
            repNote: branchAll ? "대표 노선 기준 · 분기 구간은 펼쳐서 확인" : "",
            nearPin: nearPin,
            gapStrip: gapStrip,
            follow: followBar,
            branchAll: branchAll,
            listBranchId: branchAll ? nil : listBranchId,
            routeTCd: hit.routeTCd,
            mode: .precise,
            message: "",
            infoError: nil,
            isFavorite: isFavorite
        )
    }

    private static func buildRouteRows(
        stops: [RouteStop],
        vehicles: [VehiclePos],
        followedId: String?,
        forkOpen: Set<String>,
        branchAll: Bool,
        rideTargetBsId: String?
    ) -> [RouteRowUi] {
        let byId = Dictionary(uniqueKeysWithValues: vehicles.map { ($0.id, $0) })
        var out: [RouteRowUi] = []
        for (idx, stop) in stops.enumerated() {
            for vid in stop.vehiclesNext {
                if let v = byId[vid] {
                    out.append(.bus(
                        vehicle: v,
                        followed: v.id == followedId,
                        passedBehind: stop.passed,
                        meta: [v.plate, v.lowFloor ? "저상" : "일반", "\(Int(v.speedKmh ?? 25))km/h"],
                        toMeText: v.id == "v1" ? "내 근처 2정거장 전" : nil
                    ))
                }
            }
            if branchAll && idx == 3 {
                let key = "fork-1"
                let open = forkOpen.contains(key)
                out.append(.forkHead(key: key, open: open, label: "분기 구간 (단축 2정거장)", busCount: 1))
                if open {
                    out.append(.forkBranch(label: "본선 · 대구역 경유"))
                    out.append(.forkBranch(label: "단축 · 시청 방면"))
                }
            }
            let isNear = stop.bsId == "7001"
            let isTarget = rideTargetBsId != nil && stop.bsId == rideTargetBsId
            out.append(.stop(
                stop: stop,
                passed: stop.passed,
                nearMe: isNear,
                rideTarget: isTarget,
                distText: isNear ? "120m" : nil
            ))
            for vid in stop.vehiclesHere {
                if let v = byId[vid] {
                    out.append(.bus(
                        vehicle: v,
                        followed: v.id == followedId,
                        passedBehind: stop.passed,
                        meta: [v.plate, v.lowFloor ? "저상" : "일반", "정차 중"],
                        toMeText: v.id == "v1" ? "내 근처 2정거장 전" : nil
                    ))
                }
            }
        }
        return out
    }

    static func stop(
        _ bsId: String,
        routeContextId: String? = nil,
        openGroups: Set<String> = [],
        isFavorite: Bool = false,
        timestamp: String = "14:20:05 기준"
    ) -> StopUiState {
        let s = stops.first { $0.id == bsId } ?? stops[0]
        let arrivals = s.id == "gs-12" ? arrivalsB : arrivalsA
        let opp = CatalogStopPos(
            id: "\(s.id)-opp",
            name: "\(s.name) 건너",
            lat: (s.lat ?? 35.8656) + 0.0004,
            lng: (s.lng ?? 128.5934) + 0.0004
        )

        let row401 = ArrivalRowUi(
            routeId: "401",
            moveDir: "0",
            label: "계명대 방면",
            front: BusLineUi(gapText: "2정거장 전", text: "대구역 · 저상", lowFloor: true, vehicleNo: "4102"),
            rear: BusLineUi(gapText: "7정거장 전", text: "칠곡운암역", lowFloor: false, vehicleNo: "7318"),
            t1: TimeCellUi(gapText: "2정거장 전", text: "3분", estimated: false, preDeparture: false, departClock: nil),
            t2: TimeCellUi(gapText: "7정거장 전", text: "14분", estimated: false, preDeparture: false, departClock: nil),
            ended: false,
            closed: false
        )
        let rowEx1Main = ArrivalRowUi(
            routeId: "ex1",
            moveDir: "0",
            label: "동대구 방면",
            front: BusLineUi(gapText: "5정거장 전", text: "북구청", lowFloor: false, vehicleNo: "7318"),
            rear: BusLineUi(gapText: "기점 출발 전", text: "14:40 출발 예정", lowFloor: true, vehicleNo: nil),
            t1: TimeCellUi(gapText: "5정거장 전", text: "7분", estimated: false, preDeparture: false, departClock: nil),
            t2: TimeCellUi(gapText: "기점 출발 전", text: "14:40 출발", estimated: false, preDeparture: true, departClock: "14:40"),
            ended: false,
            closed: false
        )
        let rowEx1Alt = ArrivalRowUi(
            routeId: "ex1-alt",
            moveDir: "0",
            label: "동화사 방면",
            front: BusLineUi(gapText: "8정거장 전", text: "칠곡경대병원 · 저상", lowFloor: true, vehicleNo: "2180"),
            rear: nil,
            t1: TimeCellUi(gapText: "8정거장 전", text: "약 15분", estimated: true, preDeparture: false, departClock: nil),
            t2: TimeCellUi(gapText: "", text: "—", estimated: false, preDeparture: false, departClock: nil),
            ended: false,
            closed: false
        )
        let rowC2 = ArrivalRowUi(
            routeId: "c2",
            moveDir: "0",
            label: "대구역 순환",
            front: BusLineUi(gapText: "1정거장 전", text: "대구역 · 저상", lowFloor: true, vehicleNo: "6201"),
            rear: nil,
            t1: TimeCellUi(gapText: "1정거장 전", text: "곧 도착", estimated: false, preDeparture: false, departClock: nil),
            t2: TimeCellUi(gapText: "", text: "운행종료", estimated: false, preDeparture: false, departClock: nil),
            ended: false,
            closed: false
        )

        let groups: [ArrivalGroupUi] = [
            ArrivalGroupUi(routeNo: "401", routeTCd: "2", express: false, head: row401, children: [], open: false),
            ArrivalGroupUi(routeNo: "급행1", routeTCd: "1", express: true, head: rowEx1Main,
                           children: [rowEx1Main, rowEx1Alt], open: openGroups.contains("급행1")),
            ArrivalGroupUi(routeNo: "순환2", routeTCd: "4", express: false, head: rowC2, children: [], open: false),
        ]

        let currentBlock: CurRouteBlockUi? = routeContextId.map { rid in
            let hit = routes.first { $0.id == rid } ?? routes[0]
            return CurRouteBlockUi(
                title: "\(hit.routeNo) · \(hit.endName ?? "계명대") 방면",
                buses: [
                    BusLineUi(gapText: "2정거장 전", text: "대구역 · 저상 · 3분", lowFloor: true, vehicleNo: "4102"),
                    BusLineUi(gapText: "7정거장 전", text: "칠곡운암역 · 14분", lowFloor: false, vehicleNo: "7318"),
                ],
                trackIndex: 4,
                trackLength: 6,
                followVehicleId: "v1",
                reverseDir: "1"
            )
        }

        return StopUiState(
            bsId: s.id,
            name: s.name,
            region: s.region,
            arrivals: arrivals,
            lat: s.lat,
            lng: s.lng,
            loading: false,
            opposite: opp,
            wincId: s.wincId ?? "02145",
            currentBlock: currentBlock,
            groups: groups,
            listLabel: currentBlock != nil ? "정차 노선" : "빠른 순 · \(groups.count)개 노선",
            footer: [timestamp],
            refreshing: false,
            arrivalError: nil,
            isFavorite: isFavorite
        )
    }
}
