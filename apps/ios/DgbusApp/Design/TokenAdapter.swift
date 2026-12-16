import SwiftUI
import UIKit

/// Thin adapter over the generated `DgbusTokens` (apps/design/generated/Tokens.swift).
extension Color {
    /// Dynamic colour: light and dark palette entries are resolved per trait collection.
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { trait in
            UIColor(argb: trait.userInterfaceStyle == .dark ? dark : light)
        })
    }
}

extension UIColor {
    convenience init(argb: UInt32) {
        self.init(red: CGFloat((argb >> 16) & 0xff) / 255, green: CGFloat((argb >> 8) & 0xff) / 255,
                  blue: CGFloat(argb & 0xff) / 255, alpha: CGFloat((argb >> 24) & 0xff) / 255)
    }
}

enum Tokens {
    private typealias P = DgbusTokens.Palette
    private static func dynamic(_ key: KeyPath<P, UInt32>) -> Color {
        Color(light: DgbusTokens.light[keyPath: key], dark: DgbusTokens.dark[keyPath: key])
    }

    static let bg = dynamic(\.bg)
    static let bg2 = dynamic(\.bg2)
    static let fg = dynamic(\.fg)
    static let muted = dynamic(\.muted)
    static let line = dynamic(\.line)
    static let sign = dynamic(\.sign)
    static let signFg = dynamic(\.signFg)
    static let gs = dynamic(\.gs)
    static let yc = dynamic(\.yc)
    static let exp = dynamic(\.exp)
    static let accent = dynamic(\.accent)
    static let accentSoft = dynamic(\.accentSoft)
    static let onAccent = dynamic(\.onAccent)
    static let warn = dynamic(\.warn)
    static let err = dynamic(\.err)
    static let passed = dynamic(\.passed)

    static let radiusSign = CGFloat(DgbusTokens.Radius.sign)
    static let radiusControl = CGFloat(DgbusTokens.Radius.control)
    static let radiusBlock = CGFloat(DgbusTokens.Radius.block)
    static let radiusPanel = CGFloat(DgbusTokens.Radius.panel)
    static let radiusSheet = CGFloat(DgbusTokens.Radius.sheet)
    static let touch = CGFloat(DgbusTokens.Size.touch)
    static let iconButton = CGFloat(DgbusTokens.Size.iconBtn)
    static let chip = CGFloat(DgbusTokens.Size.chip)
    static let signMinWidth = CGFloat(DgbusTokens.Size.signMinWidth)
    static let phoneMax = CGFloat(DgbusTokens.Layout.phoneMax)
    static let twoPaneMinWidth = CGFloat(DgbusTokens.Layout.twoPaneMinWidth)

    /// Colour of list route signs (Yeongcheon keeps the approved list colour).
    static func region(_ r: Region, express: Bool = false) -> Color {
        if express { return exp }
        switch r {
        case .daegu, .unknown: return sign
        case .gyeongsan: return gs
        case .yeongcheon: return yc
        }
    }
}
