import SwiftUI

/// The web's icon set (public/js/icons.js): 24x24 viewBox, stroke 1.8, round caps and joins.
/// Paths are copied literally; `SVGPathShape` parses the subset they use (M L H V l h v A a z).
enum DgIcon {
    case close, star, chevronRight, back, arrowUp, arrowDown, settings, locate, refresh, search

    fileprivate var d: String {
        switch self {
        case .close: return "M6 6l12 12M18 6L6 18"
        case .star: return "M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z"
        case .chevronRight: return "M9 6l6 6-6 6"
        case .back: return "M15 5l-7 7 7 7"
        case .arrowUp: return "M12 19V5M6 11l6-6 6 6"
        case .arrowDown: return "M12 5v14M6 13l6 6 6-6"
        case .settings: return "M4 7h10M18 7h2M4 17h4M12 17h8"
        case .locate: return "M12 2.5v2.5M12 19v2.5M2.5 12H5M19 12h2.5"
        case .refresh: return "M20 7v5h-5M4 17v-5h5M6.1 6.1A8 8 0 0 1 20 12M4 12a8 8 0 0 0 13.9 5.9"
        case .search: return "M10.8 10.8L14.5 14.5"
        }
    }

    /// (cx, cy, r) circles drawn with the path.
    fileprivate var circles: [(Double, Double, Double)] {
        switch self {
        case .settings: return [(16, 7, 2), (10, 17, 2)]
        case .locate: return [(12, 12, 3.2), (12, 12, 7.5)]
        case .search: return [(7, 7, 5)]
        default: return []
        }
    }

    fileprivate var box: Double { self == .search ? 16 : 24 }
}

struct DgIconShape: Shape {
    let icon: DgIcon

    func path(in rect: CGRect) -> Path {
        let s = min(rect.width, rect.height) / icon.box
        var p = SVGPath.parse(icon.d)
        for c in icon.circles {
            p.addEllipse(in: CGRect(x: c.0 - c.2, y: c.1 - c.2, width: c.2 * 2, height: c.2 * 2))
        }
        let t = CGAffineTransform(scaleX: s, y: s)
            .concatenating(CGAffineTransform(translationX: rect.minX, y: rect.minY))
        return p.applying(t)
    }
}

struct DgIconView: View {
    let icon: DgIcon
    var size: CGFloat = 22
    var filled = false

    var body: some View {
        let w = 1.8 * size / CGFloat(icon.box)
        DgIconShape(icon: icon)
            .stroke(style: StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round))
            .overlay {
                if filled { DgIconShape(icon: icon).fill() }
            }
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

enum SVGPath {
    static func parse(_ d: String) -> Path {
        var path = Path()
        var toks = tokens(d)
        var i = 0
        var cur = CGPoint.zero
        var start = CGPoint.zero
        var cmd: Character = "M"

        func num() -> Double {
            defer { i += 1 }
            if i < toks.count, case .num(let v) = toks[i] { return v }
            return 0
        }
        func hasNum() -> Bool {
            if i < toks.count, case .num = toks[i] { return true }
            return false
        }

        while i < toks.count {
            if case .cmd(let c) = toks[i] { cmd = c; i += 1 }
            switch cmd {
            case "M", "m":
                let x = num(), y = num()
                cur = cmd == "m" ? CGPoint(x: cur.x + x, y: cur.y + y) : CGPoint(x: x, y: y)
                start = cur
                path.move(to: cur)
                cmd = cmd == "m" ? "l" : "L"
            case "L", "l":
                repeat {
                    let x = num(), y = num()
                    cur = cmd == "l" ? CGPoint(x: cur.x + x, y: cur.y + y) : CGPoint(x: x, y: y)
                    path.addLine(to: cur)
                } while hasNum()
            case "H", "h":
                repeat {
                    let x = num()
                    cur = CGPoint(x: cmd == "h" ? cur.x + x : x, y: cur.y)
                    path.addLine(to: cur)
                } while hasNum()
            case "V", "v":
                repeat {
                    let y = num()
                    cur = CGPoint(x: cur.x, y: cmd == "v" ? cur.y + y : y)
                    path.addLine(to: cur)
                } while hasNum()
            case "A", "a":
                repeat {
                    let rx = num(), ry = num(), rot = num(), large = num(), sweep = num()
                    let x = num(), y = num()
                    let end = cmd == "a" ? CGPoint(x: cur.x + x, y: cur.y + y) : CGPoint(x: x, y: y)
                    arc(&path, from: cur, to: end, rx: rx, ry: ry, rotation: rot, large: large != 0, sweep: sweep != 0)
                    cur = end
                } while hasNum()
            case "Z", "z":
                path.closeSubpath()
                cur = start
            default:
                i += 1
            }
        }
        toks.removeAll()
        return path
    }

    private enum Tok { case cmd(Character), num(Double) }

    private static func tokens(_ d: String) -> [Tok] {
        var out: [Tok] = []
        let chars = Array(d)
        var i = 0
        while i < chars.count {
            let c = chars[i]
            if c.isLetter {
                out.append(.cmd(c)); i += 1
            } else if c == "-" || c == "." || c.isNumber {
                var s = String(c); i += 1
                var dot = (c == ".")
                while i < chars.count {
                    let n = chars[i]
                    if n.isNumber { s.append(n); i += 1 }
                    else if n == ".", !dot { dot = true; s.append(n); i += 1 }
                    else { break }
                }
                out.append(.num(Double(s) ?? 0))
            } else {
                i += 1
            }
        }
        return out
    }

    /// SVG endpoint-parameterised arc -> centre parameterisation -> `addArc` (circular arcs only, rx == ry here).
    private static func arc(_ path: inout Path, from p0: CGPoint, to p1: CGPoint, rx rxIn: Double, ry ryIn: Double,
                            rotation: Double, large: Bool, sweep: Bool) {
        var rx = abs(rxIn), ry = abs(ryIn)
        if rx == 0 || ry == 0 || p0 == p1 { path.addLine(to: p1); return }
        let phi = rotation * .pi / 180
        let dx = Double(p0.x - p1.x) / 2, dy = Double(p0.y - p1.y) / 2
        let x1 = cos(phi) * dx + sin(phi) * dy
        let y1 = -sin(phi) * dx + cos(phi) * dy
        let lam = (x1 * x1) / (rx * rx) + (y1 * y1) / (ry * ry)
        if lam > 1 { rx *= sqrt(lam); ry *= sqrt(lam) }
        let num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1
        let den = rx * rx * y1 * y1 + ry * ry * x1 * x1
        var co = den == 0 ? 0 : sqrt(max(0, num / den))
        if large == sweep { co = -co }
        let cxp = co * rx * y1 / ry
        let cyp = -co * ry * x1 / rx
        let cx = cos(phi) * cxp - sin(phi) * cyp + Double(p0.x + p1.x) / 2
        let cy = sin(phi) * cxp + cos(phi) * cyp + Double(p0.y + p1.y) / 2
        let a0 = atan2((y1 - cyp) / ry, (x1 - cxp) / rx)
        let a1 = atan2((-y1 - cyp) / ry, (-x1 - cxp) / rx)
        // SwiftUI's y axis points down, matching SVG: `clockwise` there means the visual direction
        // is flipped relative to the angle sign, so SVG sweep=1 (increasing angle) is clockwise: false.
        path.addArc(center: CGPoint(x: cx, y: cy), radius: CGFloat(rx), startAngle: .radians(a0),
                    endAngle: .radians(a1), clockwise: !sweep)
    }
}
