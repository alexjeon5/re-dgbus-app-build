import SwiftUI

/// The one press style for every tappable row, chip and button.
/// The pressed state starts on touch-down (`isPressed`), not on lift.
struct PressableButtonStyle: ButtonStyle {
    enum Kind { case control, small, row }
    var kind: Kind = .control

    func makeBody(configuration: Configuration) -> some View {
        PressableBody(configuration: configuration, kind: kind)
    }

    private struct PressableBody: View {
        let configuration: ButtonStyleConfiguration
        let kind: Kind
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            let pressed = configuration.isPressed
            let scale: CGFloat = switch kind {
            case .control: DgbusTokens.Motion.pressScale
            case .small: DgbusTokens.Motion.pressScaleSmall
            case .row: 1
            }
            configuration.label
                .background {
                    if kind == .row {
                        Color.primary.opacity(pressed ? 0.06 : 0).contentShape(Rectangle())
                    }
                }
                .scaleEffect(pressed && !reduceMotion ? scale : 1)
                .animation(.spring(response: 0.25, dampingFraction: 1), value: pressed)
        }
    }
}

extension ButtonStyle where Self == PressableButtonStyle {
    static var pressable: PressableButtonStyle { .init(kind: .control) }
    static var pressableSmall: PressableButtonStyle { .init(kind: .small) }
    static var pressableRow: PressableButtonStyle { .init(kind: .row) }
}
