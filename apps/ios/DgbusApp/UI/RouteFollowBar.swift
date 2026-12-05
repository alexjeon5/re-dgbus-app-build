import SwiftUI

/// Sticky follow bar shown at the top of the route panel while following or riding a bus.
struct RouteFollowBar: View {
    let follow: FollowBarUi?
    let region: Region
    let express: Bool
    let ride: RideUiState
    let layers: MapLayersUi
    let isWide: Bool
    let onClose: () -> Void
    let onUnfollow: () -> Void
    let onStartRide: () -> Void
    let onRidePick: (String) -> Void
    let onRideConfirm: () -> Void
    let onRideChangeTarget: () -> Void
    let onRideEnd: (String?) -> Void

    private var isRidingPhase: Bool {
        ride.phase == .pick || ride.phase == .riding
    }

    private var displayRouteNo: String {
        if let f = follow, !f.routeNo.isEmpty { return f.routeNo }
        return ride.routeNo
    }

    private var displayTitle: String {
        if let f = follow, !f.title.isEmpty {
            if ride.phase == .pick {
                return ride.vehicleLabel.isEmpty ? "탑승 · 내릴 곳 고르기" : "\(ride.vehicleLabel) 탑승 · 내릴 곳 고르기"
            }
            if ride.phase == .riding {
                return ride.vehicleLabel.isEmpty ? "탑승 중" : "탑승 중 · \(ride.vehicleLabel)"
            }
            return f.title
        }
        if ride.phase == .pick {
            return ride.vehicleLabel.isEmpty ? "탑승 · 내릴 곳 고르기" : "\(ride.vehicleLabel) 탑승 · 내릴 곳 고르기"
        }
        return ride.vehicleLabel.isEmpty ? "탑승 중" : "탑승 중 · \(ride.vehicleLabel)"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            topRow
            if !isRidingPhase, let follow {
                if !follow.detail.isEmpty {
                    Text(follow.detail)
                        .font(.system(size: 13))
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(2)
                }
                if let toMe = follow.toMe, !toMe.isEmpty {
                    Text(toMe)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Tokens.accent)
                        .lineLimit(2)
                }
                if follow.canRide {
                    Button(action: onStartRide) {
                        Text("탑승하기")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Tokens.onAccent)
                            .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                            .background(Tokens.accent, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("탑승하기")
                }
            }
            if ride.phase == .pick {
                RidePickBox(
                    ride: ride,
                    onPick: onRidePick,
                    onConfirm: onRideConfirm,
                    onCancel: { onRideEnd(nil) }
                )
            } else if ride.phase == .riding {
                RideRidingBox(
                    ride: ride,
                    rideAlertEnabled: layers[.rideAlert],
                    onChangeTarget: onRideChangeTarget,
                    onEnd: { onRideEnd("탑승을 종료했어요") }
                )
            }
        }
        .padding(.horizontal, 14)
        .padding(.top, 8)
        .padding(.bottom, 10)
        .background(Tokens.bg)
        .overlay(alignment: .bottom) { RowDivider() }
    }

    private var topRow: some View {
        HStack(alignment: .center, spacing: 8) {
            IconButton(
                icon: isWide ? .close : .back,
                label: isWide ? "노선 닫기" : "뒤로 돌아가기"
            ) { onClose() }
            .padding(.leading, -6)

            RouteSign(no: displayRouteNo, region: region, express: express, size: .regular)

            VStack(alignment: .leading, spacing: 2) {
                Text(displayTitle)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(Tokens.fg)
                    .lineLimit(1)
                if let follow, !follow.status.isEmpty {
                    RouteLiveStatusLine(
                        text: RouteStatusFilter.apply(follow.status, layers: layers),
                        stale: follow.stale
                    )
                }
                if let vehLine = follow?.vehLine, !vehLine.isEmpty, layers[.vehType] {
                    Text(vehLine)
                        .font(.system(size: 12))
                        .foregroundStyle(Tokens.muted)
                        .lineLimit(2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if !isRidingPhase {
                Button(action: onUnfollow) {
                    Text("그만 보기")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .padding(.horizontal, 12)
                        .frame(minHeight: Tokens.touch)
                        .overlay(
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .stroke(Tokens.line, lineWidth: 1.5)
                                .frame(height: 36)
                        )
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("따라가기 해제")
            }
        }
    }
}

/// Live status dot + text (accent dot when live, muted dot and text when stale).
struct RouteLiveStatusLine: View {
    let text: String
    let stale: Bool

    var body: some View {
        HStack(spacing: 5) {
            Circle()
                .fill(stale ? Tokens.muted : Tokens.accent)
                .frame(width: 6, height: 6)
            Text(text)
                .font(.system(size: 12))
                .foregroundStyle(stale ? Tokens.muted.opacity(0.75) : Tokens.muted)
                .lineLimit(1)
        }
    }
}

/// Filters optional speed / age segments from status lines according to display layers.
enum RouteStatusFilter {
    static func apply(_ status: String, layers: MapLayersUi) -> String {
        let parts = status.components(separatedBy: " · ")
        let filtered = parts.filter { part in
            if !layers[.showSpeed] && (part.hasSuffix("km/h") || part == "정차 중") { return false }
            if !layers[.showLiveTime] && part.hasSuffix("초 전") { return false }
            return true
        }
        return filtered.isEmpty ? status : filtered.joined(separator: " · ")
    }
}
