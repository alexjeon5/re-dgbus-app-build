import Combine
import SwiftUI

@main
struct DgbusApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var env = AppEnvironment()

    var body: some Scene {
        WindowGroup {
            RootView(env: env)
                .environmentObject(env)
                .environmentObject(env.router)
                .environmentObject(env.backend.theme)
                .environmentObject(env.backend.layers)
                .environmentObject(env.backend.favorites)
                .environmentObject(env.backend.auth)
                .environmentObject(env.backend.server)
                .environmentObject(env.backend.notices)
                .preferredColorScheme(env.scheme)
                .onOpenURL { env.router.open(url: $0) }
                .onChange(of: scenePhase) { _, next in
                    switch next {
                    case .active: env.backend.onForeground()
                    case .background: env.backend.onBackground()
                    case .inactive: break
                    @unknown default: break
                    }
                }
        }
    }
}

/// Holds the backend (fake or shared) for the whole process.
@MainActor
final class AppEnvironment: ObservableObject {
    let backend: DgbusBackend = BackendFactory.make()
    let router = Router()

    var scheme: ColorScheme? {
        switch backend.theme.state {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    init() {
        // The theme store is its own ObservableObject; republish so `scheme` re-evaluates.
        themeObserver = backend.theme.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
    private var themeObserver: Any?
}
