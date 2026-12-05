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

// TODO: Replace this hand-copied token table with apps/design/generated/Tokens.kt once the token generator lands.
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

object DgTokens {
    val light = DgColors(
        bg = Color(0xFFFFFFFF),
        bg2 = Color(0xFFF3F3F1),
        fg = Color(0xFF1D1E20),
        muted = Color(0xFF6B6E73),
        line = Color(0xFFE6E6E3),
        sign = Color(0xFF34373C),
        signFg = Color(0xFFFFFFFF),
        gs = Color(0xFF7DBC2F),
        yc = Color(0xFFE9A23B),
        exp = Color(0xFFC8323A),
        accent = Color(0xFF2D64C8),
        accentSoft = Color(0xFF2D64C8).copy(alpha = 0.11f),
        onAccent = Color(0xFFFFFFFF),
        warn = Color(0xFF9A6700),
        err = Color(0xFFC8323A),
        passed = Color(0xFFC3C5C9),
    )

    val dark = DgColors(
        bg = Color(0xFF1C1D20),
        bg2 = Color(0xFF26272B),
        fg = Color(0xFFECECEC),
        muted = Color(0xFF9A9CA1),
        line = Color(0xFF2E2F34),
        sign = Color(0xFF4A4E55),
        signFg = Color(0xFFFFFFFF),
        gs = Color(0xFF7DBC2F),
        yc = Color(0xFFE9A23B),
        exp = Color(0xFFE2575C),
        accent = Color(0xFF7AA7F0),
        accentSoft = Color(0xFF7AA7F0).copy(alpha = 0.16f),
        onAccent = Color(0xFF0D1626),
        warn = Color(0xFFD4A72C),
        err = Color(0xFFE2575C),
        passed = Color(0xFF4A4C52),
    )

    object Radius {
        val sign = 6.dp
        val control = 10.dp
        val block = 12.dp
        val panel = 16.dp
        val pill = 999.dp
    }

    object Size {
        val touch = 44.dp
        val iconBtn = 40.dp
        val chip = 32.dp
        val signMinWidth = 48.dp
        val sheetHandleWidth = 40.dp
        val sheetHandleHeight = 4.dp
    }

    object Shadow {
        val lightColor = Color(0x24000000)
        val darkColor = Color(0x80000000)
        val offsetY = 6.dp
        val blur = 24.dp
        val elevation = 10.dp
    }

    object Type {
        val bodySize = 15.sp
        val bodyLineHeight = (15f * 1.45f).sp
        val smallSize = 13.sp
        val chipSize = 12.sp
        val signSize = 13.sp
        val signWeight = FontWeight.Bold
        val strongWeight = FontWeight.SemiBold
    }

    object Layout {
        val phoneMax = 600.dp
        val twoPaneMinWidth = 1000.dp
    }
}

val LocalDgColors: ProvidableCompositionLocal<DgColors> = staticCompositionLocalOf { DgTokens.light }

object Dg {
    val colors: DgColors
        @Composable
        @ReadOnlyComposable
        get() = LocalDgColors.current
}
