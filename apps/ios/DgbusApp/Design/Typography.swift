import SwiftUI

/// Type scale from `DgbusTokens.Typography.Scale`, scaled with Dynamic Type.
enum DgbusText {
    case title, headline, body, subhead, footnote, caption

    var size: CGFloat {
        typealias S = DgbusTokens.Typography.Scale
        return switch self {
        case .title: CGFloat(S.Title.size)
        case .headline: CGFloat(S.Headline.size)
        case .body: CGFloat(S.Body.size)
        case .subhead: CGFloat(S.Subhead.size)
        case .footnote: CGFloat(S.Footnote.size)
        case .caption: CGFloat(S.Caption.size)
        }
    }

    var weight: Font.Weight {
        typealias S = DgbusTokens.Typography.Scale
        let w: Int = switch self {
        case .title: S.Title.weight
        case .headline: S.Headline.weight
        case .body: S.Body.weight
        case .subhead: S.Subhead.weight
        case .footnote: S.Footnote.weight
        case .caption: S.Caption.weight
        }
        return switch w {
        case 700...: .bold
        case 600..<700: .semibold
        case 500..<600: .medium
        default: .regular
        }
    }

    /// Tracking in em.
    var tracking: CGFloat {
        typealias S = DgbusTokens.Typography.Scale
        return switch self {
        case .title: CGFloat(S.Title.tracking)
        case .headline: CGFloat(S.Headline.tracking)
        case .body: CGFloat(S.Body.tracking)
        case .subhead: CGFloat(S.Subhead.tracking)
        case .footnote: CGFloat(S.Footnote.tracking)
        case .caption: CGFloat(S.Caption.tracking)
        }
    }

    /// Text style the size scales relative to.
    var relativeTo: Font.TextStyle {
        switch self {
        case .title: .title2
        case .headline: .headline
        case .body: .subheadline
        case .subhead: .subheadline
        case .footnote: .footnote
        case .caption: .caption
        }
    }
}

private struct DgTextStyle: ViewModifier {
    let t: DgbusText
    let weight: Font.Weight?
    @ScaledMetric private var size: CGFloat

    init(t: DgbusText, weight: Font.Weight?) {
        self.t = t
        self.weight = weight
        _size = ScaledMetric(wrappedValue: t.size, relativeTo: t.relativeTo)
    }

    func body(content: Content) -> some View {
        content
            .font(.system(size: size, weight: weight ?? t.weight))
            .tracking(t.tracking * size)
    }
}

extension View {
    /// Token type style: size and weight follow Dynamic Type, tracking is in em of the scaled size.
    func dgFont(_ t: DgbusText, weight: Font.Weight? = nil) -> some View {
        modifier(DgTextStyle(t: t, weight: weight))
    }
}
