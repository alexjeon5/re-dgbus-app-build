import SwiftUI

enum Destination: Hashable {
    case route(String, routeNo: String? = nil)
    case stop(String)
}

/// Panel navigation state. Phones show the top destination; wide screens show the newest
/// route and the newest stop side by side.
@MainActor
final class Router: ObservableObject {
    @Published var stack: [Destination] = []
    @Published var showSearch = false
    @Published var showSettings = false
    @Published var wide = false
    @Published var mapFocus: MapFocus?

    func focusMap(lat: Double, lng: Double) {
        mapFocus = MapFocus(lat: lat, lng: lng)
    }

    func push(_ d: Destination) {
        if stack.last != d { stack.append(d) }
    }
    func pop() { _ = stack.popLast() }
    func clear() { stack.removeAll() }

    func closeRoute() {
        if wide {
            stack.removeAll {
                if case .route = $0 { return true }
                return false
            }
        } else {
            pop()
        }
    }

    func closeStop() {
        if wide {
            stack.removeAll {
                if case .stop = $0 { return true }
                return false
            }
        } else {
            pop()
        }
    }

    var topRoute: (id: String, routeNo: String?)? {
        for d in stack.reversed() { if case .route(let id, let routeNo) = d { return (id, routeNo) } }
        return nil
    }
    var topStop: String? {
        for d in stack.reversed() { if case .stop(let id) = d { return id } }
        return nil
    }

    /// dgbus://route/<id>, dgbus://stop/<bsId> (widget and Live Activity taps).
    func open(url: URL) {
        guard url.scheme == "dgbus", let host = url.host else { return }
        let id = url.lastPathComponent
        guard !id.isEmpty, id != "/" else { return }
        switch host {
        case "route": push(.route(id))
        case "stop": push(.stop(id))
        default: break
        }
    }
}
