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

struct VehiclePos: Identifiable, Equatable {
    let id: String
    let routeNo: String
    let region: Region
    let express: Bool
    let lowFloor: Bool
    let lat: Double
    let lng: Double
}

struct StopSummary: Identifiable, Equatable {
    let id: String   // bsId
    let name: String
    let region: Region
    let lat: Double
    let lng: Double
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
    var id: String { routeTCd ?? "all" }
    let routeTCd: String?
    let label: String
}

struct RouteStop: Identifiable, Equatable {
    let id: String   // bsId
    let seq: Int
    let name: String
    let passed: Bool
    let vehicleHere: Bool
}

struct RouteUiState: Equatable {
    var routeId = ""
    var routeNo = ""
    var region: Region = .daegu
    var express = false
    var title = ""
    var branches: [Branch] = []
    var selectedBranch: String?
    var stops: [RouteStop] = []
    var vehicles: [VehiclePos] = []
    var loading = true
}

struct StopUiState: Equatable {
    var bsId = ""
    var name = ""
    var region: Region = .daegu
    var arrivals: [Arrival] = []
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
