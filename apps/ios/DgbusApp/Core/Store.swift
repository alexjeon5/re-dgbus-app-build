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
    case setLayer(LayerKeyUi, Bool)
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
