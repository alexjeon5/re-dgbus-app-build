import SwiftUI

/// Shared layout constants for the vertical route diagram rows.
enum RouteListMetrics {
    static let chipColumn: CGFloat = 58
    static let railColumn: CGFloat = 22
}

// MARK: - Stop row

struct RouteStopRow: View {
    let stop: RouteStop
    let passed: Bool
    let nearMe: Bool
    let rideTarget: Bool
    let distText: String?
    var isFirst: Bool = false
    var isLast: Bool = false
    var pickMode: Bool = false
    let onTap: () -> Void

    private var railColor: Color {
        passed && !rideTarget ? Tokens.passed : Tokens.fg
    }

    var body: some View {
        let highlighted = rideTarget || nearMe
        Button(action: onTap) {
            HStack(spacing: 8) {
                Color.clear.frame(width: RouteListMetrics.chipColumn)
                stopRail
                Text(stop.name)
                    .font(.system(size: 15, weight: highlighted || stop.vehicleHere ? .semibold : .regular))
                    .foregroundStyle(passed && !rideTarget ? Tokens.muted : Tokens.fg)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 4)
                if rideTarget {
                    Text("내릴 곳")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Tokens.accent)
                } else if let dist = distText, !dist.isEmpty {
                    Text(dist)
                        .font(.system(size: 12, weight: .semibold).monospacedDigit())
                        .foregroundStyle(Tokens.accent)
                }
                if !pickMode {
                    DgIconView(icon: .chevronRight, size: 14)
                        .foregroundStyle(Tokens.muted.opacity(0.7))
                }
            }
            .padding(.horizontal, 6)
            .frame(minHeight: Tokens.touch)
            .background(highlighted ? Tokens.accentSoft : Color.clear,
                        in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(stopAccessibilityLabel)
        .accessibilityHint(pickMode ? "내릴 정류장으로 선택" : "노선도 보기")
        .accessibilityAddTraits(rideTarget ? .isSelected : [])
    }

    private var stopRail: some View {
        ZStack {
            VStack(spacing: 0) {
                Rectangle()
                    .fill(isFirst ? Color.clear : railColor)
                    .frame(width: 3)
                Rectangle()
                    .fill(isLast ? Color.clear : railColor)
                    .frame(width: 3)
            }
            if rideTarget || nearMe {
                Circle()
                    .fill(Tokens.accent)
                    .overlay(Circle().stroke(Tokens.bg, lineWidth: 2.5))
                    .frame(width: 15, height: 15)
            } else if isFirst || isLast {
                Circle()
                    .fill(railColor)
                    .frame(width: 13, height: 13)
            } else {
                Circle()
                    .fill(Tokens.bg)
                    .overlay(Circle().stroke(railColor, lineWidth: 2.5))
                    .frame(width: 13, height: 13)
            }
        }
        .frame(width: RouteListMetrics.railColumn)
        .frame(maxHeight: .infinity)
    }

    private var stopAccessibilityLabel: String {
        var parts = [stop.name]
        if rideTarget { parts.append("내릴 곳") }
        else if let dist = distText, !dist.isEmpty { parts.append("내 근처 \(dist)") }
        if passed && !rideTarget { parts.append("지나감") }
        return parts.joined(separator: ", ")
    }
}

// MARK: - Bus row

struct RouteBusRow: View {
    let vehicle: VehiclePos
    let followed: Bool
    let passedBehind: Bool
    let meta: [String]
    let toMeText: String?
    let layers: MapLayersUi
    let onTap: () -> Void

    private var dimmed: Bool { passedBehind && !followed }
    private var stale: Bool {
        (vehicle.freshness == .delayed || vehicle.freshness == .lost) && !followed
    }

    private var plateText: String {
        if !layers[.showVno] { return "버스" }
        if !vehicle.plate.isEmpty { return vehicle.plate }
        if !vehicle.routeNo.isEmpty { return vehicle.routeNo }
        return vehicle.id
    }

    private var typeChipText: String? {
        if layers[.vehType] {
            return vehicle.lowFloor ? "저상" : "일반"
        }
        return vehicle.lowFloor ? "저상" : nil
    }

    private var modelLine: String? {
        guard layers[.vehType] else { return nil }
        var parts: [String] = []
        if let y = vehicle.modelYear, y >= 1900 && y <= 2099 {
            parts.append(String(format: "%02d년식", y % 100))
        }
        if let m = vehicle.model?.trimmingCharacters(in: .whitespacesAndNewlines), !m.isEmpty {
            parts.append(m)
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private var filteredMeta: [String] {
        meta.filter { part in
            if !layers[.showSpeed] && (part.hasSuffix("km/h") || part == "정차 중") { return false }
            if !layers[.showLiveTime] && part.hasSuffix("초 전") { return false }
            return true
        }
    }

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 8) {
                plateChip
                busRail
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline, spacing: 5) {
                        if let chip = typeChipText {
                            Text(chip)
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(Tokens.muted)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(chip == "일반" ? Tokens.bg2 : Color.clear, in: Capsule())
                                .overlay(Capsule().stroke(chip == "일반" ? Tokens.line : Tokens.muted, lineWidth: 1))
                        }
                        if !filteredMeta.isEmpty {
                            Text(filteredMeta.joined(separator: " · "))
                                .font(.system(size: 12))
                                .foregroundStyle(Tokens.muted)
                                .lineLimit(2)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    if let modelLine {
                        Text(modelLine)
                            .font(.system(size: 12))
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(2)
                    }
                    if let toMeText, !toMeText.isEmpty {
                        Text(toMeText)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(Tokens.accent)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)
            }
            .padding(.horizontal, 6)
            .padding(.vertical, followed ? 6 : 3)
            .frame(minHeight: Tokens.touch)
            .background(followed ? Tokens.accentSoft : Color.clear,
                        in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(busAccessibilityLabel)
        .accessibilityHint(followed ? "따라가기 해제" : "이 버스 따라가기")
        .accessibilityAddTraits(followed ? .isSelected : [])
    }

    private var plateChip: some View {
        Text(plateText)
            .font(.system(size: 12, weight: .bold).monospacedDigit())
            .foregroundStyle(followed ? Tokens.onAccent : Tokens.signFg)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .frame(width: RouteListMetrics.chipColumn, height: 26)
            .background(followed ? Tokens.accent : (dimmed ? Tokens.passed : Tokens.sign),
                        in: RoundedRectangle(cornerRadius: 5, style: .continuous))
            .opacity(stale ? 0.55 : 1)
    }

    private var busRail: some View {
        let half = followed && vehicle.seqKind == .next
        let topColor: Color = (dimmed || half) ? Tokens.passed : Tokens.fg
        let botColor: Color = dimmed ? Tokens.passed : Tokens.fg
        let dotFill: Color = followed ? Tokens.accent
            : (dimmed ? Tokens.passed : (vehicle.region == .gyeongsan ? Tokens.gs : Tokens.sign))
        return ZStack {
            VStack(spacing: 0) {
                Rectangle().fill(topColor).frame(width: 3)
                Rectangle().fill(botColor).frame(width: 3)
            }
            Circle()
                .fill(dotFill)
                .overlay(Circle().stroke(Tokens.bg, lineWidth: 2))
                .frame(width: 13, height: 13)
        }
        .frame(width: RouteListMetrics.railColumn)
        .frame(maxHeight: .infinity)
    }

    private var busAccessibilityLabel: String {
        var parts = [vehicle.routeNo, plateText].filter { !$0.isEmpty }
        if let chip = typeChipText { parts.append(chip) }
        if !filteredMeta.isEmpty { parts.append(filteredMeta.joined(separator: ", ")) }
        if let toMeText, !toMeText.isEmpty { parts.append(toMeText) }
        if followed { parts.append("따라가는 중") }
        return parts.joined(separator: " ")
    }
}

// MARK: - Fork rows (merged branch list)

struct RouteForkHeadRow: View {
    let key: String
    let open: Bool
    let label: String
    let busCount: Int
    let onToggle: () -> Void

    var body: some View {
        Button(action: onToggle) {
            HStack(spacing: 8) {
                Color.clear.frame(width: RouteListMetrics.chipColumn)
                RouteDashedRail()
                Text((open ? "▾ " : "▸ ") + label)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Tokens.muted)
                    .lineLimit(1)
                Spacer(minLength: 4)
                if busCount > 0 {
                    Text("버스 \(busCount)대")
                        .font(.system(size: 12, weight: .semibold).monospacedDigit())
                        .foregroundStyle(Tokens.accent)
                }
            }
            .padding(.horizontal, 6)
            .frame(minHeight: Tokens.touch)
            .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(busCount > 0 ? "\(label), 버스 \(busCount)대" : label)
        .accessibilityValue(open ? "펼쳐짐" : "접힘")
    }
}

struct RouteForkBranchRow: View {
    let label: String

    var body: some View {
        HStack(spacing: 8) {
            Color.clear.frame(width: RouteListMetrics.chipColumn)
            Rectangle()
                .fill(Tokens.fg.opacity(0.35))
                .frame(width: 3)
                .frame(width: RouteListMetrics.railColumn)
                .frame(maxHeight: .infinity)
            Text(label)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Tokens.fg)
                .lineLimit(1)
            Spacer(minLength: 4)
        }
        .padding(.horizontal, 6)
        .frame(minHeight: 30)
    }
}

private struct RouteDashedRail: View {
    var body: some View {
        GeometryReader { geo in
            Path { p in
                p.move(to: CGPoint(x: geo.size.width / 2, y: 0))
                p.addLine(to: CGPoint(x: geo.size.width / 2, y: geo.size.height))
            }
            .stroke(Tokens.fg.opacity(0.35), style: StrokeStyle(lineWidth: 3, dash: [4, 4]))
        }
        .frame(width: RouteListMetrics.railColumn)
    }
}

// MARK: - Near pin block

struct RouteNearPinView: View {
    let pin: NearPinUi
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(pin.label)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Tokens.accent)
                        .lineLimit(1)
                    Text(pin.stopName)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    if !pin.meta.isEmpty {
                        Text(pin.meta)
                            .font(.system(size: 12))
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 8)
                Text(pin.eta)
                    .font(pin.pre
                          ? .system(size: 12, weight: .medium)
                          : .system(size: 22, weight: .bold).monospacedDigit())
                    .foregroundStyle(pin.pre ? Tokens.muted : Tokens.accent)
                    .lineLimit(pin.pre ? 2 : 1)
                    .multilineTextAlignment(.trailing)
                    .minimumScaleFactor(0.75)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: Tokens.touch, alignment: .leading)
            .background(Tokens.accentSoft, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(pin.label) \(pin.stopName), \(pin.meta), \(pin.eta)")
        .accessibilityHint("정류장 도착 정보 보기")
    }
}

// MARK: - Gap strip (headway distribution)

struct RouteGapStripView: View {
    let strip: GapStripUi

    var body: some View {
        VStack(spacing: 4) {
            GeometryReader { geo in
                let w = max(1, geo.size.width)
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Tokens.fg.opacity(0.8))
                        .frame(height: 4)
                    if let me = strip.meFraction {
                        let clamped = CGFloat(min(max(me, 0), 1))
                        Circle()
                            .fill(Tokens.bg)
                            .overlay(Circle().stroke(Tokens.accent, lineWidth: 3))
                            .frame(width: 16, height: 16)
                            .offset(x: clamped * (w - 16))
                    }
                    ForEach(Array(strip.busFractions.enumerated()), id: \.offset) { _, frac in
                        let clamped = CGFloat(min(max(frac, 0), 1))
                        Circle()
                            .fill(Tokens.sign)
                            .overlay(Circle().stroke(Tokens.bg, lineWidth: 2))
                            .frame(width: 12, height: 12)
                            .offset(x: clamped * (w - 12))
                    }
                }
                .frame(maxHeight: .infinity)
            }
            .frame(height: 18)

            HStack(spacing: 8) {
                Text(strip.startName)
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
                    .lineLimit(1)
                Spacer(minLength: 8)
                Text(strip.endName)
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
                    .lineLimit(1)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("배차 간격, \(strip.startName)에서 \(strip.endName), 버스 \(strip.busFractions.count)대")
    }
}
