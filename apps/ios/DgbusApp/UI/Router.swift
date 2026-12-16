import SwiftUI

struct RouteStopFocus: Equatable {
    let id = UUID()
    let routeId: String
    let bsId: String
    let lat: Double?
    let lng: Double?
}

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
    /// A stop the open route screen should scroll to, highlight and centre once its list is loaded.
    @Published var routeFocus: RouteStopFocus?
    @Published var notice: String?
    /// Bumped for every user-visible error toast (drives the `.error` haptic).
    @Published private(set) var errorTick = 0
    private var noticeTask: Task<Void, Never>?

    /// Centre the map; `zoom` is a minimum (zoom in only), `keepZoom` leaves the zoom alone.
    func focusMap(lat: Double, lng: Double, zoom: Double? = nil, keepZoom: Bool = false) {
        mapFocus = MapFocus(lat: lat, lng: lng, zoom: zoom, keepZoom: keepZoom)
    }

    /// Open a route from a stop's arrival row: that stop is scrolled to, highlighted and centred (web `anchorRouteStop`).
    func openRoute(_ routeId: String, routeNo: String?, atStop bsId: String, lat: Double?, lng: Double?) {
        routeFocus = RouteStopFocus(routeId: routeId, bsId: bsId, lat: lat, lng: lng)
        push(.route(routeId, routeNo: routeNo))
    }

    /// One short message (web toast, 3.8 s).
    func toast(_ text: String, error: Bool = false) {
        if error { errorTick += 1 }
        notice = text
        noticeTask?.cancel()
        noticeTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_800_000_000)
            if !Task.isCancelled { self?.notice = nil }
        }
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

    /// dgbus://route/<id or routeNo>, dgbus://stop/<bsId> (widget, Live Activity, and deep links).
    func open(url: URL) {
        guard url.scheme == "dgbus", let host = url.host else { return }
        let id = url.lastPathComponent.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !id.isEmpty, id != "/" else { return }
        // A link opened while the search / settings sheet is up must land on the map screens.
        showSearch = false
        showSettings = false
        switch host {
        case "route":
            let queryRouteNo = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                .queryItems?.first(where: { $0.name == "routeNo" })?.value?
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if let queryRouteNo, !queryRouteNo.isEmpty {
                push(.route(id, routeNo: queryRouteNo))
            } else if Self.looksLikeRouteId(id) {
                push(.route(id, routeNo: nil))
            } else {
                push(.route(id, routeNo: id))
            }
        case "stop":
            push(.stop(id))
        default:
            break
        }
    }

    private static func looksLikeRouteId(_ s: String) -> Bool {
        let parts = s.split(separator: ",")
        guard !parts.isEmpty else { return false }
        return parts.allSatisfy { $0.count >= 8 && $0.allSatisfy(\.isNumber) }
    }
}
