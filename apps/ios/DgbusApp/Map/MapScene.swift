import Foundation
import SwiftUI

/// Everything the Naver map draws, handed over by the active screen (home / route / stop).
struct MapPoint: Equatable { let lat: Double; let lng: Double }

struct MapBus: Equatable, Identifiable {
    let id: String
    let routeId: String?
    let routeNo: String
    let label: String
    let lat: Double
    let lng: Double
    let heading: Double?
    let region: Region
    let express: Bool
    let stopLevel: Bool
    let highlighted: Bool
    /// Other direction of the open route: opacity .35.
    let dimmed: Bool
    /// Fix older than 10 s: opacity .45.
    var stale = false
    /// Speed in km/h for stopped-ring detection (web `stopped.js`).
    var speedKmh: Double? = nil
    /// Distance in metres for cluster leader priority and popover ordering.
    var distM: Int? = nil
}

enum MapBusStyle { case disc, pill }

struct MapLine: Equatable {
    let points: [MapPoint]
    let active: Bool
}

struct MapPlace: Equatable {
    let bsId: String
    let name: String
    let lat: Double
    let lng: Double
}

struct RouteScene: Equatable {
    var routeId = ""
    var buses: [MapBus] = []
    var stops: [MapStopInput] = []
    var activeDir: String?
    var lines: [MapLine] = []
    var followedId: String? = nil
    var express: Bool = false
}

struct MapFit: Equatable {
    let id: UUID
    let south: Double, west: Double, north: Double, east: Double
}

/// Shared between the screens and the map. Screens publish their part; `MapLayer` draws the result.
@MainActor
final class MapSceneModel: ObservableObject {
    @Published var route: RouteScene?
    @Published var stop: MapPlace?
    @Published var insets = ViewInsets.zero
    @Published var fit: MapFit?
    @Published var followedId: String?
    /// Bus picked in the home peek card strip (web `S.selAroundId`): its marker is highlighted like a followed bus.
    @Published var selAroundId: String?
    /// The user dragged the map while a bus was followed: the camera stays where the user put it.
    @Published var followDragged = false {
        didSet {
            if !followDragged {
                refollowChipTask?.cancel()
                refollowChip = false
            }
        }
    }
    /// "다시 따라가기" chip: shown for 30 s after the drag, the follow highlight and bar stay.
    @Published var refollowChip = false
    /// Vehicle id to follow without changing the zoom (opened from a home bus, web `keepZoom`).
    @Published var followKeepZoomId: String?
    /// Explicit "jump to the followed bus" request (ride start).
    @Published var kick: FollowKick?
    /// Home "follow my location" is paused because the user dragged the map.
    @Published var meTrackPaused = false
    /// The user has manually panned or zoomed the map (guards initial start-position auto-centring).
    @Published var userPanned = false
    /// Highlighted ride alighting target stop.
    @Published var rideTargetBsId: String?
    /// Highlighted nearest stop on the open route.
    @Published var nearPinBsId: String?
    /// Highlighted stop from list hover/selection.
    @Published var hoverBsId: String?
    /// Per-frame vehicle replay engine (route motion when a route is open, home motion otherwise).
    @Published var motion: MotionProviding?

    var onBusTap: (MapBus) -> Void = { _ in }
    var onStopTap: (String) -> Void = { _ in }
    var onClusterTap: ([MapBus]) -> Void = { _ in }
    /// Set by the open route screen: follow / unfollow a bus by id.
    var follow: ((String) -> Void)?
    /// Set by the open route screen: drop the follow (opening a stop).
    var unfollow: (() -> Void)?
    private var refollowChipTask: Task<Void, Never>?
    private var keepZoomTask: Task<Void, Never>?

    /// The user dragged the map (a pinch does not call this).
    func userDragged(trackingMe: Bool) {
        if followedId != nil {
            guard !followDragged else { return }
            followDragged = true
            refollowChip = true
            refollowChipTask?.cancel()
            refollowChipTask = Task { [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(MapCamera.refollowChipSeconds * 1_000_000_000))
                if !Task.isCancelled { self?.refollowChip = false }
            }
        } else if trackingMe {
            meTrackPaused = true
        }
    }

    /// Follow `id` with the zoom the user has; the flag lapses after 10 s if the follow never starts.
    func armKeepZoomFollow(_ id: String) {
        followKeepZoomId = id
        keepZoomTask?.cancel()
        keepZoomTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(MapCamera.kickWaitSeconds * 1_000_000_000))
            if !Task.isCancelled, self?.followKeepZoomId == id { self?.followKeepZoomId = nil }
        }
    }

    func clearKeepZoomFollow() {
        keepZoomTask?.cancel()
        followKeepZoomId = nil
    }

    func fitRoute(_ stops: [MapStopInput]) {
        let pts = stops.filter { $0.lat != 0 && $0.lng != 0 }
        guard !pts.isEmpty else { return }
        fit = MapFit(id: UUID(),
                     south: pts.map(\.lat).min()!, west: pts.map(\.lng).min()!,
                     north: pts.map(\.lat).max()!, east: pts.map(\.lng).max()!)
    }
}

extension Tokens {
    /// Marker fill follows the web: only Gyeongsan and express differ from the sign colour.
    /// (The list's route signs keep the approved Yeongcheon colour; markers use the default.)
    static func isGyeongsan(_ r: Region) -> Bool { r == .gyeongsan }
}

enum SceneBuilder {
    static func label(_ v: VehiclePos) -> String {
        let base = v.plate.isEmpty ? v.routeNo : v.plate
        return v.lowFloor ? base + " 저상" : base
    }

    static func buses(_ vehicles: [VehiclePos], followed: String?, selected: String? = nil,
                      activeDir: String? = nil, circular: Bool = false) -> [MapBus] {
        vehicles.compactMap { v in
            guard let lat = v.lat, let lng = v.lng else { return nil }
            let fresh = freshness(v)
            if fresh == .lost && v.id != followed { return nil }
            let other = activeDir != nil && !circular && v.moveDir != nil && v.moveDir != activeDir
            return MapBus(id: v.id, routeId: v.routeId, routeNo: v.routeNo, label: label(v), lat: lat, lng: lng, heading: v.heading,
                          region: v.region, express: v.express, stopLevel: v.stopLevel,
                          highlighted: v.id == followed || v.id == selected, dimmed: other && v.id != followed,
                          stale: fresh != .live, speedKmh: v.speedKmh, distM: v.distM)
        }
    }

    enum Fresh { case live, delayed, lost }

    /// Web `freshness`: `gpsTm` "HHMMSS" KST, <= 10 s live, <= 30 s delayed, older lost. Stop-level fixes have no age.
    static func freshness(_ v: VehiclePos, now: Date = Date()) -> Fresh {
        if v.stopLevel || v.freshness == .stopLevel { return .live }
        if let t = v.gpsTm, t.count == 6, let n = Int(t) {
            let fix = (n / 10000) * 3600 + ((n / 100) % 100) * 60 + n % 100
            let kst = Int(now.timeIntervalSince1970) + 9 * 3600
            var age = (kst % 86400) - fix
            if age < -43200 { age += 86400 }
            if age <= 10 { return .live }
            return age <= 30 ? .delayed : .lost
        }
        switch v.freshness {
        case .live, .stopLevel: return .live
        case .delayed: return .delayed
        case .lost: return .lost
        }
    }

    /// Chaikin corner cutting (web `smooth.js`): endpoints preserved, at most 4000 points.
    static func smooth(_ pts: [MapPoint], iterations: Int = 2) -> [MapPoint] {
        var cur = pts
        guard cur.count >= 3 else { return cur }
        for _ in 0..<iterations {
            if cur.count * 2 > 4000 { break }
            var next: [MapPoint] = [cur[0]]
            for i in 0..<(cur.count - 1) {
                let a = cur[i], b = cur[i + 1]
                next.append(MapPoint(lat: 0.75 * a.lat + 0.25 * b.lat, lng: 0.75 * a.lng + 0.25 * b.lng))
                next.append(MapPoint(lat: 0.25 * a.lat + 0.75 * b.lat, lng: 0.25 * a.lng + 0.75 * b.lng))
            }
            next.append(cur[cur.count - 1])
            cur = next
        }
        return cur
    }

    /// Official lines: open direction emphasised, other direction pale.
    static func officialLines(_ byDir: [String: [[MapPoint]]], activeDir: String?) -> [MapLine] {
        byDir.keys.sorted().flatMap { dir in
            (byDir[dir] ?? []).filter { $0.count >= 2 }.map {
                MapLine(points: smooth($0), active: activeDir == nil || dir == activeDir)
            }
        }
    }

    static func stopInputs(_ byDir: [String: [RouteStop]]) -> [MapStopInput] {
        var out: [MapStopInput] = []
        for dir in byDir.keys.sorted() {
            let list = byDir[dir] ?? []
            for (i, s) in list.enumerated() {
                guard let lat = s.lat, let lng = s.lng else { continue }
                out.append(MapStopInput(id: s.id, bsId: s.bsId, name: s.name, lat: lat, lng: lng, dir: dir,
                                        index: i, end: i == 0 || i == list.count - 1))
            }
        }
        return out
    }

    /// Straight stop-to-stop lines, used only while the official route lines are not bound (shared S3).
    static func fallbackLines(_ byDir: [String: [RouteStop]], activeDir: String?) -> [MapLine] {
        byDir.keys.sorted().compactMap { dir in
            let pts = (byDir[dir] ?? []).compactMap { s -> MapPoint? in
                guard let lat = s.lat, let lng = s.lng else { return nil }
                return MapPoint(lat: lat, lng: lng)
            }
            return pts.count >= 2 ? MapLine(points: pts, active: activeDir == nil || dir == activeDir) : nil
        }
    }
}
