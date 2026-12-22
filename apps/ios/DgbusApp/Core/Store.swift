import Foundation
import SwiftUI

/// One-way intents the UI can send to any store. Stores ignore intents they do not handle.
enum StoreIntent {
    case location(lat: Double, lng: Double)
    case mapMoved(lat: Double, lng: Double, radius: Double)
    case selectBranch(String?)
    case followVehicle(String?)
    case query(String)
    case addFavorite(Favorite)
    case removeFavorite(String)
    case moveFavorite(from: Int, to: Int)
    case setTheme(ThemePref)
    case setServer(ServerUi)
    /// Closes the announcement of a new build.
    case updateLater
    case setLayer(LayerKeyUi, Bool)
    // home
    case backToMe
    case selectNearStop(String)
    case refreshCards(force: Bool)
    case setFavSort(FavSortUi)
    case updateFavorite(id: String, alias: String?, routes: [String]?)
    case moveFavoriteBy(id: String, delta: Int)
    case toggleStopFavorite(bsId: String, name: String, lat: Double?, lng: Double?)
    case toggleRouteFavorite(routeNo: String, routeId: String, routeTCd: String, dir: String?)
    // route
    case setDir(String)
    case setBranch(String?)
    case toggleFork(String)
    case meMoved(lat: Double, lng: Double, accuracy: Double?)
    case meLost
    // stop
    case refresh
    case toggleGroup(String)
    // ride (Store<RideUiState>)
    case rideFix(lat: Double, lng: Double, accuracy: Double?)
    case rideTick
    case rideAccept, rideDismiss, rideConfirm, rideChangeTarget
    /// Manual start on the followed bus (follow bar "탑승하기"): straight to picking the drop-off stop.
    case rideStart(vehicleId: String)
    case rideEnd(message: String?)
    case ridePick(String)
    // notices / recents (Store<NoticeUi?> / Store<[RecentUi]>)
    case noticeTick
    case noticeClear(String)
    case pushRecent(RecentUi)
    case removeRecent(RecentUi)
    case clearRecents
}

/// Observable wrapper over a shared-module `StateFlow` (or the fake's stream).
/// The UI calls `start()` / `stop()` on appear / disappear.
@MainActor
final class Store<S: Equatable>: ObservableObject {
    @Published private(set) var state: S
    private let onStart: () -> Void
    private let onStop: () -> Void
    private let sender: (StoreIntent) -> Void
    nonisolated(unsafe) private var task: Task<Void, Never>?

    init(initial: S,
         updates: AsyncStream<S>,
         start: @escaping () -> Void = {},
         stop: @escaping () -> Void = {},
         send: @escaping (StoreIntent) -> Void = { _ in }) {
        state = initial
        onStart = start
        onStop = stop
        sender = send
        task = Task { [weak self] in
            for await next in updates {
                guard let self else { return }
                if self.state != next { self.state = next }
            }
        }
    }

    deinit { task?.cancel() }

    func start() { onStart() }
    func stop() { onStop() }
    func send(_ intent: StoreIntent) { sender(intent) }
}
