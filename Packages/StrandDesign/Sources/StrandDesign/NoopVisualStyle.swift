import SwiftUI

// MARK: - NOOP visual foundation
//
// These tokens describe the visual treatment used by NOOP's existing views. They deliberately
// contain no navigation, state, or domain semantics: screens keep their current hierarchy and data
// bindings, while cards, gauges, typography, and chrome share one maintainable source of truth.

public enum NoopVisualStyle {
    // "Bento" surfaces: a cool, near-neutral canvas with flat cards that sit on it like tiles in a box.
    // Light is a cool grey-blue paper under white tiles; dark is a near-black blue under slate tiles with
    // a faint rim. Domain cards tint their tile (see `NoopPanelSurface`), so identity comes from colour
    // blocks rather than shadows or gradients. Twin of Android's `LightTokens` / `DarkTokens`.
    public static let canvas = Color(light: "#EEF1F6", dark: "#0A0C12")
    public static let surface = Color(light: "#FFFFFF", dark: "#161924")
    public static let surfaceTop = Color(light: "#FFFFFF", dark: "#1B1F2B")
    public static let surfaceBottom = Color(light: "#FFFFFF", dark: "#161924")
    public static let inset = Color(light: "#E4E8EF", dark: "#10131B")

    public static let border = Color(light: "#E1E5EC", dark: "#232838")
    public static let borderHighlight = Color(light: "#FFFFFF", dark: "#2C3244")
    public static let divider = Color(light: "#E6E9EF", dark: "#20242F")

    public static let primaryText = Color(light: "#141826", dark: "#F1F3F8")
    public static let secondaryText = Color(light: "#555D73", dark: "#9AA1B5")
    public static let tertiaryText = Color(light: "#737B8F", dark: "#757D92")

    public static let mint = Color(light: "#149A78", dark: "#69DDB8")
    public static let mintDeep = Color(light: "#0D765C", dark: "#13A982")
    public static let mintGlow = Color(light: "#38C99E", dark: "#54E6BD")

    /// How strongly a domain tint fills a Bento tile. High enough that Charge / Effort / Rest / Stress
    /// read as coloured blocks, low enough that the regular text tokens keep AA contrast on top.
    public static let tileTintLight: Double = 0.13
    public static let tileTintDark: Double = 0.14

    public static let cardRadius: CGFloat = 28
    public static let compactRadius: CGFloat = 20
    public static let pillRadius: CGFloat = 999
    public static let pagePadding: CGFloat = 16
    public static let cardPadding: CGFloat = 16
    public static let itemGap: CGFloat = 12
    public static let sectionGap: CGFloat = 26
}

/// Shared card/panel treatment — the Bento tile. A flat surface with continuous corners and a hairline
/// rim, no gradient and no drop shadow. A `tint` fills the whole tile with a soft wash of the domain
/// colour (mint Charge, coral Effort, lavender Rest, amber Stress), which is what makes the layout read
/// as a box of coloured tiles. `elevated` panels (sheets, popovers) keep a soft shadow off iOS.
public struct NoopPanelSurface: View {
    public var tint: Color?
    public var cornerRadius: CGFloat
    public var elevated: Bool
    public var surfaceOpacity: Double
    @Environment(\.colorScheme) private var scheme

    public init(
        tint: Color? = nil,
        cornerRadius: CGFloat = NoopVisualStyle.cardRadius,
        elevated: Bool = false,
        surfaceOpacity: Double = 1
    ) {
        self.tint = tint
        self.cornerRadius = cornerRadius
        self.elevated = elevated
        self.surfaceOpacity = surfaceOpacity
    }

    public var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let wash = scheme == .dark ? NoopVisualStyle.tileTintDark : NoopVisualStyle.tileTintLight
        // One flat fill plus (for a domain card) one flat tint layer: two solid layers composite cheaply
        // in long scrolling stacks, which is why the old per-card gradients and blurred shadows went.
        shape
            .fill(elevated ? NoopVisualStyle.surfaceTop : NoopVisualStyle.surface)
            .overlay {
                if let tint {
                    shape.fill(tint.opacity(wash))
                }
            }
            .overlay(shape.strokeBorder(
                tint?.opacity(scheme == .dark ? 0.20 : 0.16) ?? NoopVisualStyle.border,
                lineWidth: scheme == .dark ? 1 : 0.8
            ))
            #if !os(iOS)
            .shadow(
                color: elevated ? .black.opacity(scheme == .dark ? 0.40 : 0.10) : .clear,
                radius: elevated ? 18 : 0,
                x: 0,
                y: elevated ? 8 : 0
            )
            #endif
            .opacity(surfaceOpacity)
    }
}

/// Shared edge-to-edge chrome for sheet and split-view headers. Unlike a card it has no
/// rounded outline or elevation, but it uses the same top-lit surface ramp and divider token.
public struct NoopChromeSurface: View {
    public init() {}

    public var body: some View {
        NoopVisualStyle.canvas
        .overlay(alignment: .bottom) {
            Rectangle()
                .fill(NoopVisualStyle.divider)
                .frame(height: 0.5)
        }
    }
}

public extension View {
    func noopPanel(
        tint: Color? = nil,
        cornerRadius: CGFloat = NoopVisualStyle.cardRadius,
        elevated: Bool = false,
        surfaceOpacity: Double = 1
    ) -> some View {
        background {
            NoopPanelSurface(
                tint: tint,
                cornerRadius: cornerRadius,
                elevated: elevated,
                surfaceOpacity: surfaceOpacity
            )
        }
    }
}
