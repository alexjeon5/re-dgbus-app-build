import SwiftUI

// Official Liquid Glass on iOS 26+, material fallback below.

extension View {
    /// Glass surface behind floating controls and panels.
    @ViewBuilder
    func glassSurface(cornerRadius: CGFloat = Tokens.radiusPanel, interactive: Bool = false) -> some View {
        if #available(iOS 26, *) {
            if interactive {
                self
                    .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                    .glassEffect(.regular.interactive(), in: .rect(cornerRadius: cornerRadius))
            } else {
                self
                    .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                    .glassEffect(.regular, in: .rect(cornerRadius: cornerRadius))
            }
        } else {
            self
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        }
    }

    /// Content panel (lists, arrival cards): the web's solid `--bg` panel with `--shadow`.
    /// Liquid Glass stays on floating controls only; a large glass panel over the map turns gray.
    @ViewBuilder
    func contentPanel(cornerRadius: CGFloat = Tokens.radiusPanel) -> some View {
        if #available(iOS 26, *) {
            // Apple Liquid Glass for panels floating over the map (user decision 2026-12-05).
            self
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .glassEffect(.regular, in: .rect(cornerRadius: cornerRadius))
        } else {
            self
                .background(Tokens.bg, in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .shadow(color: .black.opacity(0.14), radius: 12, y: 6)
        }
    }

    @ViewBuilder
    func glassCircle() -> some View {
        if #available(iOS 26, *) {
            self.glassEffect(.regular.interactive(), in: .circle)
        } else {
            self.background(.ultraThinMaterial, in: Circle())
        }
    }

    @ViewBuilder
    func glassButtonStyle() -> some View {
        if #available(iOS 26, *) {
            self.buttonStyle(.glass)
        } else {
            self.buttonStyle(.bordered)
        }
    }
}

/// Groups neighbouring glass elements so they blend and share one sampling region.
struct GlassGroup<Content: View>: View {
    var spacing: CGFloat = 12
    @ViewBuilder var content: @MainActor () -> Content

    init(spacing: CGFloat = 12, @ViewBuilder content: @escaping @MainActor () -> Content) {
        self.spacing = spacing
        self.content = content
    }

    var body: some View {
        if #available(iOS 26, *) {
            GlassEffectContainer(spacing: spacing) { content() }
        } else {
            content()
        }
    }
}
