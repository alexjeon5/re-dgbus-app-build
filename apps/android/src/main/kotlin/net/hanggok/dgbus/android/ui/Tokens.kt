package net.hanggok.dgbus.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.design.DgbusTokens

@Immutable
data class DgColors(
    val bg: Color,
    val bg2: Color,
    val fg: Color,
    val muted: Color,
    val line: Color,
    val sign: Color,
    val signFg: Color,
    val gs: Color,
    val yc: Color,
    val exp: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val warn: Color,
    val err: Color,
    val passed: Color,
)

private fun DgbusTokens.Palette.toColors() = DgColors(
    bg = Color(bg), bg2 = Color(bg2), fg = Color(fg), muted = Color(muted), line = Color(line),
    sign = Color(sign), signFg = Color(signFg), gs = Color(gs), yc = Color(yc), exp = Color(exp),
    accent = Color(accent), accentSoft = Color(accentSoft), onAccent = Color(onAccent),
    warn = Color(warn), err = Color(err), passed = Color(passed),
)

/** Thin adapter over the generated [DgbusTokens] (apps/design/generated, compiled in :shared). */
object DgTokens {
    val light = DgbusTokens.light.toColors()
    val dark = DgbusTokens.dark.toColors()

    object Radius {
        val sign = DgbusTokens.Radius.sign.dp
        val control = DgbusTokens.Radius.control.dp
        val block = DgbusTokens.Radius.block.dp
        val panel = DgbusTokens.Radius.panel.dp
        val sheet = DgbusTokens.Radius.sheet.dp
        val pill = DgbusTokens.Radius.pill.dp
    }

    object Size {
        val touch = DgbusTokens.Size.touch.dp
        val iconBtn = DgbusTokens.Size.iconBtn.dp
        val chip = DgbusTokens.Size.chip.dp
        val signMinWidth = DgbusTokens.Size.signMinWidth.dp
        val sheetHandleWidth = DgbusTokens.Size.sheetHandle[0].dp
        val sheetHandleHeight = DgbusTokens.Size.sheetHandle[1].dp
    }

    object Shadow {
        val lightColor = Color(DgbusTokens.Shadow.light.color)
        val darkColor = Color(DgbusTokens.Shadow.dark.color)
        val offsetY = DgbusTokens.Shadow.light.y.dp
        val blur = DgbusTokens.Shadow.light.blur.dp
        val elevation = 10.dp
    }

    object Type {
        val bodySize = DgbusTokens.Typography.Body.size.sp
        val bodyLineHeight = (DgbusTokens.Typography.Body.size * DgbusTokens.Typography.Body.lineHeight).sp
        val smallSize = DgbusTokens.Typography.small.sp
        val chipSize = DgbusTokens.Typography.chip.sp
        val signSize = DgbusTokens.Typography.Sign.size.sp
        val signWeight = FontWeight(DgbusTokens.Typography.Sign.weight)
        val strongWeight = FontWeight(DgbusTokens.Typography.strong)
    }

    object Layout {
        val phoneMax = DgbusTokens.Layout.phoneMax.dp
        val twoPaneMinWidth = DgbusTokens.Layout.twoPaneMinWidth.dp
    }

    /** Glass material (tokens.material.glass). */
    object Glass {
        val lightBg = Color(DgbusTokens.Material.Glass.lightBg)
        val darkBg = Color(DgbusTokens.Material.Glass.darkBg)
        val edgeLight = Color(DgbusTokens.Material.Glass.edgeLight)
        val edgeDark = Color(DgbusTokens.Material.Glass.edgeDark)
    }
}

val LocalDgColors: ProvidableCompositionLocal<DgColors> = staticCompositionLocalOf { DgTokens.light }

object Dg {
    val colors: DgColors
        @Composable
        @ReadOnlyComposable
        get() = LocalDgColors.current
}
