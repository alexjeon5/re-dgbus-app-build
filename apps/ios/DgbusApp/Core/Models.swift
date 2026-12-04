import Foundation

// UI-side mirror of the shared module's UiState types (apps/ARCHITECTURE.md).
// Region is always carried explicitly; never infer it from the route number.

enum Region: String, Codable, Equatable {
    case daegu, gyeongsan, yeongcheon
    /// The server sent no operator code (search hits, most stop arrivals): neutral sign.
    case unknown
}

enum ConnectionState: Equatable {
    case connecting, live, polling, offline, updateRequired
}

enum AuthState: Equatable {
    case notRequired, needsLogin
    case authenticated(expiresAt: Int64?)
    case expired
}

enum ThemePref: String, Codable, CaseIterable, Equatable {
    case system, light, dark
}

struct Arrival: Identifiable, Equatable, Codable {
    let id: String
    let routeId: String
    let routeNo: String
    let region: Region
    let express: Bool
    let lowFloor: Bool
    let destination: String
    /// Already formatted, e.g. "3분", "곧 도착", "운행종료".
    let minutesText: String
    /// e.g. "2정거장 전"; empty when unknown.
    let stopsLeftText: String
    let ended: Bool
}

enum SeqKind: Equatable {
    case at, next
}

struct MapFocus: Equatable {
    let id: UUID
    let lat: Double
    let lng: Double
    /// nil keeps the current zoom but never zooms out below 15.
    let zoom: Double?

    init(lat: Double, lng: Double, zoom: Double? = nil) {
        self.id = UUID()
        self.lat = lat
        self.lng = lng
        self.zoom = zoom
    }
}

struct VehiclePos: Identifiable, Equatable {
    let id: String
    let routeNo: String
    let region: Region
    let express: Bool
    let lowFloor: Bool
    let lat: Double?
    let lng: Double?
    var plate: String = ""
    var moveDir: String? = nil
    var seqKind: SeqKind? = nil
    var stopBsId: String? = nil
    /// Server heading in degrees (0 = north); the map prefers the bearing of the replayed trail when available.
    var heading: Double? = nil
    /// `gpsTm` "HHMMSS" KST of the newest fix.
    var gpsTm: String? = nil
    var routeId: String? = nil
    /// Position is the last passed stop, not a GPS fix (`PositionBasis.StopLevel`).
    var stopLevel = false
}

struct StopSummary: Identifiable, Equatable {
    let id: String   // bsId
    let name: String
    let region: Region
    let lat: Double?
    let lng: Double?
    let distanceText: String
}

struct Favorite: Identifiable, Equatable, Codable {
    enum Kind: String, Codable { case stop, route }
    let id: String
    let kind: Kind
    let name: String
    let region: Region
    let routeNo: String?
}

struct HomeUiState: Equatable {
    var vehicles: [VehiclePos] = []
    var nearbyStops: [StopSummary] = []
    var nearbyArrivals: [Arrival] = []
    var favoriteArrivals: [String: [Arrival]] = [:]   // favorite id -> arrivals
    var loading = false
    var zoomed = false
}

struct Branch: Identifiable, Equatable {
    let id: String          // "all" or BranchUi.routeId
    let routeTCd: String?
    let label: String
    var express: Bool = false
}

struct RouteStop: Identifiable, Equatable {
    let id: String          // unique within direction (seq + bsId)
    let bsId: String?
    let seq: Int
    let name: String
    let passed: Bool
    let vehicleHere: Bool
    let vehicleNext: Bool
    let vehiclesHere: [String]
    let vehiclesNext: [String]
    var lat: Double? = nil
    var lng: Double? = nil
}

struct RouteUiState: Equatable {
    var routeId = ""
    var routeNo = ""
    var region: Region = .unknown
    var express = false
    var title = ""
    var branches: [Branch] = []
    var selectedBranch: String?
    var stopsByDir: [String: [RouteStop]] = [:]
    var stops: [RouteStop] = []
    var vehicles: [VehiclePos] = []
    var followedId: String? = nil
    var loading = true
    /// Official route lines by direction (one list of points per part).
    var lines: [String: [[MapPoint]]] = [:]
    var subtitle = ""
    var statusText = ""
    var statusStale = false
}

struct StopUiState: Equatable {
    var bsId = ""
    var name = ""
    var region: Region = .unknown
    var arrivals: [Arrival] = []
    var lat: Double? = nil
    var lng: Double? = nil
    var loading = true
}

struct RouteHit: Identifiable, Equatable {
    let id: String
    let routeNo: String
    let region: Region
    let express: Bool
    let title: String
}

struct SearchUiState: Equatable {
    var query = ""
    var routes: [RouteHit] = []
    var stops: [StopSummary] = []
}

struct CatalogStopPos: Identifiable, Equatable {
    let id: String   // bsId
    let name: String
    let lat: Double
    let lng: Double
}

/// Web `layers` keys, same names as the shared `LayerKey.webKey`.
enum LayerKeyUi: String, CaseIterable {
    case stops, names, nearby, followMe, tail, strip, detect, rideAlert, cluster, stopHi, expressHi,
         approachSort, vehType, showVno, showSpeed, showNextBus, showNextStop, showStopNo, showLiveTime, showAway
}

/// Display toggles; defaults equal the web.
struct MapLayersUi: Equatable {
    var values: [LayerKeyUi: Bool] = [
        .stops: true, .names: false, .nearby: true, .followMe: false, .tail: true, .strip: false, .detect: true,
        .rideAlert: true, .cluster: true, .stopHi: false, .expressHi: true, .approachSort: true, .vehType: false,
        .showVno: true, .showSpeed: true, .showNextBus: true, .showNextStop: true, .showStopNo: false,
        .showLiveTime: false, .showAway: false,
    ]
    subscript(key: LayerKeyUi) -> Bool {
        get { values[key] ?? false }
        set { values[key] = newValue }
    }
}
