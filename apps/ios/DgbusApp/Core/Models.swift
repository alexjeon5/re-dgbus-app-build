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

/// The servers the app can use (shared `ServerId`).
enum ServerUi: CaseIterable {
    case test, original

    var title: String {
        switch self {
        case .test: return "테스트"
        case .original: return "오리지널"
        }
    }
}

/// A newer build of the app (shared `AppUpdate`).
struct AppUpdateUi: Equatable {
    let versionName: String
    let notes: [String]
    let ipaUrl: String
    let manifestUrl: String
}

enum UpdateCheckUi { case newer, upToDate, failed, off }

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
    /// Value comes from a stop-position estimate (show "약 ...", never as official).
    var estimated = false
    var preDeparture = false
    var minutes: Int? = nil
    /// Direction of the row (web `moveDir`), so the route screen opens in it.
    var moveDir: String? = nil
}

enum SeqKind: Equatable {
    case at, next
}

struct MapFocus: Equatable {
    let id: UUID
    let lat: Double
    let lng: Double
    /// Minimum zoom: the camera zooms in to it but never out (nil = 15). Ignored with `keepZoom`.
    let zoom: Double?
    /// Centre only and keep the zoom the user has.
    let keepZoom: Bool

    init(lat: Double, lng: Double, zoom: Double? = nil, keepZoom: Bool = false) {
        self.id = UUID()
        self.lat = lat
        self.lng = lng
        self.zoom = zoom
        self.keepZoom = keepZoom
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
    var speedKmh: Double? = nil
    var model: String? = nil
    var modelYear: Int? = nil
    var dirLabel: String? = nil
    var dstBsNm: String? = nil
    var routeTCd: String? = nil
    var approaching: Bool? = nil
    var distM: Int? = nil
    var seq: Int? = nil
    /// Full plate (`vhcNo`).
    var vhcNo: String? = nil
    /// 1 m vertices per chunk, oldest first (feeds the motion engine; see `MotionProviding`).
    var chunks: [TrackChunkUi] = []
    var stopPos: MapPoint? = nil
    /// Fix class at the time the state was built (web `freshness`).
    var freshness: FreshnessUi = .live
    var ageSec: Int? = nil
    /// Map label "{plate} 저상" from shared `markerLabel()`.
    var markerLabel: String = ""
}

struct TrackChunkUi: Equatable {
    let posNo: Int
    let speedKmh: Double?
    let points: [MapPoint]
}

enum FreshnessUi: Equatable { case live, delayed, lost, stopLevel }

struct StopSummary: Identifiable, Equatable {
    let id: String   // bsId
    let name: String
    let region: Region
    let lat: Double?
    let lng: Double?
    let distanceText: String
    var wincId: String? = nil
    /// Search stop hits: "경유 401, 급행1".
    var routesText: String? = nil
}

struct Favorite: Identifiable, Equatable, Codable {
    enum Kind: String, Codable { case stop, route }
    let id: String
    let kind: Kind
    let name: String
    let region: Region
    let routeNo: String?
    var bsId: String? = nil
    /// Stop alias, at most 12 characters.
    var alias: String = ""
    /// Stop route-number filter; empty = all routes.
    var routes: [String] = []
    var lat: Double? = nil
    var lng: Double? = nil
    var routeTCd: String? = nil
    var dir: String? = nil
    var routeId: String? = nil
}

enum AroundSourceUi: Equatable { case none, me, map }
enum TrendUi: Equatable { case toward, away }
enum LiveModeUi: Equatable { case precise, fallback, stop, partial, starting, error, zoom, unknown }

/// One row of the around list (web HM3).
struct AroundRow: Identifiable, Equatable {
    var id: String { vehicle.id }
    let vehicle: VehiclePos
    let trend: TrendUi?
    let distText: String
    /// "정차", "다가오는 중", "멀어지는 중", "지도 중심에서", "위치 확인 중".
    let stateText: String
    let title: String
    let meta: [String]
}

/// A favourite stop card with its arrivals (polled by the shared home store).
struct StopCard: Identifiable, Equatable {
    var id: String { favoriteId }
    let favoriteId: String
    let bsId: String
    let title: String
    /// Route filter text or "전체 노선".
    let subtitle: String
    var arrivals: [Arrival]
    var loading: Bool
    var error: String?
}

struct HomeUiState: Equatable {
    var vehicles: [VehiclePos] = []
    var nearbyStops: [StopSummary] = []
    var nearbyArrivals: [Arrival] = []
    var favoriteArrivals: [String: [Arrival]] = [:]   // favorite id -> arrivals (legacy; prefer favoriteCards)
    var loading = false
    var zoomed = false
    var mode: LiveModeUi = .starting
    var message = ""
    var refreshing = false
    var aroundSource: AroundSourceUi = .none
    /// Status line under the list title ("찾는 중", "주변 버스 조회 실패: …").
    var aroundMessage = ""
    /// "내 주변" / "이 지역".
    var title = ""
    var rows: [AroundRow] = []
    /// Me mode paused because the user panned away (show the back chip).
    var paused = false
    var clamped = false
    var clampedRadiusKm: Double? = nil
    var favoriteCards: [StopCard] = []
    var nearChips: [StopSummary] = []
    var selectedNearBsId: String? = nil
    /// Arrival card (<= 5 rows) of the selected near chip.
    var nearCard: StopCard? = nil
    var budgetWarn = false
    /// Home extras: "N대", "멀어지는 버스 N대 숨김", "운행 버스 없음".
    var countText = ""
    var awayNote = ""
    var emptyText = ""
    var radius: Int? = nil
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
    var typeLabel = ""
    var circular = false
    var rows: [RouteRowUi] = []
    /// Active direction ("0"/"1"), nil until known.
    var dir: String? = nil
    var dirTabs: [DirTabUi] = []
    var serviceLine = ""
    /// One text per section; non-empty only with two or more sections.
    var serviceRows: [String] = []
    var closedLine = ""
    var repNote = ""
    var nearPin: NearPinUi? = nil
    var gapStrip: GapStripUi? = nil
    var follow: FollowBarUi? = nil
    var branchAll = true
    var listBranchId: String? = nil
    var routeTCd: String? = nil
    var mode: LiveModeUi = .starting
    var message = ""
    var infoError: String? = nil
    var isFavorite = false
}

struct DirTabUi: Equatable, Identifiable {
    var id: String { dir }
    let dir: String
    let title: String
    let count: Int
}

struct NearPinUi: Equatable {
    let label: String, stopName: String, meta: String, eta: String
    let pre: Bool
    let bsId: String
}

struct GapStripUi: Equatable {
    let startName: String, endName: String
    let busFractions: [Double]
    let meFraction: Double?
}

struct FollowBarUi: Equatable {
    let routeNo: String, title: String, status: String
    let stale: Bool
    let detail: String
    let toMe: String?
    let vehLine: String?
    let canRide: Bool
}

/// One row of the merged route list (shared `RouteListRowUi`).
enum RouteRowUi: Equatable, Identifiable {
    case stop(stop: RouteStop, passed: Bool, nearMe: Bool, rideTarget: Bool, distText: String?)
    case bus(vehicle: VehiclePos, followed: Bool, passedBehind: Bool, meta: [String], toMeText: String?)
    case forkHead(key: String, open: Bool, label: String, busCount: Int)
    case forkBranch(label: String)

    var id: String {
        switch self {
        case .stop(let s, _, _, _, _): return "s-" + s.id
        case .bus(let v, _, _, _, _): return "b-" + v.id
        case .forkHead(let k, _, _, _): return "fh-" + k
        case .forkBranch(let l): return "fb-" + l
        }
    }
}

struct StopUiState: Equatable {
    var bsId = ""
    var name = ""
    var region: Region = .unknown
    var arrivals: [Arrival] = []
    var lat: Double? = nil
    var lng: Double? = nil
    var loading = true
    var opposite: CatalogStopPos? = nil
    var wincId: String? = nil
    var currentBlock: CurRouteBlockUi? = nil
    var groups: [ArrivalGroupUi] = []
    /// "빠른 순 · N개 노선" / "정차 노선".
    var listLabel = ""
    /// "HH:MM:SS 기준", error text, "노선 정보 준비 중".
    var footer: [String] = []
    var refreshing = false
    var arrivalError: String? = nil
    var isFavorite = false
}

struct BusLineUi: Equatable {
    let gapText: String, text: String
    let lowFloor: Bool?
    let vehicleNo: String?
}
struct TimeCellUi: Equatable {
    let gapText: String, text: String
    let estimated: Bool, preDeparture: Bool
    let departClock: String?
}
struct ArrivalRowUi: Equatable, Identifiable {
    var id: String { (routeId ?? "") + "|" + (moveDir ?? "") + "|" + label }
    let routeId: String?, moveDir: String?, label: String
    let front: BusLineUi?, rear: BusLineUi?
    let t1: TimeCellUi, t2: TimeCellUi
    let ended: Bool, closed: Bool
}
struct ArrivalGroupUi: Equatable, Identifiable {
    var id: String { routeNo }
    let routeNo: String
    let routeTCd: String?
    let express: Bool
    let head: ArrivalRowUi
    let children: [ArrivalRowUi]
    let open: Bool
}
struct CurRouteBlockUi: Equatable {
    let title: String
    let buses: [BusLineUi]
    let trackIndex: Int?
    let trackLength: Int
    /// First arrival's bus when it is on the route map -> "이 버스 따라가기".
    var followVehicleId: String? = nil
    /// Direction to switch to -> "반대 방향"; nil on a circular route (no button).
    var reverseDir: String? = nil
}

struct RouteHit: Identifiable, Equatable {
    let id: String
    let routeNo: String
    let region: Region
    let express: Bool
    let title: String
    var routeTCd: String? = nil
    var branchLabel = ""
    var roundTrip = false
    var startName: String? = nil
    var endName: String? = nil
    var typeLabel = ""
}

struct SearchUiState: Equatable {
    var query = ""
    var routes: [RouteHit] = []
    var stops: [StopSummary] = []
    var searching = false
    var error: String? = nil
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


// MARK: ride, notices, recents, start position, motion

enum RidePhaseUi: Equatable { case idle, prompt, pick, riding }

struct StopRefUi: Equatable, Identifiable {
    var id: String { bsId }
    let bsId: String
    let name: String
}

struct RideUiState: Equatable {
    var phase: RidePhaseUi = .idle
    var vehicleId = ""
    var routeNo = ""
    var targetBsId: String? = nil
    var targetName: String? = nil
    var nextStopName: String? = nil
    var stopsLeft: Int? = nil
    var recents: [StopRefUi] = []
    var note = ""
    var alerted = false
    /// Stops of the ridden bus's direction (pick list).
    var stops: [RouteStop] = []
    var nextIndex = 0
    var vehicleLabel = ""
    /// Rising edge fires the success haptic (`.sensoryFeedback(.success)`) once and a local notification when backgrounded.
    var vibrate = false
}

enum NoticeKindUi: Equatable { case alert, prompt, toast, update, status }

struct NoticeUi: Equatable {
    let kind: NoticeKindUi
    let key: String
    let text: String
    let sub: String?
    let actions: [String]
}

enum RecentUi: Equatable, Identifiable {
    case stop(bsId: String, name: String)
    case route(routeNo: String, routeId: String, routeTCd: String?)
    var id: String {
        switch self {
        case .stop(let b, _): return "stop-" + b
        case .route(let n, _, _): return "route-" + n
        }
    }
}

enum FavSortUi: Equatable { case near, custom }

struct StartPositionUi: Equatable {
    let lat: Double
    let lng: Double
    /// "gps" | "cf" | "ipwho"
    let source: String
}

/// One drawable state of a vehicle (shared `MotionFrame`).
struct MotionFrameUi: Equatable {
    let lat: Double
    let lng: Double
    let headingDeg: Double
    /// Newest last.
    let trail: [MapPoint]
    let stopLevel: Bool
}

enum MotionSourceUi { case route, around, neighbor }

/// Per-frame vehicle replay (shared `MotionEngine`). The backend feeds it with every store update;
/// the map calls `frame` from a CADisplayLink (<= 30 fps) and moves a marker only if the result changed.
@MainActor
protocol MotionProviding: AnyObject {
    func frame(id: String, nowMs: Int64, metersPerPx: Double) -> MotionFrameUi?
    /// Ids the engine still tracks (use to decide which markers to keep).
    var knownIds: Set<String> { get }
}
