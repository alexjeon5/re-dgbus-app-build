import ActivityKit
import WidgetKit
import SwiftUI

struct BusApproachLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: BusApproachAttributes.self) { context in
            HStack(spacing: 12) {
                WidgetSign(no: context.attributes.routeNo, regionRaw: context.attributes.regionRaw,
                           express: context.attributes.express)
                VStack(alignment: .leading, spacing: 2) {
                    Text(context.attributes.stopName).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                    if !context.state.stopsLeftText.isEmpty {
                        Text(context.state.stopsLeftText).font(.system(size: 13)).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                Text(context.state.minutesText).font(.system(size: 22, weight: .bold))
            }
            .padding(16)
            .widgetURL(URL(string: "dgbus://route/\(context.attributes.routeId)"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    WidgetSign(no: context.attributes.routeNo, regionRaw: context.attributes.regionRaw,
                               express: context.attributes.express)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(context.state.minutesText).font(.system(size: 20, weight: .bold))
                }
                DynamicIslandExpandedRegion(.bottom) {
                    let subtitle = context.state.stopsLeftText.isEmpty
                        ? context.attributes.stopName
                        : "\(context.attributes.stopName) · \(context.state.stopsLeftText)"
                    Text(subtitle).font(.system(size: 13)).lineLimit(1)
                }
            } compactLeading: {
                Text(context.attributes.routeNo).font(.system(size: 13, weight: .bold))
            } compactTrailing: {
                Text(context.state.minutesText).font(.system(size: 13, weight: .semibold))
            } minimal: {
                Image(systemName: "bus.fill")
            }
            .widgetURL(URL(string: "dgbus://route/\(context.attributes.routeId)"))
        }
    }
}
