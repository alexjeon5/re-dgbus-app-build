import SwiftUI

/// Wrapping horizontal layout for route chips, checkboxes, and recent-search chips.
struct HomeFlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        let itemProposal = ProposedViewSize(width: maxWidth.isFinite ? maxWidth : nil, height: nil)
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0
        var usedWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(itemProposal)
            if x > 0 && x + size.width > maxWidth {
                x = 0
                y += rowHeight + spacing
                rowHeight = 0
            }
            x += size.width + spacing
            usedWidth = max(usedWidth, x - spacing)
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: min(maxWidth, usedWidth), height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let itemProposal = ProposedViewSize(width: bounds.width, height: nil)
        var x = bounds.minX
        var y = bounds.minY
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(itemProposal)
            if x > bounds.minX && x + size.width > bounds.maxX {
                x = bounds.minX
                y += rowHeight + spacing
                rowHeight = 0
            }
            subview.place(
                at: CGPoint(x: x, y: y),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: min(size.width, bounds.width), height: size.height)
            )
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}

enum HomeHelpers {
    /// Prepares an arrival for `ArrivalRow`: prefixes estimated times with "약 " and labels pre-departure rows.
    static func formattedArrival(_ arrival: Arrival) -> Arrival {
        let minutesText: String
        if arrival.estimated && !arrival.ended && arrival.minutes != nil && !arrival.minutesText.hasPrefix("약") {
            minutesText = "약 " + arrival.minutesText
        } else {
            minutesText = arrival.minutesText
        }
        let stopsLeftText: String
        if arrival.preDeparture && arrival.stopsLeftText.isEmpty {
            stopsLeftText = "기점 출발 전"
        } else {
            stopsLeftText = arrival.stopsLeftText
        }
        return Arrival(
            id: arrival.id,
            routeId: arrival.routeId,
            routeNo: arrival.routeNo,
            region: arrival.region,
            express: arrival.express,
            lowFloor: arrival.lowFloor,
            destination: arrival.destination,
            minutesText: minutesText,
            stopsLeftText: stopsLeftText,
            ended: arrival.ended,
            estimated: arrival.estimated,
            preDeparture: arrival.preDeparture,
            minutes: arrival.minutes,
            moveDir: arrival.moveDir
        )
    }

    /// Official `routeTCd` first (1/7), route number prefix only as fallback (PARITY.md §3.13).
    static func isExpress(routeNo: String?, routeTCd: String?) -> Bool {
        if routeTCd == "1" || routeTCd == "7" { return true }
        guard let no = routeNo else { return false }
        return no.hasPrefix("급") || no.hasPrefix("직행")
    }

    /// Region from official `routeTCd` only (never inferred from the route number).
    static func region(routeTCd: String?) -> Region {
        switch routeTCd {
        case "G", "91": return .gyeongsan
        case "Y", "93": return .yeongcheon
        case "1", "2", "3", "4", "6", "7": return .daegu
        default: return .unknown
        }
    }

    static func stopBsId(for fav: Favorite) -> String {
        if let bsId = fav.bsId, !bsId.isEmpty { return bsId }
        if fav.id.hasPrefix("stop-") { return String(fav.id.dropFirst("stop-".count)) }
        return fav.id
    }

    static func routeId(for fav: Favorite) -> String {
        if let routeId = fav.routeId, !routeId.isEmpty { return routeId }
        if fav.id.hasPrefix("route-") { return String(fav.id.dropFirst("route-".count)) }
        if fav.id.hasPrefix("route:") { return String(fav.id.dropFirst("route:".count)) }
        return fav.id
    }
}

/// Recent searches section (web `home-recent` + search empty-query recents):
/// chips for stops and routes, per-chip remove, and "전체 삭제".
struct HomeRecentsSection: View {
    @ObservedObject var recents: Store<[RecentUi]>
    let onSelectStop: (String, String) -> Void
    let onSelectRoute: (String, String, String?) -> Void

    var body: some View {
        if !recents.state.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Text("최근 검색")
                        .dgFont(.footnote, weight: .semibold)
                        .foregroundStyle(Tokens.muted)
                    Spacer()
                    Button {
                        recents.send(.clearRecents)
                    } label: {
                        Text("전체 삭제")
                            .dgFont(.footnote)
                            .foregroundStyle(Tokens.muted)
                            .frame(minHeight: Tokens.touch)
                            .padding(.horizontal, 4)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressableSmall)
                    .accessibilityLabel("최근 검색 전체 삭제")
                }

                HomeFlowLayout(spacing: 8) {
                    ForEach(recents.state) { entry in
                        recentChip(entry)
                    }
                }
            }
            .padding(.top, 12)
        }
    }

    private func recentChip(_ entry: RecentUi) -> some View {
        let labelText: String
        switch entry {
        case .stop(_, let name):
            labelText = name
        case .route(let routeNo, _, _):
            labelText = "\(routeNo)번"
        }

        return HStack(spacing: 0) {
            Button {
                switch entry {
                case .stop(let bsId, let name):
                    recents.send(.pushRecent(entry))
                    onSelectStop(bsId, name)
                case .route(let routeNo, let routeId, let routeTCd):
                    recents.send(.pushRecent(entry))
                    onSelectRoute(routeNo, routeId, routeTCd)
                }
            } label: {
                Group {
                    switch entry {
                    case .stop(_, let name):
                        Text(name)
                            .dgFont(.footnote, weight: .medium)
                            .foregroundStyle(Tokens.fg)
                            .lineLimit(1)
                    case .route(let routeNo, _, let routeTCd):
                        RouteSign(
                            no: routeNo,
                            region: HomeHelpers.region(routeTCd: routeTCd),
                            express: HomeHelpers.isExpress(routeNo: routeNo, routeTCd: routeTCd),
                            size: .small
                        )
                    }
                }
                .padding(.leading, 12)
                .padding(.trailing, 4)
                .frame(minHeight: Tokens.touch)
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .accessibilityLabel(labelText)

            Button {
                recents.send(.removeRecent(entry))
            } label: {
                DgIconView(icon: .close, size: 14)
                    .foregroundStyle(Tokens.muted)
                    .frame(width: Tokens.touch, height: Tokens.touch)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressableSmall)
            .accessibilityLabel("\(labelText) 최근 검색 삭제")
        }
        .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                .stroke(Tokens.line, lineWidth: 1)
        )
    }
}
