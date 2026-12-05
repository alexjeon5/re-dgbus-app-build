import Foundation

// Pure map maths shared by the Naver map layer (no UIKit/SwiftUI so it parse- and unit-checks anywhere).
// Mirrors apps/shared MapMath (PARITY.md §2) until the shared module's version is bound.

/// Space covered by panels on each edge of the map view, in points.
struct ViewInsets: Equatable {
    var top: Double = 0
    var right: Double = 0
    var bottom: Double = 0
    var left: Double = 0

    static let zero = ViewInsets()

    /// Web `mapInsets` guard: when less than 120 pt remain on an axis, that axis' insets are dropped.
    func effective(viewW: Double, viewH: Double) -> ViewInsets {
        var r = self
        if viewW - left - right < 120 { r.left = 0; r.right = 0 }
        if viewH - top - bottom < 120 { r.top = 0; r.bottom = 0 }
        return r
    }
}

struct PlainRect: Equatable {
    var x: Double, y: Double, w: Double, h: Double
}

enum MapMath {
    static let defaultLat = 35.8714
    static let defaultLng = 128.6014
    static let defaultZoom = 13.0
    static let catalogMinZoom = 15.0
    static let catalogMaxMarkers = 700
    static let stopLabelZoom = 17.0
    static let tailZoom = 14.0
    static let stoppedMaxDistanceM = 60.0
    static let priorityRangeM = 1200.0
    static let priorityMax = 40
    static let followIntervalMs: Int64 = 700
    static let areaMaxRadius = 1000.0
    static let areaZoomOutRadius = 2500.0

    /// The part of the view that is not under a panel.
    static func visibleRect(viewW: Double, viewH: Double, insets: ViewInsets) -> PlainRect {
        let e = insets.effective(viewW: viewW, viewH: viewH)
        return PlainRect(x: e.left, y: e.top, w: viewW - e.left - e.right, h: viewH - e.top - e.bottom)
    }

    /// Offset (points) from the full-view centre to the visible-area centre: ((r-l)/2, (b-t)/2) negated
    /// by the web's `shifted`; positive x means the visible centre lies right of the view centre.
    static func centerOffset(viewW: Double, viewH: Double, insets: ViewInsets) -> (dx: Double, dy: Double) {
        let r = visibleRect(viewW: viewW, viewH: viewH, insets: insets)
        return (r.x + r.w / 2 - viewW / 2, r.y + r.h / 2 - viewH / 2)
    }

    static func metersPerPoint(zoom: Double, latDeg: Double) -> Double {
        156543.03 * cos(latDeg * .pi / 180) / pow(2, zoom)
    }

    static func distanceM(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
        let r = 6371000.0
        let p1 = lat1 * .pi / 180, p2 = lat2 * .pi / 180
        let dp = (lat2 - lat1) * .pi / 180, dl = (lng2 - lng1) * .pi / 180
        let a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    static func bearing(_ lat1: Double, _ lng1: Double, _ lat2: Double, _ lng2: Double) -> Double {
        let p1 = lat1 * .pi / 180, p2 = lat2 * .pi / 180
        let dl = (lng2 - lng1) * .pi / 180
        let y = sin(dl) * cos(p2)
        let x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) * 180 / .pi + 360).truncatingRemainder(dividingBy: 360)
    }

    /// Nearest stop within `maxM` metres (web `stopped.js nearestStop`).
    static func nearestStop(lat: Double, lng: Double, stops: [CatalogStopPos], maxM: Double = stoppedMaxDistanceM) -> CatalogStopPos? {
        guard lat.isFinite, lng.isFinite, abs(lat) <= 90, abs(lng) <= 180, maxM.isFinite, maxM >= 0 else { return nil }
        let latDegMargin = maxM / 110_000.0
        var nearest: CatalogStopPos?
        var best = maxM
        for s in stops {
            guard s.lat.isFinite, s.lng.isFinite, abs(s.lat) <= 90, abs(s.lng) <= 180 else { continue }
            if abs(s.lat - lat) > latDegMargin { continue }
            let m = distanceM(lat, lng, s.lat, s.lng)
            if m <= best && (nearest == nil || m < best) {
                nearest = s
                best = m
            }
        }
        return nearest
    }
}

/// Stop dot size tier by zoom (web `STOP_TIERS`).
enum StopTier: Int {
    case hi, mid, lo

    static func at(zoom: Double) -> StopTier {
        if zoom >= 15 { return .hi }
        if zoom >= 13 { return .mid }
        return .lo
    }

    var step: Int {
        switch self { case .hi: return 1; case .mid: return 2; case .lo: return 4 }
    }

    var dotPx: Double {
        switch self { case .hi: return 12; case .mid: return 9; case .lo: return 7 }
    }
}

/// One route stop with its coordinates, as the map needs it.
struct MapStopInput: Equatable {
    let id: String          // bsId, or "seq-bsId" when the id is missing
    let bsId: String?
    let name: String
    let lat: Double
    let lng: Double
    let dir: String
    let index: Int
    let end: Bool
}

struct StopMarkerPlan: Equatable, Identifiable {
    let id: String
    let bsId: String?
    let name: String
    let lat: Double
    let lng: Double
    let tier: StopTier
    let dimmed: Bool
    let showName: Bool
    let selected: Bool
    var express: Bool = false
    var rideTarget: Bool = false
    var nearPin: Bool = false
}

/// Port of `applyStopVisibility`: thin stops by tier step, keep ends and highlighted stops,
/// dim the other direction, names from label zoom (or z >= 13 for active express stops).
func planRouteStops(_ stops: [MapStopInput], activeDir: String?, zoom: Double, selectedBsId: String?,
                    namesLayer: Bool = false, rideTargetBsId: String? = nil, nearPinBsId: String? = nil,
                    hoverBsId: String? = nil, expressActive: Bool = false) -> [StopMarkerPlan] {
    let tier = StopTier.at(zoom: zoom)
    let labelZoom = namesLayer ? MapMath.catalogMinZoom : MapMath.stopLabelZoom
    var out: [StopMarkerPlan] = []
    for s in stops {
        let active = activeDir == nil || s.dir == activeDir
        let isPicked = selectedBsId != nil && s.bsId == selectedBsId
        let isHover = hoverBsId != nil && s.bsId == hoverBsId && active
        let selected = isPicked || isHover
        let rideTarget = rideTargetBsId != nil && s.bsId == rideTargetBsId && active
        let nearPin = nearPinBsId != nil && s.bsId == nearPinBsId && active
        let visible = selected || rideTarget || nearPin || s.end || s.index % tier.step == 0
        if !visible { continue }
        let showName = selected || rideTarget || (active && (zoom >= labelZoom || (expressActive && zoom >= 13.0)))
        out.append(StopMarkerPlan(id: "\(s.dir)-\(s.id)", bsId: s.bsId, name: s.name, lat: s.lat, lng: s.lng,
                                  tier: tier, dimmed: !active && !selected && !rideTarget,
                                  showName: showName, selected: selected,
                                  express: expressActive, rideTarget: rideTarget, nearPin: nearPin))
    }
    return out
}
