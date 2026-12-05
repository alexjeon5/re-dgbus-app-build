import SwiftUI

/// Creates a screen store from the backend on first appearance (the environment is not
/// readable in `init`), keeps it for the view's lifetime, and starts/stops it with the view.
struct StoreLoader<S: Equatable, Content: View>: View {
    let make: @MainActor (DgbusBackend) -> Store<S>
    @ViewBuilder let content: @MainActor (Store<S>) -> Content
    @EnvironmentObject private var env: AppEnvironment
    @State private var store: Store<S>?

    var body: some View {
        Group {
            if let store {
                content(store)
                    .onAppear { store.start() }
                    .onDisappear { store.stop() }
            } else {
                Color.clear
            }
        }
        .onAppear { if store == nil { store = make(env.backend) } }
    }
}
