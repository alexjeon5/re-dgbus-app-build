import SwiftUI

/// Phone panel heights (web `sheet.js`): peek, route `info`, half 50 vh, stop `tall` 72 vh, full 88 vh.
enum SheetSnap: CaseIterable {
    case peek, info, half, tall, full

    func height(in container: CGFloat) -> CGFloat {
        switch self {
        case .peek: return 164
        case .info: return container * 0.42
        case .half: return container * 0.5
        case .tall: return container * 0.72
        case .full: return container * 0.88
        }
    }
}

/// Bottom sheet with snap heights. Only the handle area drags, so lists inside scroll without fighting it.
struct BottomSheet<Content: View>: View {
    @Binding var snap: SheetSnap
    let snaps: [SheetSnap]
    let container: CGFloat
    @ViewBuilder let content: () -> Content

    @GestureState private var drag: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private func heights() -> [(SheetSnap, CGFloat)] {
        snaps.map { ($0, $0.height(in: container)) }.sorted { $0.1 < $1.1 }
    }

    var body: some View {
        let hs = heights()
        let lo = hs.first?.1 ?? 0, hi = hs.last?.1 ?? container
        let base = snap.height(in: container)
        let current = min(max(base - drag, lo), hi)
        VStack(spacing: 0) {
            handle(hs: hs, base: base)
            content().frame(maxHeight: .infinity, alignment: .top)
        }
        .frame(height: current)
        .contentPanel(cornerRadius: 28)
        .animation(reduceMotion ? nil : .spring(duration: 0.32, bounce: 0.12), value: snap)
    }

    private func handle(hs: [(SheetSnap, CGFloat)], base: CGFloat) -> some View {
        Capsule().fill(Tokens.fg.opacity(0.25)).frame(width: 36, height: 5)
            .frame(maxWidth: .infinity, minHeight: 28)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 2)
                    .updating($drag) { v, state, _ in state = v.translation.height }
                    .onEnded { v in
                        let target = base - v.predictedEndTranslation.height * 0.5
                        if let best = hs.min(by: { abs($0.1 - target) < abs($1.1 - target) }) { snap = best.0 }
                    }
            )
            .onTapGesture {
                let order = hs.map(\.0)
                if let i = order.firstIndex(of: snap) { snap = order[(i + 1) % order.count] }
            }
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
