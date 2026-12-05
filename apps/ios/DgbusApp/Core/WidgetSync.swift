import Foundation
#if canImport(WidgetKit)
import WidgetKit
#endif
#if canImport(ActivityKit)
import ActivityKit
#endif

/// Mirrors favorite arrivals into the App Group for the widget, and drives the Live Activity.
@MainActor
enum WidgetSync {
    static func publish(favorites: [Favorite], arrivals: [String: [Arrival]]) {
        let stops = favorites.filter { $0.kind == .stop }.map { f in
            let stopId = f.id.hasPrefix("stop-") ? String(f.id.dropFirst(5)) : f.id
            return WidgetStop(stopId: stopId, name: f.name, regionRaw: f.region.rawValue,
                              arrivals: (arrivals[f.id] ?? []).prefix(3).map {
                WidgetArrival(routeNo: $0.routeNo, regionRaw: $0.region.rawValue, express: $0.express, minutesText: $0.minutesText)
            })
        }
        let snap = WidgetSnapshot(stops: stops, updatedAt: Date())
        guard WidgetSnapshot.load()?.stops != stops else { return }
        snap.save()
        #if canImport(WidgetKit)
        WidgetCenter.shared.reloadAllTimelines()
        #endif
    }

    /// Starts (or updates) the "bus approaching" Live Activity for one arrival.
    static func trackApproach(_ a: Arrival, stopId: String, stopName: String) {
        #if canImport(ActivityKit)
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let state = BusApproachAttributes.ContentState(minutesText: a.minutesText, stopsLeftText: a.stopsLeftText)
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(120))
        let isEnded = a.ended || a.minutesText == "운행종료"
        if let live = Activity<BusApproachAttributes>.activities.first(where: {
            $0.attributes.routeId == a.routeId && $0.attributes.bsId == stopId
        }) {
            Task {
                if isEnded {
                    await live.update(content)
                    await live.end(content, dismissalPolicy: .immediate)
                } else {
                    await live.update(content)
                }
            }
            return
        }
        guard !isEnded else { return }
        let attrs = BusApproachAttributes(routeId: a.routeId, bsId: stopId, routeNo: a.routeNo,
                                          regionRaw: a.region.rawValue, express: a.express, stopName: stopName)
        _ = try? Activity.request(attributes: attrs, content: content)
        #endif
    }

    /// Updates or ends running Live Activities for a stop when its arrivals refresh.
    static func refreshApproaches(_ arrivals: [Arrival], stopId: String) {
        #if canImport(ActivityKit)
        let byRoute = Dictionary(arrivals.map { ($0.routeId, $0) }, uniquingKeysWith: { first, _ in first })
        for live in Activity<BusApproachAttributes>.activities where live.attributes.bsId == stopId {
            guard let a = byRoute[live.attributes.routeId] else {
                Task { await live.end(nil, dismissalPolicy: .immediate) }
                continue
            }
            let state = BusApproachAttributes.ContentState(minutesText: a.minutesText, stopsLeftText: a.stopsLeftText)
            let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(120))
            let isEnded = a.ended || a.minutesText == "운행종료"
            Task {
                if isEnded {
                    await live.update(content)
                    await live.end(content, dismissalPolicy: .immediate)
                } else {
                    await live.update(content)
                }
            }
        }
        #endif
    }

    /// Ends any running Live Activity for the given route and stop.
    static func endApproach(routeId: String, bsId: String) {
        #if canImport(ActivityKit)
        for live in Activity<BusApproachAttributes>.activities where
            live.attributes.routeId == routeId && live.attributes.bsId == bsId
        {
            Task { await live.end(nil, dismissalPolicy: .immediate) }
        }
        #endif
    }

    // MARK: ride (drop-off) Live Activity

    /// Marks ride activities so they never mix with the stop-arrival ones (`bsId` carries this prefix).
    private static let ridePrefix = "ride:"

    /// Starts or updates the drop-off Live Activity while riding (called on every ride state change).
    static func trackRide(_ ride: RideUiState, routeId: String, region: Region, express: Bool) {
        #if canImport(ActivityKit)
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        guard ride.phase == .riding, let target = ride.targetBsId, !target.isEmpty else { return }
        let key = ridePrefix + target
        let left = ride.stopsLeft
        let minutesText: String
        if let left, left <= 1 { minutesText = "곧 내려요" }
        else if let left { minutesText = "\(left)정거장" }
        else { minutesText = "탑승 중" }
        let sub = ride.vehicleLabel.isEmpty ? "탑승 중" : "\(ride.vehicleLabel) 탑승 중"
        let state = BusApproachAttributes.ContentState(minutesText: minutesText, stopsLeftText: sub)
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(180))
        let current = Activity<BusApproachAttributes>.activities.filter {
            $0.attributes.routeId == routeId && $0.attributes.bsId.hasPrefix(ridePrefix)
        }
        if let live = current.first(where: { $0.attributes.bsId == key }) {
            Task { await live.update(content) }
            return
        }
        // The drop-off stop changed: replace the old activity.
        for old in current { Task { await old.end(nil, dismissalPolicy: .immediate) } }
        let attrs = BusApproachAttributes(routeId: routeId, bsId: key, routeNo: ride.routeNo,
                                          regionRaw: region.rawValue, express: express,
                                          stopName: ride.targetName ?? "")
        _ = try? Activity.request(attributes: attrs, content: content)
        #endif
    }

    /// Ends the ride Live Activity (ride ended, cancelled, or the route screen closed).
    static func endRide(routeId: String) {
        #if canImport(ActivityKit)
        for live in Activity<BusApproachAttributes>.activities where
            live.attributes.routeId == routeId && live.attributes.bsId.hasPrefix(ridePrefix)
        {
            Task { await live.end(nil, dismissalPolicy: .immediate) }
        }
        #endif
    }
}
