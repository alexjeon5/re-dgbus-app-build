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
    /// The user dragged the map while a bus was followed.
    @Published var followDragged = false

    var onBusTap: (MapBus) -> Void = { _ in }
    var onStopTap: (String) -> Void = { _ in }
    /// Set by the open route screen: follow / unfollow a bus by id.
    var follow: ((String) -> Void)?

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

    static func buses(_ vehicles: [VehiclePos], followed: String?, activeDir: String? = nil,
                      circular: Bool = false) -> [MapBus] {
        vehicles.compactMap { v in
            guard let lat = v.lat, let lng = v.lng else { return nil }
            let other = activeDir != nil && !circular && v.moveDir != nil && v.moveDir != activeDir
            return MapBus(id: v.id, routeId: v.routeId, routeNo: v.routeNo, label: label(v), lat: lat, lng: lng, heading: v.heading,
                          region: v.region, express: v.express, stopLevel: v.stopLevel,
                          highlighted: v.id == followed, dimmed: other && v.id != followed)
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
