import CoreLocation
import SwiftUI
import UIKit
import UserNotifications

// MARK: - Ride prompt banner (auto-detected boarding)

struct RidePromptBanner: View {
    let ride: RideUiState
    let routeNoFallback: String
    let onAccept: () -> Void
    let onDismiss: () -> Void

    private var titleText: String {
        let no = ride.routeNo.isEmpty ? routeNoFallback : ride.routeNo
        let vno = ride.vehicleLabel
        if !no.isEmpty && !vno.isEmpty {
            return "\(no) · \(vno) 에 타셨나요?"
        }
        if !no.isEmpty {
            return "\(no) 버스에 타셨나요?"
        }
        return "버스에 타셨나요?"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(titleText)
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(Tokens.fg)
            if !ride.note.isEmpty {
                Text(ride.note)
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
            }
            HStack(spacing: 8) {
                Button(action: onAccept) {
                    Text("네, 내릴 곳 고르기")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Tokens.onAccent)
                        .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                        .background(Tokens.accent, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                }
                .buttonStyle(.plain)

                Button(action: onDismiss) {
                    Text("아니요")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .padding(.horizontal, 16)
                        .frame(minHeight: Tokens.touch)
                        .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                                .stroke(Tokens.line, lineWidth: 1)
                        )
                }
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(Tokens.bg, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous)
                .stroke(Tokens.accent, lineWidth: 2)
        )
        .padding(.horizontal, 14)
        .padding(.top, 8)
    }
}

// MARK: - Ride pick box (destination selection header inside follow bar)

struct RidePickBox: View {
    let ride: RideUiState
    let onPick: (String) -> Void
    let onConfirm: () -> Void
    let onCancel: () -> Void

    private var availableRecents: [StopRefUi] {
        guard !ride.stops.isEmpty else { return ride.recents }
        let ahead = ride.stops.dropFirst(min(max(0, ride.nextIndex), ride.stops.count))
        let aheadIds = Set(ahead.compactMap(\.bsId))
        return ride.recents.filter { aheadIds.contains($0.bsId) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text("어디서 내리세요?")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(Tokens.fg)
                Text("아래 노선도나 지도에서 내릴 정류장을 눌러 주세요")
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
            }

            if !availableRecents.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(availableRecents) { rec in
                            let selected = ride.targetBsId == rec.bsId
                            Button { onPick(rec.bsId) } label: {
                                Text("최근: \(rec.name)")
                                    .font(.system(size: 12, weight: selected ? .semibold : .regular))
                                    .foregroundStyle(selected ? Tokens.accent : Tokens.fg)
                                    .padding(.horizontal, 12)
                                    .frame(minHeight: Tokens.chip)
                                    .background(selected ? Tokens.accentSoft : Tokens.bg, in: Capsule())
                                    .overlay(Capsule().stroke(selected ? Tokens.accent : Tokens.line, lineWidth: 1))
                                    .frame(minHeight: Tokens.touch)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(selected ? .isSelected : [])
                        }
                    }
                }
            }

            HStack(spacing: 8) {
                let canConfirm = ride.targetBsId != nil
                Button(action: onConfirm) {
                    Text(ride.targetName.map { "\($0)에서 내리기" } ?? "내릴 정류장을 골라 주세요")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(canConfirm ? Tokens.bg : Tokens.muted)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                        .background(canConfirm ? Tokens.fg : Tokens.bg2,
                                    in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(!canConfirm)

                Button(action: onCancel) {
                    Text("취소")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .padding(.horizontal, 16)
                        .frame(minHeight: Tokens.touch)
                        .overlay(
                            RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                                .stroke(Tokens.line, lineWidth: 1)
                        )
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }
}

// MARK: - Ride riding box (active ride arrival block)

struct RideRidingBox: View {
    let ride: RideUiState
    let rideAlertEnabled: Bool
    let onChangeTarget: () -> Void
    let onEnd: () -> Void

    private var stopsLeftText: String {
        guard let left = ride.stopsLeft else { return "—" }
        return left <= 1 ? "다음 정류장" : "\(left)정거장"
    }

    private var noteText: String {
        if !ride.note.isEmpty { return ride.note }
        return rideAlertEnabled
            ? "한 정거장 전에 화면 위 알림과 진동으로 알려드려요"
            : "하차 알림이 꺼져 있어요 (설정에서 켤 수 있어요)"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if ride.alerted {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("다음 정류장에서 내리세요")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundStyle(Tokens.onAccent)
                        if let name = ride.targetName, !name.isEmpty {
                            Text("\(name) · \(ride.vibrate ? "진동 ✓" : "하차 준비")")
                                .font(.system(size: 12))
                                .foregroundStyle(Tokens.onAccent.opacity(0.9))
                        }
                    }
                    Spacer(minLength: 4)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(Tokens.accent, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                .accessibilityAddTraits(.isHeader)
            }

            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text("내릴 곳 · \(ride.targetName ?? "")")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Tokens.fg)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    if let next = ride.nextStopName, !next.isEmpty {
                        Text("다음 \(next)")
                            .font(.system(size: 12))
                            .foregroundStyle(Tokens.muted)
                            .lineLimit(1)
                    }
                }

                HStack(alignment: .center, spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        if let next = ride.nextStopName, !next.isEmpty {
                            Text(next)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(Tokens.fg)
                                .lineLimit(1)
                        }
                        if !ride.vehicleLabel.isEmpty {
                            Text(ride.vehicleLabel)
                                .font(.system(size: 12))
                                .foregroundStyle(Tokens.muted)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 8)
                    Text(stopsLeftText)
                        .font(.system(size: 20, weight: .bold).monospacedDigit())
                        .foregroundStyle(Tokens.accent)
                        .lineLimit(1)
                }

                RideProgressTrack(stopsLeft: ride.stopsLeft)

                Text(noteText)
                    .font(.system(size: 12))
                    .foregroundStyle(Tokens.muted)
                    .fixedSize(horizontal: false, vertical: true)

                HStack(spacing: 8) {
                    Button(action: onChangeTarget) {
                        Text("내릴 곳 변경")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(Tokens.fg)
                            .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                            .background(Tokens.bg, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                                    .stroke(Tokens.line, lineWidth: 1)
                            )
                    }
                    .buttonStyle(.plain)

                    Button(action: onEnd) {
                        Text("탑승 종료")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(Tokens.bg)
                            .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                            .background(Tokens.fg, in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(12)
            .background(Tokens.bg2, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
        }
    }
}

/// Compact 5-dot stop-progress track matching the web arrival block (`ab-track`).
private struct RideProgressTrack: View {
    let stopsLeft: Int?

    var body: some View {
        let totalSegments = 4
        let remaining = min(max(stopsLeft ?? totalSegments, 0), totalSegments)
        let busPos = totalSegments - remaining

        GeometryReader { geo in
            let w = max(1, geo.size.width)
            let step = w / CGFloat(totalSegments)
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Tokens.fg.opacity(0.75))
                    .frame(height: 2)
                if busPos > 0 {
                    Capsule()
                        .fill(Tokens.passed)
                        .frame(width: step * CGFloat(busPos), height: 2)
                }
                ForEach(0...totalSegments, id: \.self) { idx in
                    let x = step * CGFloat(idx)
                    if idx == totalSegments {
                        Circle()
                            .fill(Tokens.bg)
                            .overlay(Circle().stroke(Tokens.accent, lineWidth: 4))
                            .frame(width: 14, height: 14)
                            .offset(x: x - 7)
                    } else if idx == busPos {
                        Circle()
                            .fill(Tokens.accent)
                            .overlay(Circle().stroke(Tokens.bg, lineWidth: 2))
                            .frame(width: 14, height: 14)
                            .offset(x: x - 7)
                    } else {
                        Circle()
                            .fill(Tokens.bg)
                            .overlay(Circle().stroke(idx < busPos ? Tokens.passed : Tokens.fg, lineWidth: 2))
                            .frame(width: 8, height: 8)
                            .offset(x: x - 4)
                    }
                }
            }
            .frame(maxHeight: .infinity)
        }
        .frame(height: 16)
        .padding(.horizontal, 7)
        .accessibilityHidden(true)
    }
}

// MARK: - Haptics & local notification helpers (I11)

@MainActor
enum RideAlertFeedback {
    static func requestAuthorization() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    static func fire(targetName: String?) {
        let generator = UINotificationFeedbackGenerator()
        generator.prepare()
        generator.notificationOccurred(.warning)

        guard UIApplication.shared.applicationState != .active else { return }
        let content = UNMutableNotificationContent()
        content.title = "곧 내릴 정류장입니다"
        if let targetName, !targetName.isEmpty {
            content.body = "\(targetName) · 다음 정류장에서 내리세요"
        } else {
            content.body = "다음 정류장에서 내리세요"
        }
        content.sound = .default
        let request = UNNotificationRequest(identifier: "dgbus.ride.alight", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request) { _ in }
    }
}

// MARK: - Passive location observer for route/ride updates

struct RouteLocationFix: Equatable {
    let lat: Double
    let lng: Double
    let accuracy: Double?
    let timestamp: TimeInterval
}

/// Observes CoreLocation fixes when already authorized (never prompts on its own, since
/// `MapLayer`'s `LocationModel` owns the permission prompt). Keeps `RouteView` decoupled
/// from whether `RootView` injects `LocationModel` as an environment object.
final class RouteLocationTracker: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var fix: RouteLocationFix?
    @Published var lost = false
    private let manager = CLLocationManager()
    private var active = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    deinit {
        manager.stopUpdatingLocation()
    }

    func start() {
        active = true
        syncAuthorization()
    }

    func stop() {
        active = false
        manager.stopUpdatingLocation()
    }

    private func syncAuthorization() {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            lost = false
            if active { manager.startUpdatingLocation() }
        case .denied, .restricted:
            lost = true
            manager.stopUpdatingLocation()
        default:
            manager.stopUpdatingLocation()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        syncAuthorization()
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        let acc = loc.horizontalAccuracy >= 0 ? loc.horizontalAccuracy : nil
        fix = RouteLocationFix(
            lat: loc.coordinate.latitude,
            lng: loc.coordinate.longitude,
            accuracy: acc,
            timestamp: loc.timestamp.timeIntervalSince1970
        )
    }
}
