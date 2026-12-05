import Foundation

/// The seam between the SwiftUI app and the shared Kotlin module.
/// `FakeBackend` (sample data) always compiles; `SharedBackend` needs Shared.xcframework
/// and is selected by the DGBUS_SHARED compile flag.
@MainActor
protocol DgbusBackend: AnyObject {
    /// Last failure the shared core swallowed instead of aborting (settings footer, for bug reports).
    var lastError: String? { get }
    var connection: Store<ConnectionState> { get }
    var auth: Store<AuthState> { get }
    var favorites: Store<[Favorite]> { get }
    var theme: Store<ThemePref> { get }
    var layers: Store<MapLayersUi> { get }
    /// All stops (map dots, z >= 15).
    var catalog: Store<[CatalogStopPos]> { get }

    /// Persisted stop-favourite order mode (shared `FavoritesStore.sort`).
    var favSort: Store<FavSortUi> { get }
    var recents: Store<[RecentUi]> { get }
    /// The one notice bar (alert > prompt > toast > update > status); nil = none.
    var notices: Store<NoticeUi?> { get }

    func homeStore() -> Store<HomeUiState>
    /// Route stores are cached per routeId so `rideStore` and `stopStore(routeContext:)` share the instance.
    func routeStore(routeId: String, routeNo: String?) -> Store<RouteUiState>
    /// `routeContextId`: the open route screen's id (current-route block + track on the stop screen).
    func stopStore(bsId: String, routeContextId: String?) -> Store<StopUiState>
    /// Ride controller of an open route screen (shared `RideController`).
    func rideStore(routeId: String) -> Store<RideUiState>
    /// Vehicle replay engines fed by the stores: `.home` for the around buses, `.route(id)` for an open route.
    func motionHome() -> MotionProviding
    func motionRoute(routeId: String) -> MotionProviding
    /// GPS fix if given, else geo-IP (shared `Dgbus.startPosition`).
    func startPosition(gpsLat: Double?, gpsLng: Double?) async -> StartPositionUi?
    func searchStore() -> Store<SearchUiState>

    func onForeground()
    func onBackground()

    func loginUrl() -> URL?
    func completeLogin(callbackUrl: String) async -> Bool
    func logout() async
}

extension DgbusBackend {
    func routeStore(routeId: String) -> Store<RouteUiState> {
        routeStore(routeId: routeId, routeNo: nil)
    }
    func stopStore(bsId: String) -> Store<StopUiState> { stopStore(bsId: bsId, routeContextId: nil) }
}

@MainActor
enum BackendFactory {
    static func make() -> DgbusBackend {
        #if DGBUS_SHARED
        return SharedBackend()
        #else
        return FakeBackend()
        #endif
    }
}

extension DgbusBackend {
    var lastError: String? { nil }
}
