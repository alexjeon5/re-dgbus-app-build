import SwiftUI

/// Route number sign: region colour, express gets the red edge.
struct RouteSign: View {
    private static let gyeongsanFg = Color(red: 0x1d / 255.0, green: 0x1e / 255.0, blue: 0x20 / 255.0)

    let no: String
    let region: Region
    var express = false

    var body: some View {
        Text(no)
            .font(.system(size: 13, weight: .bold))
            .foregroundStyle(region == .gyeongsan ? Self.gyeongsanFg : Tokens.signFg)
            .padding(.horizontal, 8)
            .frame(minWidth: Tokens.signMinWidth, minHeight: 26)
            .background(Tokens.region(region))
            .overlay(alignment: .leading) {
                if express { Tokens.exp.frame(width: 4) }
            }
            .clipShape(RoundedRectangle(cornerRadius: Tokens.radiusSign))
    }
}

struct ArrivalRow: View {
    let arrival: Arrival

    var body: some View {
        HStack(spacing: 12) {
            RouteSign(no: arrival.routeNo, region: arrival.region, express: arrival.express)
            VStack(alignment: .leading, spacing: 2) {
                Text(arrival.destination).font(.system(size: 15)).lineLimit(1)
                if !arrival.stopsLeftText.isEmpty {
                    Text(arrival.stopsLeftText).font(.system(size: 13)).foregroundStyle(Tokens.muted)
                }
            }
            Spacer(minLength: 8)
            if arrival.lowFloor { Image(systemName: "figure.roll").foregroundStyle(Tokens.muted) }
            Text(arrival.minutesText)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(arrival.ended ? Tokens.muted : Tokens.accent)
        }
        .frame(minHeight: Tokens.touch)
        .contentShape(Rectangle())
    }
}

struct IconButton: View {
    let systemName: String
    let label: String
    let action: @MainActor () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(Tokens.fg)
                .frame(width: Tokens.iconButton, height: Tokens.iconButton)
                .glassCircle()
                .frame(minWidth: Tokens.touch, minHeight: Tokens.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Dismissed with a short non-blocking banner; shown only when the link is not live.
struct ConnectionBanner: View {
    let state: ConnectionState

    var body: some View {
        if let text {
            Text(text)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Tokens.warn)
                .padding(.horizontal, 12).frame(height: Tokens.chip)
                .glassSurface(cornerRadius: Tokens.chip / 2)
        }
    }

    private var text: String? {
        switch state {
        case .live, .connecting, .polling: return nil
        case .offline: return "오프라인"
        case .updateRequired: return "업데이트 필요"
        }
    }
}
