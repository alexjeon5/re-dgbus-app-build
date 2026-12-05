import SwiftUI

/// Route number sign: region colour, express gets the red edge. Sizes follow the mockups (.sign / .lg / .sm).
struct RouteSign: View {
    enum Size { case small, regular, large }
    private static let gyeongsanFg = Color(red: 0x1d / 255.0, green: 0x1e / 255.0, blue: 0x20 / 255.0)

    let no: String
    let region: Region
    var express = false
    var size: Size = .regular

    private var height: CGFloat { size == .large ? 34 : (size == .small ? 22 : 26) }
    private var minWidth: CGFloat { size == .large ? 60 : (size == .small ? 38 : Tokens.signMinWidth) }
    private var font: CGFloat { size == .large ? 18 : (size == .small ? 12 : 14) }
    private var edge: CGFloat { size == .small ? 3 : 4 }

    var body: some View {
        Text(no)
            .font(.system(size: font, weight: .bold).monospacedDigit())
            .lineLimit(1)
            .foregroundStyle(region == .gyeongsan || region == .yeongcheon ? Self.gyeongsanFg : Tokens.signFg)
            .padding(.leading, express ? edge + 5 : 8)
            .padding(.trailing, 8)
            .frame(minWidth: minWidth, minHeight: height)
            .background(Tokens.region(region))
            .overlay(alignment: .leading) {
                if express { Tokens.exp.frame(width: edge) }
            }
            .clipShape(RoundedRectangle(cornerRadius: Tokens.radiusSign))
            .accessibilityLabel(no)
    }
}

/// Arrival row (mockup `.row`): sign, direction + caption, big time on the right.
struct ArrivalRow: View {
    let arrival: Arrival
    var first = false

    var body: some View {
        HStack(spacing: 10) {
            RouteSign(no: arrival.routeNo, region: arrival.region, express: arrival.express)
            VStack(alignment: .leading, spacing: 1) {
                Text(arrival.destination).font(.system(size: 15, weight: .medium)).lineLimit(1)
                let caption = [arrival.stopsLeftText, arrival.lowFloor ? "저상" : ""].filter { !$0.isEmpty }
                if !caption.isEmpty {
                    Text(caption.joined(separator: " · ")).font(.system(size: 12)).foregroundStyle(Tokens.muted).lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            Text(arrival.minutesText)
                .font(.system(size: 20, weight: .bold).monospacedDigit())
                .foregroundStyle(arrival.ended ? Tokens.muted : (first ? Tokens.accent : Tokens.fg))
                .lineLimit(1).minimumScaleFactor(0.7)
        }
        .padding(.vertical, 7)
        .frame(minHeight: 52)
        .opacity(arrival.ended ? 0.55 : 1)
        .contentShape(Rectangle())
    }
}

struct RowDivider: View {
    var body: some View { Tokens.line.frame(height: 1) }
}

/// Plain icon button on a panel (44 pt target).
struct IconButton: View {
    let icon: DgIcon
    let label: String
    var filled = false
    var tint: Color = Tokens.muted
    let action: @MainActor () -> Void

    var body: some View {
        Button(action: action) {
            DgIconView(icon: icon, size: 22, filled: filled)
                .foregroundStyle(tint)
                .frame(width: Tokens.touch, height: Tokens.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Round control floating over the map (Liquid Glass on iOS 26).
struct MapControlButton: View {
    let icon: DgIcon
    let label: String
    var tint: Color = Tokens.fg
    var busy = false
    let action: @MainActor () -> Void

    var body: some View {
        Button(action: action) {
            Group {
                if busy { ProgressView() } else { DgIconView(icon: icon, size: 22) }
            }
            .foregroundStyle(tint)
            .frame(width: Tokens.touch, height: Tokens.touch)
            .glassCircle()
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Segmented pill (mockup `.seg`): equal columns, selected one raised.
struct SegmentBar<ID: Hashable>: View {
    struct Item: Identifiable {
        let id: ID
        let title: String
        var count: String? = nil
    }
    let items: [Item]
    let selection: ID?
    let onSelect: (ID) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(items) { item in
                let on = item.id == selection
                Button { onSelect(item.id) } label: {
                    HStack(spacing: 4) {
                        Text(item.title).lineLimit(1)
                        if let c = item.count { Text(c).foregroundStyle(Tokens.muted).lineLimit(1) }
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(on ? Tokens.fg : Tokens.muted)
                    .frame(maxWidth: .infinity, minHeight: 38)
                    .background {
                        if on {
                            Capsule().fill(Tokens.bg).shadow(color: .black.opacity(0.15), radius: 1.5, y: 1)
                        }
                    }
                    .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(3)
        .background(Tokens.bg2, in: Capsule())
    }
}

/// Short non-blocking message (web toast / status pill).
struct NoticePill: View {
    let text: String
    var body: some View {
        Text(text)
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(Tokens.fg)
            .multilineTextAlignment(.center)
            .lineLimit(2)
            .padding(.horizontal, 14).padding(.vertical, 6).frame(minHeight: Tokens.chip)
            .glassSurface(cornerRadius: Tokens.chip / 2)
            .accessibilityAddTraits(.updatesFrequently)
    }
}

/// Web-style single notice bar (alert > prompt > toast > update > status).
struct NoticeBar: View {
    let notice: NoticeUi
    var onAction: (String) -> Void = { _ in }

    var body: some View {
        switch notice.kind {
        case .status:
            Text(notice.text)
                .font(.footnote.weight(.medium))
                .foregroundStyle(Tokens.bg)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(Tokens.fg, in: Capsule())
                .shadow(color: .black.opacity(0.18), radius: 8, y: 4)
                .accessibilityAddTraits(.updatesFrequently)

        case .toast:
            VStack(alignment: .leading, spacing: 2) {
                Text(notice.text)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(Tokens.bg)
                if let sub = notice.sub, !sub.isEmpty {
                    Text(sub)
                        .font(.caption)
                        .foregroundStyle(Tokens.bg.opacity(0.85))
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(maxWidth: 420, alignment: .leading)
            .background(Tokens.fg, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
            .shadow(color: .black.opacity(0.18), radius: 10, y: 4)
            .accessibilityAddTraits(.updatesFrequently)

        case .alert:
            noticeCard(background: Tokens.err, titleColor: .white, subColor: .white.opacity(0.9), borderColor: nil,
                       primaryBg: .white, primaryFg: Tokens.err, secondaryBorder: .white.opacity(0.4), secondaryFg: .white)

        case .prompt:
            noticeCard(background: Tokens.bg, titleColor: Tokens.fg, subColor: Tokens.muted, borderColor: Tokens.accent,
                       primaryBg: Tokens.accent, primaryFg: Tokens.onAccent, secondaryBorder: Tokens.line, secondaryFg: Tokens.fg)

        case .update:
            noticeCard(background: Tokens.bg, titleColor: Tokens.fg, subColor: Tokens.muted, borderColor: Tokens.line,
                       primaryBg: Tokens.accent, primaryFg: Tokens.onAccent, secondaryBorder: Tokens.line, secondaryFg: Tokens.fg)
        }
    }

    private func noticeCard(background: Color, titleColor: Color, subColor: Color, borderColor: Color?,
                            primaryBg: Color, primaryFg: Color, secondaryBorder: Color, secondaryFg: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(notice.text)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(titleColor)
            if let sub = notice.sub, !sub.isEmpty {
                Text(sub)
                    .font(.caption)
                    .foregroundStyle(subColor)
            }
            if !notice.actions.isEmpty {
                HStack(spacing: 8) {
                    ForEach(Array(notice.actions.enumerated()), id: \.offset) { idx, label in
                        let primary = idx == 0
                        Button { onAction(label) } label: {
                            Text(label)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(primary ? primaryFg : secondaryFg)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                                .frame(maxWidth: .infinity, minHeight: Tokens.touch)
                                .padding(.horizontal, 10)
                                .background(primary ? primaryBg : .clear,
                                            in: RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                                .overlay {
                                    if !primary {
                                        RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous)
                                            .stroke(secondaryBorder, lineWidth: 1)
                                    }
                                }
                                .contentShape(RoundedRectangle(cornerRadius: Tokens.radiusControl, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.top, 6)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: 420, alignment: .leading)
        .background(background, in: RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous))
        .overlay {
            if let borderColor {
                RoundedRectangle(cornerRadius: Tokens.radiusBlock, style: .continuous)
                    .stroke(borderColor, lineWidth: notice.kind == .prompt ? 2 : 1)
            }
        }
        .shadow(color: .black.opacity(0.18), radius: 12, y: 6)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isHeader)
    }
}

/// Dismissed with a short non-blocking banner; shown only when the link is not live.
struct ConnectionBanner: View {
    let state: ConnectionState

    var body: some View {
        if let text {
            Text(text)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Tokens.warn)
                .lineLimit(2)
                .padding(.horizontal, 12).padding(.vertical, 6).frame(minHeight: Tokens.chip)
                .glassSurface(cornerRadius: Tokens.chip / 2)
                .accessibilityAddTraits(.updatesFrequently)
        }
    }

    private var text: String? {
        switch state {
        case .live, .connecting, .polling: return nil
        case .offline: return "연결 끊김, 다시 연결하는 중"
        case .updateRequired: return "업데이트 필요"
        }
    }
}

/// Loading / empty / error line inside a list (web `.empty` messages).
struct StateLine: View {
    let text: String
    var loading = false
    var body: some View {
        HStack(spacing: 8) {
            if loading { ProgressView().controlSize(.small) }
            Text(text).font(.system(size: 13)).foregroundStyle(Tokens.muted)
        }
        .frame(maxWidth: .infinity, minHeight: Tokens.touch)
        .padding(.vertical, 8)
    }
}
