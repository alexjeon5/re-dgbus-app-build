import Foundation

/// The seam between the SwiftUI app and the shared Kotlin module.
/// `FakeBackend` (sample data) always compiles; `SharedBackend` needs Shared.xcframework
/// and is selected by the DGBUS_SHARED compile flag.
@MainActor
protocol DgbusBackend: AnyObject {
    var connection: Store<ConnectionState> { get }
    var auth: Store<AuthState> { get }
    var favorites: Store<[Favorite]> { get }
    var theme: Store<ThemePref> { get }
    var layers: Store<MapLayersUi> { get }
    /// All stops (map dots, z >= 15).
    var catalog: Store<[CatalogStopPos]> { get }

    func homeStore() -> Store<HomeUiState>
    func routeStore(routeId: String, routeNo: String?) -> Store<RouteUiState>
    func stopStore(bsId: String) -> Store<StopUiState>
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
