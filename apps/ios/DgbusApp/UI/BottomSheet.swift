import SwiftUI

/// Phone panel heights (web `sheet.js`): peek, route `info`, half 50 vh, stop `tall` 72 vh, full 88 vh.
enum SheetSnap: CaseIterable {
    case peek, info, half, tall, full

    func height(in container: CGFloat) -> CGFloat {
        guard container > 0 else { return 164 }
        let maxH = max(164, container * 0.88)
        switch self {
        case .peek: return min(164, maxH)
        case .info: return min(max(210, container * 0.42), maxH)
        case .half: return min(max(240, container * 0.50), maxH)
        case .tall: return min(max(300, container * 0.72), maxH)
        case .full: return maxH
        }
    }
}

/// Release physics of the sheet (Apple's scroll-view projection, rubber band, spring with velocity handoff).
enum SheetPhysics {
    static let decel = DgbusTokens.Motion.projectionDecel
    static let band = DgbusTokens.Motion.rubberBand
    /// Token is pt/ms.
    static let flickVelocity = DgbusTokens.Motion.flickVelocity * 1000

    /// Where a fling at `velocity` (pt/s) would come to rest, measured from the release point.
    static func project(_ velocity: CGFloat) -> CGFloat {
        (velocity / 1000) * decel / (1 - decel)
    }

    /// `f(x) = x*d*c / (d + c*|x|)`, `d` = space left in that direction.
    static func rubber(_ x: CGFloat, space: CGFloat) -> CGFloat {
        let d = max(space, 1)
        return x * d * band / (d + band * abs(x))
    }

    static func spring(velocity: CGFloat) -> Spring {
        typealias S = DgbusTokens.Motion.Spring
        if abs(velocity) > 900 { return Spring(response: S.Fling.response, dampingRatio: S.Fling.damping) }
        return Spring(response: S.Default.response, dampingRatio: S.Default.damping)
    }
}

/// One settle animation: height goes from `from` to `to` on a spring that starts with the release velocity.
private struct SheetMotion {
    let id = UUID()
    let from: CGFloat
    let to: CGFloat
    /// Release velocity in pt/s, positive = growing.
    let velocity: CGFloat
    let start: Date
    let spring: Spring

    var duration: TimeInterval { spring.settlingDuration }

    func value(at date: Date) -> CGFloat {
        let t = date.timeIntervalSince(start)
        let distance = to - from
        guard t < duration, abs(distance) > 0.5 else { return to }
        // Unit target, so the velocity is normalized by the remaining distance.
        let unit = spring.value(target: 1.0, initialVelocity: Double(velocity / distance), time: max(t, 0))
        return from + distance * CGFloat(unit)
    }
}

/// Bottom sheet with snap heights. Only the handle area drags so inner lists scroll without fighting it.
/// Tracks the finger 1:1, rubber-bands past the end detents, and settles on a spring that keeps the release velocity.
struct BottomSheet<Content: View>: View {
    @Binding var snap: SheetSnap
    let snaps: [SheetSnap]
    let container: CGFloat
    var onHeightChange: ((CGFloat, Bool) -> Void)? = nil
    @ViewBuilder let content: () -> Content

    /// Finger-tracked height while dragging, nil otherwise.
    @State private var dragStart: CGFloat?
    @State private var dragHeight: CGFloat?
    @State private var motion: SheetMotion?
    @State private var landing: SheetSnap?
    @State private var hapticTick = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private func sortedHeights() -> [(SheetSnap, CGFloat)] {
        let list = snaps.isEmpty ? [.peek, .half, .full] : snaps
        return list.map { ($0, $0.height(in: container)) }.sorted { $0.1 < $1.1 }
    }

    private func presented(at date: Date, base: CGFloat) -> CGFloat {
        if let dragHeight { return dragHeight }
        if let motion { return motion.value(at: date) }
        return base
    }

    var body: some View {
        let hs = sortedHeights()
        let lo = hs.first?.1 ?? 164
        let hi = hs.last?.1 ?? max(164, container * 0.88)
        let base = snap.height(in: container)
        let moving = dragHeight != nil || motion != nil

        TimelineView(.animation(paused: motion == nil)) { context in
            let h = presented(at: context.date, base: base)
            VStack(spacing: 0) {
                handle(hs: hs, lo: lo, hi: hi, base: base)
                content()
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            }
            .frame(height: h)
            // Web phone sheet: full width, top corners only, flush with the screen bottom (fills the home-indicator area).
            .clipShape(UnevenRoundedRectangle(topLeadingRadius: Tokens.radiusSheet, topTrailingRadius: Tokens.radiusSheet, style: .continuous))
            .background(alignment: .top) { SheetSurface() }
            .onChange(of: h, initial: true) { _, h in
                onHeightChange?(h, moving)
            }
        }
        .onChange(of: moving) { _, m in
            onHeightChange?(presented(at: Date(), base: base), m)
        }
        .onChange(of: snap) { old, new in
            if landing == new { landing = nil; return }
            guard dragHeight == nil else { return }
            let from = motion?.value(at: Date()) ?? old.height(in: container)
            settle(from: from, to: new.height(in: container), velocity: 0)
        }
        .sensoryFeedback(.selection, trigger: hapticTick)
    }

    private func settle(from: CGFloat, to: CGFloat, velocity: CGFloat) {
        guard !reduceMotion, abs(to - from) > 0.5 else { motion = nil; return }
        let m = SheetMotion(from: from, to: to, velocity: velocity, start: Date(),
                            spring: SheetPhysics.spring(velocity: velocity))
        motion = m
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(m.duration))
            if motion?.id == m.id { motion = nil }
        }
    }

    /// Vertical release velocity in pt/s, positive = finger moving down.
    private func downVelocity(_ v: DragGesture.Value) -> CGFloat {
        if #available(iOS 18.0, *) { return v.velocity.height }
        // Inverse of the projection: predicted travel / (decel / (1 - decel)) * 1000.
        let predicted = v.predictedEndTranslation.height - v.translation.height
        return predicted * 1000 * (1 - SheetPhysics.decel) / SheetPhysics.decel
    }

    private func handle(hs: [(SheetSnap, CGFloat)], lo: CGFloat, hi: CGFloat, base: CGFloat) -> some View {
        Capsule()
            .fill(Tokens.fg.opacity(0.25))
            .frame(width: CGFloat(DgbusTokens.Size.sheetHandle[0]), height: CGFloat(DgbusTokens.Size.sheetHandle[1]))
            .frame(maxWidth: .infinity, minHeight: 32)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 4, coordinateSpace: .global)
                    .onChanged { v in
                        if dragStart == nil {
                            // Catching the sheet mid-animation starts from what is on screen.
                            dragStart = presented(at: Date(), base: base)
                            motion = nil
                        }
                        let raw = (dragStart ?? base) - v.translation.height
                        if raw > hi {
                            dragHeight = hi + SheetPhysics.rubber(raw - hi, space: container - hi)
                        } else if raw < lo {
                            dragHeight = lo - SheetPhysics.rubber(lo - raw, space: lo)
                        } else {
                            dragHeight = raw
                        }
                    }
                    .onEnded { v in release(v, hs: hs, base: base) }
            )
            .onTapGesture {
                let order = hs.map(\.0)
                guard let i = order.firstIndex(of: snap) else { return }
                hapticTick += 1
                snap = order[(i + 1) % order.count]
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("패널 높이 바꾸기")
            .accessibilityAddTraits(.isButton)
            .accessibilityAdjustableAction { dir in
                let order = hs.map(\.0)
                guard let i = order.firstIndex(of: snap) else { return }
                hapticTick += 1
                switch dir {
                case .increment: snap = order[min(i + 1, order.count - 1)]
                case .decrement: snap = order[max(i - 1, 0)]
                @unknown default: break
                }
            }
    }

    private func release(_ v: DragGesture.Value, hs: [(SheetSnap, CGFloat)], base: CGFloat) {
        let start = dragStart ?? base
        let at = dragHeight ?? base
        let up = -downVelocity(v)
        let rest = at + SheetPhysics.project(up)
        var target = hs.indices.min(by: { abs(hs[$0].1 - rest) < abs(hs[$1].1 - rest) }) ?? 0
        let current = hs.firstIndex(where: { $0.0 == snap }) ?? target
        if abs(up) > SheetPhysics.flickVelocity {
            // A flick always moves at least one detent in its direction.
            if up > 0, target <= current { target = min(current + 1, hs.count - 1) }
            if up < 0, target >= current { target = max(current - 1, 0) }
        } else if target == current, abs(at - start) >= 40 {
            // Slow drag: a deliberate >= 40 pt drag steps one detent.
            target = at > start ? min(current + 1, hs.count - 1) : max(current - 1, 0)
        }
        let next = hs[target]
        dragStart = nil
        dragHeight = nil
        if next.0 != snap { hapticTick += 1; landing = next.0 }
        snap = next.0
        settle(from: at, to: next.1, velocity: up)
    }
}

/// Sheet surface: Apple Liquid Glass (system `glassEffect`) on iOS 26+, the web's solid panel below.
/// Extends into the home-indicator area so the sheet sits flush with the screen bottom.
private struct SheetSurface: View {
    var body: some View {
        let shape = UnevenRoundedRectangle(topLeadingRadius: Tokens.radiusSheet, topTrailingRadius: Tokens.radiusSheet, style: .continuous)
        if #available(iOS 26, *) {
            Color.clear
                .glassEffect(.regular, in: shape)
                .ignoresSafeArea(edges: .bottom)
        } else {
            shape.fill(Tokens.bg)
                .shadow(color: .black.opacity(0.14), radius: 12, y: -2)
                .ignoresSafeArea(edges: .bottom)
        }
    }
}
