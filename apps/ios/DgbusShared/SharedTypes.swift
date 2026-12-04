import Foundation
#if canImport(ActivityKit)
import ActivityKit
#endif

/// Types shared by the app and the widget extension (compiled into both targets).
enum AppGroup {
    static let id = "group.com.hanggok.dgbus"
    static var defaults: UserDefaults { UserDefaults(suiteName: id) ?? .standard }
}

struct WidgetArrival: Codable, Equatable, Hashable {
    let routeNo: String
    let regionRaw: String      // daegu | gyeongsan | yeongcheon
    let express: Bool
    let minutesText: String
}

struct WidgetStop: Codable, Equatable {
    let stopId: String
    let name: String
    let regionRaw: String
    let arrivals: [WidgetArrival]
}

struct WidgetSnapshot: Codable, Equatable {
    var stops: [WidgetStop]
    var updatedAt: Date

    private static let key = "widget.snapshot"

    static func load() -> WidgetSnapshot? {
        guard let data = AppGroup.defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) { AppGroup.defaults.set(data, forKey: Self.key) }
    }
}

#if canImport(ActivityKit)
struct BusApproachAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var minutesText: String
        var stopsLeftText: String
    }
    var routeId: String
    var bsId: String
    var routeNo: String
    var regionRaw: String
    var express: Bool
    var stopName: String
}
#endif
