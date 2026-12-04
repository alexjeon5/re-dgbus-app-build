import WidgetKit
import SwiftUI
import UIKit

struct StopEntry: TimelineEntry {
    let date: Date
    let stops: [WidgetStop]
}

struct StopProvider: TimelineProvider {
    private static let sample = [WidgetStop(stopId: "7001", name: "반월당", regionRaw: "daegu", arrivals: [
        WidgetArrival(routeNo: "401", regionRaw: "daegu", express: false, minutesText: "3분"),
        WidgetArrival(routeNo: "급행1", regionRaw: "daegu", express: true, minutesText: "7분"),
    ])]

    func placeholder(in context: Context) -> StopEntry { StopEntry(date: Date(), stops: Self.sample) }

    func getSnapshot(in context: Context, completion: @escaping (StopEntry) -> Void) {
        completion(StopEntry(date: Date(), stops: WidgetSnapshot.load()?.stops ?? Self.sample))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<StopEntry>) -> Void) {
        let entry = StopEntry(date: Date(), stops: WidgetSnapshot.load()?.stops ?? [])
        completion(Timeline(entries: [entry], policy: .after(Date().addingTimeInterval(5 * 60))))
    }
}

private func adaptiveColor(light: UInt32, dark: UInt32) -> Color {
    Color(uiColor: UIColor { trait in
        let hex = trait.userInterfaceStyle == .dark ? dark : light
        return UIColor(
            red: CGFloat((hex >> 16) & 0xff) / 255,
            green: CGFloat((hex >> 8) & 0xff) / 255,
            blue: CGFloat(hex & 0xff) / 255,
            alpha: 1
        )
    })
}

private enum WidgetTokens {
    static let sign = adaptiveColor(light: 0x34373c, dark: 0x4a4e55)
    static let gs = adaptiveColor(light: 0x7dbc2f, dark: 0x7dbc2f)
    static let yc = adaptiveColor(light: 0xe9a23b, dark: 0xe9a23b)
    static let exp = adaptiveColor(light: 0xc8323a, dark: 0xe2575c)
}

private func signColor(_ regionRaw: String) -> Color {
    switch regionRaw {
    case "gyeongsan": return WidgetTokens.gs
    case "yeongcheon": return WidgetTokens.yc
    default: return WidgetTokens.sign
    }
}

struct WidgetSign: View {
    let no: String
    let regionRaw: String
    let express: Bool
    var body: some View {
        Text(no).font(.system(size: 13, weight: .bold)).foregroundStyle(regionRaw == "gyeongsan" ? Color(red: 0.114, green: 0.118, blue: 0.125) : .white)
            .padding(.horizontal, 6).frame(minWidth: 40, minHeight: 22)
            .background(signColor(regionRaw))
            .overlay(alignment: .leading) {
                if express { WidgetTokens.exp.frame(width: 3) }
            }
            .clipShape(RoundedRectangle(cornerRadius: 6))
    }
}

struct FavoriteStopWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: StopEntry

    var body: some View {
        Group {
            if entry.stops.isEmpty {
                Image(systemName: "star")
                    .font(.system(size: 24))
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                let count = family == .systemSmall ? 1 : 2
                let maxArrivals = family == .systemSmall ? 3 : 2
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(entry.stops.prefix(count).enumerated()), id: \.offset) { _, stop in
                        if family == .systemMedium, let url = URL(string: "dgbus://stop/\(stop.stopId)") {
                            Link(destination: url) {
                                stopBlock(stop, maxArrivals: maxArrivals)
                            }
                            .buttonStyle(.plain)
                        } else {
                            stopBlock(stop, maxArrivals: maxArrivals)
                        }
                    }
                    Spacer(minLength: 0)
                }
            }
        }
        .widgetURL(family == .systemSmall ? entry.stops.first.flatMap { URL(string: "dgbus://stop/\($0.stopId)") } : nil)
        .containerBackground(.fill.tertiary, for: .widget)
    }

    @ViewBuilder
    private func stopBlock(_ stop: WidgetStop, maxArrivals: Int) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(stop.name).font(.system(size: 13, weight: .semibold)).lineLimit(1)
            ForEach(Array(stop.arrivals.prefix(maxArrivals).enumerated()), id: \.offset) { _, a in
                HStack {
                    WidgetSign(no: a.routeNo, regionRaw: a.regionRaw, express: a.express)
                    Spacer()
                    Text(a.minutesText).font(.system(size: 15, weight: .semibold))
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct FavoriteStopWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "FavoriteStopWidget", provider: StopProvider()) {
            FavoriteStopWidgetView(entry: $0)
        }
        .configurationDisplayName("즐겨찾기 정류장")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
