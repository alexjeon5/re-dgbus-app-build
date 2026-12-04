import SwiftUI

/// Fixed trailing column widths shared by the section header and every arrival row so columns stay aligned.
enum StopColumnLayout {
    static let signWidth: CGFloat = 52
    static let t1Width: CGFloat = 74
    static let t2Width: CGFloat = 58
}

/// Column header above the arrival groups ("빠른 순 · N개 노선" / "정차 노선", "이번 차", "다음 차").
struct StopListHeader: View {
    let label: String
    let showNextBus: Bool

    var body: some View {
        HStack(spacing: 8) {
            Text(label.isEmpty ? "정차 노선" : label)
                .frame(maxWidth: .infinity, alignment: .leading)
                .lineLimit(1)
            Text("이번 차")
                .frame(width: StopColumnLayout.t1Width, alignment: .trailing)
            Text("다음 차")
                .frame(width: StopColumnLayout.t2Width, alignment: .trailing)
                .opacity(showNextBus ? 1 : 0)
                .accessibilityHidden(!showNextBus)
        }
        .font(.system(size: 12, weight: .semibold))
        .foregroundStyle(Tokens.muted)
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }
}

/// One grouped route section: collapsible head row plus indented children when open.
struct StopArrivalGroupView: View {
    let group: ArrivalGroupUi
    let region: Region
    let accentFirst: Bool
    let showNextBus: Bool
    let onToggleGroup: () -> Void
    let onOpenRoute: (ArrivalRowUi) -> Void
    let approachForRow: (ArrivalRowUi) -> Arrival?
    let onTrackApproach: (Arrival) -> Void

    var body: some View {
        let hasChildren = !group.children.isEmpty

        StopArrivalRowView(
            routeNo: group.routeNo,
            region: region,
            express: group.express,
            row: group.head,
            isVariant: false,
            hasChildren: hasChildren,
            isOpen: group.open,
            accentFirst: accentFirst,
            showNextBus: showNextBus,
            action: {
                if hasChildren {
                    onToggleGroup()
                } else {
                    onOpenRoute(group.head)
                }
            }
        )
        .contextMenu {
            if let arrival = approachForRow(group.head) {
                Button("접근 알림", systemImage: "bell") {
                    onTrackApproach(arrival)
                }
            }
        }

        if hasChildren && group.open {
            ForEach(identifiedChildren, id: \.id) { item in
                RowDivider()
                    .padding(.leading, 24)
                StopArrivalRowView(
                    routeNo: group.routeNo,
                    region: region,
                    express: group.express,
                    row: item.row,
                    isVariant: true,
                    hasChildren: false,
                    isOpen: false,
                    accentFirst: false,
                    showNextBus: showNextBus,
                    action: { onOpenRoute(item.row) }
                )
                .contextMenu {
                    if let arrival = approachForRow(item.row) {
                        Button("접근 알림", systemImage: "bell") {
                            onTrackApproach(arrival)
                        }
                    }
                }
            }
        }
    }

    private var identifiedChildren: [(id: String, row: ArrivalRowUi)] {
        var seen: [String: Int] = [:]
        return group.children.map { child in
            let base = child.id
            let count = seen[base, default: 0]
            seen[base] = count + 1
            let uniqueId = count == 0 ? base : "\(base)#\(count)"
            return (uniqueId, child)
        }
    }
}

/// 3-line arrival row: route sign + direction/front/rear bus lines + t1 ("이번 차") + t2 ("다음 차").
struct StopArrivalRowView: View {
    let routeNo: String
    let region: Region
    let express: Bool
    let row: ArrivalRowUi
    let isVariant: Bool
    let hasChildren: Bool
    let isOpen: Bool
    let accentFirst: Bool
    let showNextBus: Bool
    let action: () -> Void

    private var isDimmed: Bool {
        row.ended || row.closed
    }

    var body: some View {
        Button(action: action) {
            HStack(alignment: .top, spacing: 8) {
                if !isVariant {
                    RouteSign(no: routeNo, region: region, express: express)
                        .fixedSize()
                        .frame(minWidth: StopColumnLayout.signWidth, alignment: .leading)
                        .padding(.top, 1)
                }

                VStack(alignment: .leading, spacing: 3) {
                    lineOne
                    if let front = row.front,
                       hasVisibleContent(front, showGapInline: shouldShowInlineGap(front, cell: row.t1, forceInline: false)) {
                        busLineView(
                            front,
                            showGapInline: shouldShowInlineGap(front, cell: row.t1, forceInline: false),
                            isRear: false
                        )
                    }
                    if let rear = row.rear,
                       hasVisibleContent(rear, showGapInline: shouldShowInlineGap(rear, cell: row.t2, forceInline: !showNextBus)) {
                        busLineView(
                            rear,
                            showGapInline: shouldShowInlineGap(rear, cell: row.t2, forceInline: !showNextBus),
                            isRear: true
                        )
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                StopTimeCellView(
                    cell: row.t1,
                    isPrimary: true,
                    accentSoon: accentFirst,
                    ended: isDimmed
                )
                .frame(width: StopColumnLayout.t1Width, alignment: .trailing)
                .padding(.top, 2)

                StopTimeCellView(
                    cell: row.t2,
                    isPrimary: false,
                    accentSoon: false,
                    ended: isDimmed
                )
                .frame(width: StopColumnLayout.t2Width, alignment: .trailing)
                .padding(.top, 2)
                .opacity(showNextBus ? 1 : 0)
                .accessibilityHidden(!showNextBus)
            }
            .padding(.leading, isVariant ? 28 : 16)
            .padding(.trailing, 16)
            .padding(.vertical, 8)
            .frame(minHeight: 60, alignment: .center)
            .opacity(isDimmed ? 0.6 : 1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilitySummary)
    }

    private func shouldShowInlineGap(_ bus: BusLineUi, cell: TimeCellUi, forceInline: Bool) -> Bool {
        guard !bus.gapText.isEmpty else { return false }
        if forceInline { return true }
        if !cell.gapText.isEmpty { return false }
        if bus.gapText == cell.text && !bus.text.isEmpty { return false }
        return true
    }

    private var lineOne: some View {
        HStack(spacing: 4) {
            Text(row.label)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(isDimmed ? Tokens.muted : Tokens.fg)
                .lineLimit(1)
            if hasChildren {
                DgIconView(icon: .chevronRight, size: 12)
                    .foregroundStyle(Tokens.muted)
                    .rotationEffect(.degrees(isOpen ? 270 : 90))
                    .accessibilityHidden(true)
            }
        }
    }

    private func hasVisibleContent(_ bus: BusLineUi, showGapInline: Bool) -> Bool {
        !bus.text.isEmpty || (showGapInline && !bus.gapText.isEmpty) || bus.lowFloor == true
    }

    @ViewBuilder
    private func busLineView(_ bus: BusLineUi, showGapInline: Bool, isRear: Bool) -> some View {
        let split = StopFormatting.splitLowFloor(bus.text, lowFloor: bus.lowFloor)
        let isRunning = !bus.gapText.isEmpty && !StopFormatting.isInactiveEta(bus.gapText) && !bus.gapText.contains("기점")
        let showGap = showGapInline && !bus.gapText.isEmpty
        let textColor: Color = (isDimmed || !isRunning) ? Tokens.muted : Tokens.fg
        let textWeight: Font.Weight = isRunning ? .medium : .regular

        HStack(spacing: 5) {
            if showGap {
                Text(bus.gapText)
                    .font(.system(size: isRear ? 12 : 13, weight: .semibold).monospacedDigit())
                    .foregroundStyle(isRunning ? Tokens.fg : Tokens.muted)
                    .fixedSize()
            }
            if !split.text.isEmpty {
                Text(split.text)
                    .font(.system(size: isRunning ? 14 : 13, weight: textWeight))
                    .foregroundStyle(textColor)
                    .lineLimit(1)
            }
            if split.lowFloorTag {
                StopLowFloorTag()
            }
        }
    }

    private var accessibilitySummary: String {
        var parts: [String] = []
        if !isVariant { parts.append(routeNo) }
        if !row.label.isEmpty { parts.append(row.label) }
        if hasChildren { parts.append(isOpen ? "접기" : "펼치기") }
        let t1Spoken = row.t1.estimated && !row.t1.text.hasPrefix("약") && !StopFormatting.isInactiveEta(row.t1.text)
            ? "약 \(row.t1.text)" : row.t1.text
        if !t1Spoken.isEmpty && t1Spoken != "—" { parts.append(t1Spoken) }
        return parts.joined(separator: ", ")
    }
}

/// One ETA column cell ("이번 차" / "다음 차"): gapText above, official / estimated ("약") / pre-departure clock style.
struct StopTimeCellView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let cell: TimeCellUi
    let isPrimary: Bool
    let accentSoon: Bool
    let ended: Bool

    var body: some View {
        VStack(alignment: .trailing, spacing: 1) {
            if !cell.gapText.isEmpty && !cell.preDeparture && !ended && !StopFormatting.isInactiveEta(cell.text) {
                Text(cell.gapText)
                    .font(.system(size: isPrimary ? 11 : 10, weight: .semibold).monospacedDigit())
                    .foregroundStyle(Tokens.muted)
                    .lineLimit(1)
            }
            mainValue
        }
        .frame(minHeight: 36, alignment: .trailing)
    }

    @ViewBuilder
    private var mainValue: some View {
        if ended || cell.text == "운행 종료" || cell.text == "운행 안 함" || cell.text == "운행종료" {
            Text(cell.text.isEmpty ? "—" : cell.text)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Tokens.muted)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        } else if cell.text.isEmpty || cell.text == "—" {
            Text("—")
                .font(.system(size: 15, weight: .medium))
                .foregroundStyle(Tokens.muted)
                .lineLimit(1)
        } else if cell.preDeparture {
            preDepartureView
        } else if cell.estimated {
            let text = cell.text.hasPrefix("약") ? cell.text : "약 \(cell.text)"
            Text(text)
                .font(.system(size: isPrimary ? 15 : 13, weight: .medium).monospacedDigit())
                .foregroundStyle(Tokens.muted)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        } else {
            Text(cell.text)
                .font(.system(size: isPrimary ? 17 : 14, weight: isPrimary ? .bold : .medium).monospacedDigit())
                .foregroundStyle(isPrimary ? (accentSoon ? Tokens.accent : Tokens.fg) : Tokens.muted)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
    }

    @ViewBuilder
    private var preDepartureView: some View {
        let parsed = StopFormatting.splitDeparture(cell.text)
        let prefix = cell.estimated && !parsed.main.hasPrefix("약") ? "약 \(parsed.main)" : parsed.main
        if isPrimary, let clock = cell.departClock, !clock.isEmpty, clock != parsed.main {
            let clockDisplay = cell.estimated && !clock.hasPrefix("약") ? "약 \(clock)" : clock
            let spoken = "\(parsed.main) 출발, \(clock) 출발"
            if reduceMotion {
                departureStack(top: clockDisplay, bottom: "출발")
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(spoken)
            } else {
                TimelineView(.periodic(from: .now, by: 3.0)) { context in
                    let showClock = Int(context.date.timeIntervalSince1970 / 3.0) % 2 == 1
                    departureStack(top: showClock ? clockDisplay : prefix, bottom: "출발")
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(spoken)
            }
        } else if let clock = cell.departClock, !clock.isEmpty {
            let clockDisplay = cell.estimated && !clock.hasPrefix("약") ? "약 \(clock)" : clock
            departureStack(top: clockDisplay, bottom: "출발")
        } else {
            departureStack(top: prefix, bottom: parsed.suffix ?? "출발")
        }
    }

    private func departureStack(top: String, bottom: String) -> some View {
        VStack(alignment: .trailing, spacing: 0) {
            Text(top)
                .font(.system(size: 13, weight: .semibold).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            Text(bottom)
                .font(.system(size: 12, weight: .medium))
                .lineLimit(1)
        }
        .foregroundStyle(Tokens.muted)
    }
}

/// Calm solid skeleton placeholder shown during initial load to prevent layout jumps.
struct StopLoadingSkeleton: View {
    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<4, id: \.self) { idx in
                if idx > 0 { RowDivider() }
                HStack(alignment: .center, spacing: 8) {
                    RoundedRectangle(cornerRadius: Tokens.radiusSign)
                        .fill(Tokens.bg2)
                        .frame(width: StopColumnLayout.signWidth, height: 26)
                    VStack(alignment: .leading, spacing: 6) {
                        RoundedRectangle(cornerRadius: 4)
                            .fill(Tokens.bg2)
                            .frame(width: 110, height: 14)
                        RoundedRectangle(cornerRadius: 4)
                            .fill(Tokens.bg2)
                            .frame(width: 84, height: 12)
                    }
                    Spacer(minLength: 4)
                    RoundedRectangle(cornerRadius: 4)
                        .fill(Tokens.bg2)
                        .frame(width: 44, height: 18)
                        .frame(width: StopColumnLayout.t1Width, alignment: .trailing)
                    RoundedRectangle(cornerRadius: 4)
                        .fill(Tokens.bg2)
                        .frame(width: 36, height: 15)
                        .frame(width: StopColumnLayout.t2Width, alignment: .trailing)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .frame(minHeight: 60)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("불러오는 중")
    }
}
