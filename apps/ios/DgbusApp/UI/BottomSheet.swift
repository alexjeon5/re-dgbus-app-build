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

/// Bottom sheet with snap heights. Only the handle area drags so inner lists scroll without fighting it.
/// Tracks finger 1:1 with velocity + 40 pt nudge snapping and no jump while content updates.
struct BottomSheet<Content: View>: View {
    @Binding var snap: SheetSnap
    let snaps: [SheetSnap]
    let container: CGFloat
    var onHeightChange: ((CGFloat, Bool) -> Void)? = nil
    @ViewBuilder let content: () -> Content

    @State private var dragOffset: CGFloat = 0
    @State private var dragging = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private func sortedHeights() -> [(SheetSnap, CGFloat)] {
        let list = snaps.isEmpty ? [.peek, .half, .full] : snaps
        return list.map { ($0, $0.height(in: container)) }.sorted { $0.1 < $1.1 }
    }

    var body: some View {
        let hs = sortedHeights()
        let lo = hs.first?.1 ?? 164
        let hi = hs.last?.1 ?? max(164, container * 0.88)
        let base = snap.height(in: container)
        let current = min(max(base - dragOffset, lo), hi)

        VStack(spacing: 0) {
            handle(hs: hs, base: base)
            content()
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        .frame(height: current)
        // Web phone sheet: full width, top corners only, flush with the screen bottom (fills the home-indicator area).
        .clipShape(UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28, style: .continuous))
        .background(alignment: .top) { SheetSurface() }
        .animation(dragging || reduceMotion ? nil : .spring(duration: 0.30, bounce: 0.08), value: snap)
        .onChange(of: current, initial: true) { _, h in
            onHeightChange?(h, dragging)
        }
        .onChange(of: dragging) { _, d in
            onHeightChange?(current, d)
        }
    }

    private func handle(hs: [(SheetSnap, CGFloat)], base: CGFloat) -> some View {
        Capsule()
            .fill(Tokens.fg.opacity(0.25))
            .frame(width: 36, height: 5)
            .frame(maxWidth: .infinity, minHeight: 32)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 4, coordinateSpace: .global)
                    .onChanged { v in
                        if !dragging { dragging = true }
                        dragOffset = v.translation.height
                    }
                    .onEnded { v in
                        let predicted = base - v.predictedEndTranslation.height * 0.45
                        var nextSnap = hs.min(by: { abs($0.1 - predicted) < abs($1.1 - predicted) })?.0 ?? snap
                        // Web sheet.js: a deliberate >= 40 pt drag always steps at least one snap level.
                        if nextSnap == snap, abs(v.translation.height) >= 40,
                           let idx = hs.firstIndex(where: { $0.0 == snap }) {
                            let step = v.translation.height < 0 ? 1 : -1
                            let targetIdx = max(0, min(hs.count - 1, idx + step))
                            nextSnap = hs[targetIdx].0
                        }
                        if reduceMotion {
                            snap = nextSnap
                            dragOffset = 0
                            dragging = false
                        } else {
                            withAnimation(.spring(duration: 0.30, bounce: 0.08)) {
                                snap = nextSnap
                                dragOffset = 0
                                dragging = false
                            }
                        }
                    }
            )
            .onTapGesture {
                let order = hs.map(\.0)
                guard let i = order.firstIndex(of: snap) else { return }
                let next = order[(i + 1) % order.count]
                if reduceMotion {
                    snap = next
                } else {
                    withAnimation(.spring(duration: 0.30, bounce: 0.08)) { snap = next }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("패널 높이 바꾸기")
            .accessibilityAddTraits(.isButton)
            .accessibilityAdjustableAction { dir in
                let order = hs.map(\.0)
                guard let i = order.firstIndex(of: snap) else { return }
                switch dir {
                case .increment: snap = order[min(i + 1, order.count - 1)]
                case .decrement: snap = order[max(i - 1, 0)]
                @unknown default: break
                }
            }
    }
}

/// Sheet surface: Apple Liquid Glass (system `glassEffect`) on iOS 26+, the web's solid panel below.
/// Extends into the home-indicator area so the sheet sits flush with the screen bottom.
private struct SheetSurface: View {
    var body: some View {
        let shape = UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28, style: .continuous)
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
