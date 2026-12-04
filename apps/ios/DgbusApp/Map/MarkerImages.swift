import UIKit

// Marker bitmaps drawn exactly to the web spec (PARITY.md §1): the 30 pt disc + heading arrow + plate label,
// the multi-bus pill, route / catalog stop dots and the me dot. Cached per visual state.

enum MarkerPalette {
    static func sign(dark: Bool) -> UIColor { dark ? hex(0x4a4e55) : hex(0x34373c) }
    static func accent(dark: Bool) -> UIColor { dark ? hex(0x7aa7f0) : hex(0x2d64c8) }
    static func accentSoft(dark: Bool) -> UIColor { dark ? hex(0x7aa7f0, 0.16) : hex(0x2d64c8, 0.11) }
    static func onAccent(dark: Bool) -> UIColor { dark ? hex(0x0d1626) : .white }
    static let gs = hex(0x7dbc2f)
    static let express = hex(0xc8323a)
    static let ink = hex(0x1d1e20)
    static let stopOutline = hex(0x34373c)
    static let catalogOutline = hex(0x6b6e73)
    static let labelBg = UIColor(red: 28 / 255, green: 30 / 255, blue: 33 / 255, alpha: 0.85)

    static func hex(_ v: UInt32, _ a: CGFloat = 1) -> UIColor {
        UIColor(red: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255,
                blue: CGFloat(v & 0xff) / 255, alpha: a)
    }
}

struct BusMarkerSpec: Hashable {
    enum Style: Hashable { case disc, pill }
    var style: Style = .disc
    /// Disc: plate label ("1234 저상"). Pill: route number.
    var label = ""
    /// Degrees, quantised by the caller (see `quantised`).
    var heading = 0
    var gs = false
    var express = false
    var stopLevel = false
    /// Followed / selected bus: accent fill and halo.
    var highlighted = false
    /// Low zoom: whole marker scaled to .6, label hidden.
    var small = false
    /// Neighbour of an open route (pill only).
    var ambient = false
    var dark = false
    /// Number of absorbed pills in this cluster (pill only; > 0 draws the "외 N" badge).
    var clusterCount = 0
    /// Places the cluster badge on the left edge when the pill is near the right edge of the map.
    var clusterBadgeLeft = false

    static func quantised(_ heading: Double?) -> Int {
        guard let h = heading, h.isFinite else { return 0 }
        let step = 6.0
        let q = Int((h / step).rounded()) * Int(step)
        return ((q % 360) + 360) % 360
    }
}

enum BusMarkerImage {
    struct Result {
        let image: UIImage
        /// Anchor (0..1) that puts the disc / pill centre on the coordinate.
        let anchor: CGPoint
    }

    private static let cache: NSCache<NSString, CachedMarker> = {
        let c = NSCache<NSString, CachedMarker>()
        c.countLimit = 600
        return c
    }()

    private final class CachedMarker {
        let value: Result
        init(_ v: Result) { value = v }
    }

    static func make(_ spec: BusMarkerSpec) -> Result {
        let key = "\(spec)" as NSString
        if let hit = cache.object(forKey: key) { return hit.value }
        let r = spec.style == .disc ? drawDisc(spec) : drawPill(spec)
        cache.setObject(CachedMarker(r), forKey: key)
        return r
    }

    private static let labelFont = UIFont.systemFont(ofSize: 12, weight: .semibold)
    private static let pillFont = UIFont.systemFont(ofSize: 12, weight: .bold)

    // MARK: disc (route mode)

    private static func drawDisc(_ s: BusMarkerSpec) -> Result {
        let margin: CGFloat = 8                     // room for the 6 pt halo + shadow
        let textW = (s.label as NSString).size(withAttributes: [.font: labelFont]).width.rounded(.up)
        let padL: CGFloat = s.express ? 7 : 5
        let labelW = textW + padL + 5
        let labelH: CGFloat = 18
        let showLabel = !s.small && !s.label.isEmpty
        let baseW = max(30, showLabel ? labelW : 30)
        let scale: CGFloat = s.small ? 0.6 : 1
        let w = (baseW + margin * 2)
        let h = margin + (showLabel ? 34 + labelH : 30) + 4
        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.opaque = false
        let r = UIGraphicsImageRenderer(size: CGSize(width: w * scale, height: h * scale), format: fmt)

        let sign = MarkerPalette.sign(dark: s.dark)
        let accent = MarkerPalette.accent(dark: s.dark)
        let fill: UIColor = s.highlighted ? accent : (s.gs ? MarkerPalette.gs : sign)
        let ring: UIColor = s.express ? MarkerPalette.express : .white
        let cx = w / 2, cy = margin + 15

        let img = r.image { rc in
            let ctx = rc.cgContext
            ctx.scaleBy(x: scale, y: scale)
            if s.highlighted {
                ctx.setFillColor(MarkerPalette.accentSoft(dark: s.dark).cgColor)
                ctx.fillEllipse(in: CGRect(x: cx - 21, y: cy - 21, width: 42, height: 42))
            }
            ctx.saveGState()
            ctx.translateBy(x: cx, y: cy)
            if !s.stopLevel { ctx.rotate(by: CGFloat(s.heading) * .pi / 180) }
            ctx.translateBy(x: -15, y: -15)
            // shadow 0 1px 4px rgba(0,0,0,.4) under the outer disc
            ctx.saveGState()
            ctx.setShadow(offset: CGSize(width: 0, height: 1), blur: 4, color: UIColor(white: 0, alpha: 0.4).cgColor)
            ctx.setFillColor((s.stopLevel ? UIColor.white : ring).cgColor)
            ctx.fillEllipse(in: CGRect(x: 0, y: 0, width: 30, height: 30))
            ctx.restoreGState()
            if s.stopLevel {
                let c: UIColor = (s.gs && !s.highlighted) ? MarkerPalette.gs : MarkerPalette.stopOutline
                ctx.setStrokeColor(c.cgColor)
                ctx.setLineWidth(2)
                ctx.setLineDash(phase: 0, lengths: [4, 3])
                ctx.strokeEllipse(in: CGRect(x: 1, y: 1, width: 28, height: 28))
            } else {
                ctx.setFillColor(fill.cgColor)
                ctx.fillEllipse(in: CGRect(x: 2, y: 2, width: 26, height: 26))
                ctx.move(to: CGPoint(x: 15, y: 1))
                ctx.addLine(to: CGPoint(x: 21, y: 9))
                ctx.addLine(to: CGPoint(x: 9, y: 9))
                ctx.closePath()
                ctx.fillPath()
            }
            ctx.restoreGState()

            if showLabel {
                drawLabel(ctx, s: s, x: (w - labelW) / 2, y: margin + 34, w: labelW, h: labelH, padL: padL,
                          accent: accent)
            }
        }
        return Result(image: img, anchor: CGPoint(x: 0.5, y: cy / h))
    }

    private static func drawLabel(_ ctx: CGContext, s: BusMarkerSpec, x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat,
                                  padL: CGFloat, accent: UIColor) {
        let rect = CGRect(x: x, y: y, width: w, height: h)
        let path = UIBezierPath(roundedRect: rect, cornerRadius: 4)
        var textColor = UIColor.white
        if s.highlighted {
            ctx.setFillColor(accent.cgColor)
            path.fill()
            textColor = MarkerPalette.onAccent(dark: s.dark)
        } else if s.stopLevel {
            ctx.setFillColor(UIColor.white.cgColor)
            path.fill()
            let border = s.gs ? MarkerPalette.gs : MarkerPalette.stopOutline
            ctx.setStrokeColor(border.cgColor)
            ctx.setLineWidth(1)
            ctx.setLineDash(phase: 0, lengths: [3, 2])
            UIBezierPath(roundedRect: rect.insetBy(dx: 0.5, dy: 0.5), cornerRadius: 4).stroke()
            ctx.setLineDash(phase: 0, lengths: [])
            textColor = MarkerPalette.ink
        } else if s.gs {
            ctx.setFillColor(MarkerPalette.gs.cgColor)
            path.fill()
            textColor = MarkerPalette.ink
        } else {
            ctx.setFillColor(MarkerPalette.labelBg.cgColor)
            path.fill()
        }
        if s.express && !s.highlighted {
            ctx.saveGState()
            path.addClip()
            ctx.setFillColor(MarkerPalette.express.cgColor)
            ctx.fill(CGRect(x: x, y: y, width: 3, height: h))
            ctx.restoreGState()
        }
        let attrs: [NSAttributedString.Key: Any] = [.font: labelFont, .foregroundColor: textColor]
        let size = (s.label as NSString).size(withAttributes: attrs)
        (s.label as NSString).draw(at: CGPoint(x: x + padL, y: y + (h - size.height) / 2), withAttributes: attrs)
    }

    // MARK: pill (multi-bus lists, neighbours)

    private static func drawPill(_ s: BusMarkerSpec) -> Result {
        let margin: CGFloat = 8
        let textW = (s.label as NSString).size(withAttributes: [.font: pillFont]).width.rounded(.up)
        let padL: CGFloat = s.ambient ? 6 : 7
        let padR: CGFloat = s.ambient ? 8 : 9
        let tri: CGFloat = 8, gap: CGFloat = 4, border: CGFloat = 2
        let pillW = border * 2 + padL + tri + gap + textW + padR
        let pillH: CGFloat = border * 2 + 12 + (s.ambient ? 6 : 8)

        let badgeText = s.clusterCount > 0 ? "외 \(s.clusterCount)" : ""
        let badgeTextW = badgeText.isEmpty ? 0
            : (badgeText as NSString).size(withAttributes: [.font: pillFont]).width.rounded(.up)
        let badgeW: CGFloat = badgeText.isEmpty ? 0 : max(36, badgeTextW + 14)
        let badgeH: CGFloat = 24
        let badgeOverlap: CGFloat = 2
        let leftExtra: CGFloat = (!badgeText.isEmpty && s.clusterBadgeLeft) ? max(0, badgeW - badgeOverlap) : 0
        let rightExtra: CGFloat = (!badgeText.isEmpty && !s.clusterBadgeLeft) ? max(0, badgeW - badgeOverlap) : 0

        let totalW = margin + leftExtra + pillW + rightExtra + margin
        let totalH = max(pillH, badgeText.isEmpty ? 0 : badgeH) + margin * 2
        let pillX = margin + leftExtra
        let pillY = (totalH - pillH) / 2

        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.opaque = false
        let r = UIGraphicsImageRenderer(size: CGSize(width: totalW, height: totalH), format: fmt)
        let accent = MarkerPalette.accent(dark: s.dark)
        var fill: UIColor = s.gs ? MarkerPalette.gs : MarkerPalette.sign(dark: s.dark)
        var text: UIColor = s.gs ? MarkerPalette.ink : .white
        var edge: UIColor = .clear
        var dashed = false
        if s.stopLevel {
            fill = .white; text = MarkerPalette.ink
            edge = s.gs ? MarkerPalette.gs : MarkerPalette.ink
            dashed = true
        }
        if s.express { edge = MarkerPalette.express; dashed = false }
        if s.highlighted { fill = accent; text = MarkerPalette.onAccent(dark: s.dark) }

        let img = r.image { rc in
            let ctx = rc.cgContext
            let rect = CGRect(x: pillX, y: pillY, width: pillW, height: pillH)
            let pill = UIBezierPath(roundedRect: rect, cornerRadius: pillH / 2)
            if s.highlighted {
                ctx.setFillColor(MarkerPalette.accentSoft(dark: s.dark).cgColor)
                UIBezierPath(roundedRect: rect.insetBy(dx: -6, dy: -6), cornerRadius: (pillH + 12) / 2).fill()
            }
            ctx.saveGState()
            ctx.setShadow(offset: CGSize(width: 0, height: 1),
                          blur: s.ambient ? 2 : 3, color: UIColor(white: 0, alpha: s.ambient ? 0.2 : 0.28).cgColor)
            ctx.setFillColor(fill.cgColor)
            pill.fill()
            ctx.restoreGState()
            if edge != .clear {
                ctx.setStrokeColor(edge.cgColor)
                ctx.setLineWidth(dashed ? 1.5 : 2)
                if dashed { ctx.setLineDash(phase: 0, lengths: [3, 2]) }
                UIBezierPath(roundedRect: rect.insetBy(dx: 1, dy: 1), cornerRadius: (pillH - 2) / 2).stroke()
                ctx.setLineDash(phase: 0, lengths: [])
            }
            // heading triangle M4 0 L8 8 H0Z rotated about its centre
            ctx.saveGState()
            ctx.translateBy(x: pillX + border + padL + tri / 2, y: pillY + pillH / 2)
            ctx.rotate(by: CGFloat(s.heading) * .pi / 180)
            ctx.setFillColor(text.cgColor)
            ctx.move(to: CGPoint(x: 0, y: -4))
            ctx.addLine(to: CGPoint(x: 4, y: 4))
            ctx.addLine(to: CGPoint(x: -4, y: 4))
            ctx.closePath()
            ctx.fillPath()
            ctx.restoreGState()
            let attrs: [NSAttributedString.Key: Any] = [.font: pillFont, .foregroundColor: text]
            let size = (s.label as NSString).size(withAttributes: attrs)
            (s.label as NSString).draw(at: CGPoint(x: pillX + border + padL + tri + gap, y: pillY + (pillH - size.height) / 2),
                                       withAttributes: attrs)

            if !badgeText.isEmpty {
                let badgeX = s.clusterBadgeLeft ? margin : (pillX + pillW - badgeOverlap)
                let badgeY = (totalH - badgeH) / 2
                let badgeRect = CGRect(x: badgeX, y: badgeY, width: badgeW, height: badgeH)
                let badgePath = UIBezierPath(roundedRect: badgeRect, cornerRadius: badgeH / 2)
                ctx.saveGState()
                ctx.setShadow(offset: CGSize(width: 0, height: 1), blur: 3, color: UIColor(white: 0, alpha: 0.25).cgColor)
                ctx.setFillColor(MarkerPalette.hex(0x2d64c8).cgColor)
                badgePath.fill()
                ctx.restoreGState()
                ctx.setStrokeColor(UIColor.white.cgColor)
                ctx.setLineWidth(2)
                UIBezierPath(roundedRect: badgeRect.insetBy(dx: 1, dy: 1), cornerRadius: (badgeH - 2) / 2).stroke()
                let bAttrs: [NSAttributedString.Key: Any] = [.font: pillFont, .foregroundColor: UIColor.white]
                let bSize = (badgeText as NSString).size(withAttributes: bAttrs)
                (badgeText as NSString).draw(at: CGPoint(x: badgeX + (badgeW - bSize.width) / 2,
                                                         y: badgeY + (badgeH - bSize.height) / 2),
                                             withAttributes: bAttrs)
            }
        }
        return Result(image: img, anchor: CGPoint(x: (pillX + pillW / 2) / totalW, y: 0.5))
    }
}

// MARK: stop dots

struct StopDotSpec: Hashable {
    enum Kind: Hashable {
        case route(StopTier), selected, catalog
        case express(StopTier), expressSelected, catalogDimmed
    }
    var kind: Kind
    /// A route is open: extra white ring behind the route's own dots.
    var routeOpen = false
    var name: String? = nil
    var dark = false
}

enum StopDotImage {
    private static let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 900
        return c
    }()

    private static let nameFont = UIFont.systemFont(ofSize: 12, weight: .semibold)
    private static let nameFontBold = UIFont.systemFont(ofSize: 12, weight: .bold)

    struct Result {
        let image: UIImage
        let anchor: CGPoint
    }

    static func make(_ spec: StopDotSpec) -> Result {
        let key = "\(spec)" as NSString
        let dotBox = box(spec)
        // anchor depends only on layout, recompute cheaply
        let layout = layoutInfo(spec, dotBox: dotBox)
        if let hit = cache.object(forKey: key) {
            return Result(image: hit, anchor: layout.anchor)
        }
        let img = draw(spec, layout: layout)
        cache.setObject(img, forKey: key)
        return Result(image: img, anchor: layout.anchor)
    }

    /// Outer square holding the dot and its rings.
    private static func box(_ s: StopDotSpec) -> CGFloat {
        switch s.kind {
        case .selected: return 26
        case .expressSelected: return 28
        case .express: return 24
        case .catalog, .catalogDimmed: return 14
        case .route: return 18
        }
    }

    private struct Layout {
        let size: CGSize
        let center: CGPoint
        let anchor: CGPoint
        let textOrigin: CGPoint?
        let textSize: CGSize
    }

    private static func isBoldName(_ kind: StopDotSpec.Kind) -> Bool {
        kind == .selected || kind == .expressSelected
    }

    private static func textOffset(_ kind: StopDotSpec.Kind) -> CGFloat {
        switch kind {
        case .selected, .expressSelected, .express: return 18
        case .route, .catalog, .catalogDimmed: return 14
        }
    }

    private static func layoutInfo(_ s: StopDotSpec, dotBox: CGFloat) -> Layout {
        var textSize = CGSize.zero
        var w = dotBox
        if let n = s.name, !n.isEmpty {
            let font = isBoldName(s.kind) ? nameFontBold : nameFont
            textSize = (n as NSString).size(withAttributes: [.font: font])
            textSize.width = ceil(textSize.width) + 6
            let left = textOffset(s.kind)
            w = dotBox / 2 + left + textSize.width
            w = max(w, dotBox)
        }
        let h = max(dotBox, textSize.height + 4)
        let c = CGPoint(x: dotBox / 2, y: h / 2)
        let origin: CGPoint? = textSize == .zero ? nil
            : CGPoint(x: c.x + textOffset(s.kind), y: (h - textSize.height) / 2)
        return Layout(size: CGSize(width: w, height: h), center: c,
                      anchor: CGPoint(x: c.x / w, y: 0.5), textOrigin: origin, textSize: textSize)
    }

    private static func draw(_ s: StopDotSpec, layout: Layout) -> UIImage {
        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.opaque = false
        let r = UIGraphicsImageRenderer(size: layout.size, format: fmt)
        return r.image { rc in
            let ctx = rc.cgContext
            let c = layout.center
            func circle(_ d: CGFloat, fill: UIColor?, stroke: UIColor? = nil, line: CGFloat = 0) {
                let rect = CGRect(x: c.x - d / 2, y: c.y - d / 2, width: d, height: d)
                if let fill { ctx.setFillColor(fill.cgColor); ctx.fillEllipse(in: rect) }
                if let stroke {
                    ctx.setStrokeColor(stroke.cgColor); ctx.setLineWidth(line)
                    ctx.strokeEllipse(in: rect.insetBy(dx: line / 2, dy: line / 2))
                }
            }
            switch s.kind {
            case .route(let tier):
                let d = CGFloat(tier.dotPx)
                if s.routeOpen {
                    ctx.saveGState()
                    ctx.setShadow(offset: CGSize(width: 0, height: 1), blur: 4, color: UIColor(white: 0, alpha: 0.35).cgColor)
                    circle(d + 4, fill: UIColor(white: 1, alpha: 0.95))
                    ctx.restoreGState()
                } else {
                    circle(d + 2, fill: UIColor(white: 1, alpha: 0.9))
                }
                if tier == .lo {
                    circle(d, fill: MarkerPalette.stopOutline, stroke: MarkerPalette.stopOutline, line: 1)
                } else {
                    circle(d, fill: .white, stroke: MarkerPalette.stopOutline, line: 2.5)
                }
            case .selected:
                ctx.saveGState()
                ctx.setShadow(offset: CGSize(width: 0, height: 1), blur: 4, color: UIColor(white: 0, alpha: 0.35).cgColor)
                circle(21, fill: MarkerPalette.ink)
                ctx.restoreGState()
                circle(18, fill: .white)
                circle(18, fill: MarkerPalette.accent(dark: false), stroke: .white, line: 3)
            case .express(let tier):
                let accent = MarkerPalette.hex(0x2d64c8)
                let d: CGFloat = tier == .hi ? 16 : (tier == .mid ? 12 : 9)
                let border: CGFloat = tier == .hi ? 3 : (tier == .mid ? 2 : 1.5)
                let ring: CGFloat = tier == .hi ? 2 : (tier == .mid ? 1.5 : 1)
                circle(d + ring * 2, fill: accent)
                circle(d, fill: accent, stroke: .white, line: border)
            case .expressSelected:
                let accent = MarkerPalette.hex(0x2d64c8)
                ctx.saveGState()
                ctx.setShadow(offset: CGSize(width: 0, height: 1), blur: 4, color: UIColor(white: 0, alpha: 0.35).cgColor)
                circle(24, fill: accent)
                ctx.restoreGState()
                circle(20, fill: accent, stroke: .white, line: 3)
            case .catalog:
                circle(10, fill: UIColor(white: 1, alpha: 0.9))
                circle(8, fill: .white, stroke: MarkerPalette.catalogOutline, line: 2)
            case .catalogDimmed:
                circle(7, fill: UIColor(white: 1, alpha: 0.9))
                circle(5.6, fill: .white, stroke: MarkerPalette.catalogOutline, line: 1.4)
            }
            if let name = s.name, !name.isEmpty, let o = layout.textOrigin {
                let font = isBoldName(s.kind) ? nameFontBold : nameFont
                let halo: [NSAttributedString.Key: Any] = [
                    .font: font, .strokeColor: UIColor.white, .strokeWidth: 5, .foregroundColor: UIColor.white,
                ]
                let ink: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: MarkerPalette.ink]
                (name as NSString).draw(at: o, withAttributes: halo)
                (name as NSString).draw(at: o, withAttributes: ink)
            }
        }
    }
}

// MARK: stopped-stop ring (web stopped.css)

struct StoppedRingSpec: Hashable {
    var name: String
    /// `-1` for static ring (Reduce Motion on); `0..<8` for 2 s expanding pulse steps.
    var pulseStep: Int = -1
}

enum StoppedRingImage {
    struct Result {
        let image: UIImage
        let anchor: CGPoint
    }

    private static let cache: NSCache<NSString, CachedRing> = {
        let c = NSCache<NSString, CachedRing>()
        c.countLimit = 256
        return c
    }()

    private final class CachedRing {
        let value: Result
        init(_ v: Result) { value = v }
    }

    private static let font = UIFont.systemFont(ofSize: 12, weight: .bold)

    static func make(_ spec: StoppedRingSpec) -> Result {
        let key = "\(spec)" as NSString
        if let hit = cache.object(forKey: key) { return hit.value }
        let res = draw(spec)
        cache.setObject(CachedRing(res), forKey: key)
        return res
    }

    private static func draw(_ s: StoppedRingSpec) -> Result {
        let ringBox: CGFloat = 52
        let center = CGPoint(x: ringBox / 2, y: ringBox / 2)
        let accent = MarkerPalette.hex(0x2d64c8)
        let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: accent]
        let textSize = s.name.isEmpty ? .zero : (s.name as NSString).size(withAttributes: attrs)
        let chipW = s.name.isEmpty ? 0 : ceil(textSize.width) + 12
        let chipH: CGFloat = 22
        let chipX = center.x + 23
        let totalW = s.name.isEmpty ? ringBox : max(ringBox, chipX + chipW + 2)
        let totalH = ringBox

        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.opaque = false
        let img = UIGraphicsImageRenderer(size: CGSize(width: totalW, height: totalH), format: fmt).image { rc in
            let ctx = rc.cgContext
            // Outer pulse ring (static under Reduce Motion, animated otherwise)
            if s.pulseStep < 0 {
                let d: CGFloat = 30
                let rect = CGRect(x: center.x - d / 2, y: center.y - d / 2, width: d, height: d)
                ctx.setStrokeColor(accent.withAlphaComponent(0.6).cgColor)
                ctx.setLineWidth(2)
                ctx.strokeEllipse(in: rect.insetBy(dx: 1, dy: 1))
            } else {
                let t = CGFloat(s.pulseStep % 8) / 8.0
                let scale = 0.8 + 0.8 * t
                let alpha = 0.8 * (1.0 - t)
                let d: CGFloat = 30 * scale
                let rect = CGRect(x: center.x - d / 2, y: center.y - d / 2, width: d, height: d)
                ctx.setStrokeColor(accent.withAlphaComponent(alpha).cgColor)
                ctx.setLineWidth(2)
                ctx.strokeEllipse(in: rect.insetBy(dx: 1, dy: 1))
            }
            // White outer halo around the 20 pt ring
            let haloRect = CGRect(x: center.x - 12, y: center.y - 12, width: 24, height: 24)
            ctx.setStrokeColor(UIColor.white.cgColor)
            ctx.setLineWidth(2)
            ctx.strokeEllipse(in: haloRect.insetBy(dx: 1, dy: 1))
            // Base 20 pt ring (3 pt #2d64c8)
            let baseRect = CGRect(x: center.x - 10, y: center.y - 10, width: 20, height: 20)
            ctx.setStrokeColor(accent.cgColor)
            ctx.setLineWidth(3)
            ctx.strokeEllipse(in: baseRect.insetBy(dx: 1.5, dy: 1.5))

            if !s.name.isEmpty {
                let chipRect = CGRect(x: chipX, y: center.y - chipH / 2, width: chipW, height: chipH)
                let path = UIBezierPath(roundedRect: chipRect, cornerRadius: 5)
                ctx.setFillColor(UIColor.white.cgColor)
                path.fill()
                ctx.setStrokeColor(accent.cgColor)
                ctx.setLineWidth(1)
                UIBezierPath(roundedRect: chipRect.insetBy(dx: 0.5, dy: 0.5), cornerRadius: 5).stroke()
                (s.name as NSString).draw(at: CGPoint(x: chipX + 6, y: center.y - textSize.height / 2), withAttributes: attrs)
            }
        }
        return Result(image: img, anchor: CGPoint(x: center.x / totalW, y: 0.5))
    }
}

enum MeDotImage {
    static let image: UIImage = {
        let size: CGFloat = 18 + 8 * 2 + 4
        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: size, height: size), format: fmt).image { rc in
            let ctx = rc.cgContext
            let c = size / 2
            func disc(_ d: CGFloat, _ color: UIColor) {
                ctx.setFillColor(color.cgColor)
                ctx.fillEllipse(in: CGRect(x: c - d / 2, y: c - d / 2, width: d, height: d))
            }
            disc(18 + 16, MarkerPalette.hex(0x2d64c8, 0.22))
            disc(18 + 2, UIColor(white: 0, alpha: 0.2))
            disc(18, .white)
            disc(12, MarkerPalette.hex(0x2d64c8))
        }
    }()
}
