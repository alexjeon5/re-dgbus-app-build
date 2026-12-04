import SwiftUI
import UIKit

// TODO: hand copy of apps/design/tokens.json. Replace with apps/design/generated/Tokens.swift
// (owned by the shared bundle) once it exists, and add that file to project.yml sources.

extension Color {
    init(light: UInt32, dark: UInt32, lightAlpha: Double = 1, darkAlpha: Double = 1) {
        self.init(uiColor: UIColor { trait in
            let hex = trait.userInterfaceStyle == .dark ? dark : light
            let a = trait.userInterfaceStyle == .dark ? darkAlpha : lightAlpha
            return UIColor(red: CGFloat((hex >> 16) & 0xff) / 255, green: CGFloat((hex >> 8) & 0xff) / 255,
                           blue: CGFloat(hex & 0xff) / 255, alpha: a)
        })
    }
}

enum Tokens {
    static let bg = Color(light: 0xffffff, dark: 0x1c1d20)
    static let bg2 = Color(light: 0xf3f3f1, dark: 0x26272b)
    static let fg = Color(light: 0x1d1e20, dark: 0xececec)
    static let muted = Color(light: 0x6b6e73, dark: 0x9a9ca1)
    static let line = Color(light: 0xe6e6e3, dark: 0x2e2f34)
    static let sign = Color(light: 0x34373c, dark: 0x4a4e55)
    static let signFg = Color.white
    static let gs = Color(light: 0x7dbc2f, dark: 0x7dbc2f)
    static let yc = Color(light: 0xe9a23b, dark: 0xe9a23b)
    static let exp = Color(light: 0xc8323a, dark: 0xe2575c)
    static let accent = Color(light: 0x2d64c8, dark: 0x7aa7f0)
    static let accentSoft = Color(light: 0x2d64c8, dark: 0x7aa7f0, lightAlpha: 0.11, darkAlpha: 0.16)
    static let onAccent = Color(light: 0xffffff, dark: 0x0d1626)
    static let warn = Color(light: 0x9a6700, dark: 0xd4a72c)
    static let err = Color(light: 0xc8323a, dark: 0xe2575c)
    static let passed = Color(light: 0xc3c5c9, dark: 0x4a4c52)

    static let radiusSign: CGFloat = 6
    static let radiusControl: CGFloat = 10
    static let radiusBlock: CGFloat = 12
    static let radiusPanel: CGFloat = 16
    static let touch: CGFloat = 44
    static let iconButton: CGFloat = 40
    static let chip: CGFloat = 32
    static let signMinWidth: CGFloat = 48
    static let phoneMax: CGFloat = 600
    static let twoPaneMinWidth: CGFloat = 1000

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
