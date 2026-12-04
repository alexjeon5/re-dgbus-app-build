import SwiftUI

/// Shared formatting helpers for the stop screen.
enum StopFormatting {
    /// Region from official `routeTCd` only (never inferred from route number).
    static func region(routeTCd: String?, fallback: Region = .unknown) -> Region {
        switch routeTCd {
        case "G", "91": return .gyeongsan
        case "Y", "93": return .yeongcheon
        case "1", "2", "3", "4", "6", "7": return .daegu
        default: return fallback
        }
    }

    static func isExpressRouteNo(_ routeNo: String) -> Bool {
        let trimmed = routeNo.trimmingCharacters(in: .whitespaces)
        return trimmed.hasPrefix("급") || trimmed.hasPrefix("직행")
    }

    /// Strips a redundant "저상" token from `BusLineUi.text` when rendering a dedicated low-floor tag.
    static func splitLowFloor(_ text: String, lowFloor: Bool?) -> (text: String, lowFloorTag: Bool) {
        let showTag = (lowFloor == true)
        guard showTag else { return (text, false) }
        let parts = text
            .components(separatedBy: " · ")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && $0 != "저상" }
        return (parts.joined(separator: " · "), true)
    }

    /// Splits a pre-departure string ("18분 뒤 출발", "14:34 출발") into top text and bottom "출발".
    static func splitDeparture(_ text: String) -> (main: String, suffix: String?) {
        let trimmed = text.trimmingCharacters(in: .whitespaces)
        if trimmed.hasSuffix(" 출발") {
            let main = String(trimmed.dropLast(" 출발".count)).trimmingCharacters(in: .whitespaces)
            return (main.isEmpty ? "기점" : main, "출발")
        }
        if trimmed == "출발" {
            return ("기점", "출발")
        }
        return (trimmed, nil)
    }

    static func isInactiveEta(_ text: String) -> Bool {
        text.isEmpty || text == "—" || text == "운행종료" || text == "운행 종료" || text == "운행 안 함" || text == "도착 예정 없음"
    }
}

/// Compact "저상" badge used in the current-route block and arrival rows.
struct StopLowFloorTag: View {
    var body: some View {
        Text("저상")
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(Tokens.accent)
            .padding(.horizontal, 5)
            .padding(.vertical, 1)
            .background(Tokens.accentSoft, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
            .fixedSize()
    }
}

/// Current-route block shown above the stop arrival list when opened from a route screen.
struct StopCurrentBlock: View {
    let block: CurRouteBlockUi
    let showVehicleNo: Bool
    let onTapRoute: (() -> Void)?
    let onFollow: (String) -> Void
    let onReverse: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let onTapRoute {
                Button(action: onTapRoute) {
                    cardContent
                }
                .buttonStyle(.plain)
                .accessibilityLabel("노선도 보기")
            } else {
                cardContent
            }
            if block.followVehicleId != nil || block.reverseDir != nil {
                actions
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
    }

    private var actions: some View {
        HStack(spacing: 8) {
            if let id = block.followVehicleId {
                StopActionButton(title: "이 버스 따라가기", primary: true) { onFollow(id) }
            }
            if let dir = block.reverseDir {
                StopActionButton(title: "반대 방향", primary: false) { onReverse(dir) }
            }
            Spacer(minLength: 0)
        }
    }

    private var cardContent: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(block.title)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Tokens.fg)
                .lineLimit(1)

            ForEach(Array(block.buses.enumerated()), id: \.offset) { idx, bus in
                busRow(bus, first: idx == 0)
            }

            if let trackIndex = block.trackIndex, block.trackLength > 0 {
                StopTrackBar(index: trackIndex, length: block.trackLength)
                    .padding(.top, 2)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }

    private func busRow(_ bus: BusLineUi, first: Bool) -> some View {
        let split = StopFormatting.splitLowFloor(bus.text, lowFloor: bus.lowFloor)
        let inactive = StopFormatting.isInactiveEta(bus.gapText)
        return HStack(alignment: .firstTextBaseline, spacing: 6) {
            if !bus.gapText.isEmpty {
                Text(bus.gapText)
                    .font(.system(size: first ? 15 : 14, weight: first ? .bold : .semibold).monospacedDigit())
                    .foregroundStyle(inactive ? Tokens.muted : (first ? Tokens.accent : Tokens.fg))
                    .fixedSize()
            }
            if !split.text.isEmpty {
                Text(split.text)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(Tokens.fg)
                    .lineLimit(1)
            }
            if split.lowFloorTag {
                StopLowFloorTag()
            }
            Spacer(minLength: 4)
            if showVehicleNo, let vno = bus.vehicleNo, !vno.isEmpty {
                Text(vno)
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .foregroundStyle(Tokens.muted)
                    .fixedSize()
            }
        }
    }
}

/// Outlined action button of the stop screen (web `.sr-act`): 36pt look, 44pt touch target.
struct StopActionButton: View {
    let title: String
    let primary: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: primary ? .semibold : .regular))
                .foregroundStyle(primary ? Tokens.bg : Tokens.fg)
                .lineLimit(1)
                .padding(.horizontal, 16)
                .frame(height: 36)
                .background(primary ? Tokens.fg : Color.clear,
                            in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .stroke(primary ? Tokens.fg : Tokens.line, lineWidth: 1)
                )
                .frame(minHeight: Tokens.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// Small 5-stop progress track toward the current stop (`trackIndex` in `-1...trackLength`).
struct StopTrackBar: View {
    let index: Int
    let length: Int

    var body: some View {
        let span = max(1, length)
        let isFar = index < 0
        let clamped = max(0, min(span, index))
        let busFraction = CGFloat(clamped) / CGFloat(span)

        VStack(spacing: 2) {
            GeometryReader { geo in
                let pad: CGFloat = 8
                let usable = max(1, geo.size.width - pad * 2)
                let midY = geo.size.height / 2

                ZStack(alignment: .leading) {
                    Rectangle()
                        .fill(Tokens.fg.opacity(0.75))
                        .frame(width: usable, height: 2)
                        .position(x: pad + usable / 2, y: midY)

                    ForEach(0..<span, id: \.self) { k in
                        let frac = CGFloat(k) / CGFloat(span)
                        let passed = !isFar && k < clamped
                        Circle()
                            .fill(Tokens.bg)
                            .overlay(
                                Circle().strokeBorder(passed ? Tokens.passed : Tokens.fg, lineWidth: 2)
                            )
                            .frame(width: 8, height: 8)
                            .position(x: pad + usable * frac, y: midY)
                    }

                    Circle()
                        .fill(Tokens.fg)
                        .frame(width: 12, height: 12)
                        .position(x: pad + usable, y: midY)

                    Circle()
                        .fill(Tokens.accent)
                        .overlay(
                            Circle().strokeBorder(Tokens.bg2, lineWidth: 2)
                        )
                        .frame(width: 14, height: 14)
                        .opacity(isFar ? 0.45 : 1)
                        .position(x: pad + usable * busFraction, y: midY)
                }
            }
            .frame(height: 16)

            HStack {
                Text(isFar ? "" : "\(span)정거장 전")
                Spacer()
                Text("현위치")
            }
            .font(.system(size: 11))
            .foregroundStyle(Tokens.muted)
        }
        .accessibilityHidden(true)
    }
}
