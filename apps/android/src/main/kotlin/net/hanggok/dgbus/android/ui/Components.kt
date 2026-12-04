package net.hanggok.dgbus.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import net.hanggok.dgbus.ArrivalRow
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.StopSummary

internal const val SIGN_ON_BRIGHT_TEXT_ARGB: Long = 0xFF1D1E20L
internal const val SIGN_LIGHT_TEXT_ARGB: Long = 0xFFFFFFFFL

internal enum class SignFillToken {
    Sign,
    Gyeongsan,
    Yeongcheon,
    Neutral,
}

internal data class SignStyle(
    val fill: SignFillToken,
    val textArgb: Long?,
    val expressBar: Boolean,
    val hairlineBorder: Boolean,
)

internal fun regionSignStyle(region: Region?, express: Boolean): SignStyle = when (region) {
    Region.Daegu -> SignStyle(
        fill = SignFillToken.Sign,
        textArgb = SIGN_LIGHT_TEXT_ARGB,
        expressBar = express,
        hairlineBorder = false,
    )
    Region.Gyeongsan -> SignStyle(
        fill = SignFillToken.Gyeongsan,
        textArgb = SIGN_ON_BRIGHT_TEXT_ARGB,
        expressBar = express,
        hairlineBorder = false,
    )
    Region.Yeongcheon -> SignStyle(
        fill = SignFillToken.Yeongcheon,
        textArgb = SIGN_ON_BRIGHT_TEXT_ARGB,
        expressBar = express,
        hairlineBorder = false,
    )
    null -> SignStyle(
        fill = SignFillToken.Neutral,
        textArgb = null,
        expressBar = express,
        hairlineBorder = true,
    )
}

fun regionColor(region: Region, express: Boolean, colors: DgColors): Color = when {
    express -> colors.exp
    region == Region.Gyeongsan -> colors.gs
    region == Region.Yeongcheon -> colors.yc
    else -> colors.sign
}

@Composable
fun RouteSign(
    routeNo: String,
    region: Region?,
    express: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val style = regionSignStyle(region = region, express = express)
    val fillColor = when (style.fill) {
        SignFillToken.Sign -> colors.sign
        SignFillToken.Gyeongsan -> colors.gs
        SignFillToken.Yeongcheon -> colors.yc
        SignFillToken.Neutral -> colors.bg2
    }
    val textColor = when (style.fill) {
        SignFillToken.Sign -> colors.signFg
        SignFillToken.Gyeongsan, SignFillToken.Yeongcheon -> Color(SIGN_ON_BRIGHT_TEXT_ARGB)
        SignFillToken.Neutral -> colors.fg
    }
    val shape = RoundedCornerShape(DgTokens.Radius.sign)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = DgTokens.Size.signMinWidth)
            .clip(shape)
            .background(fillColor)
            .then(
                if (style.hairlineBorder) {
                    Modifier.border(width = 0.5.dp, color = colors.line, shape = shape)
                } else {
                    Modifier
                },
            )
            .drawWithContent {
                drawContent()
                if (style.expressBar) {
                    val w = 4.dp.toPx()
                    drawRect(colors.exp, Offset.Zero, Size(w, size.height))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = routeNo,
            color = textColor,
            fontSize = DgTokens.Type.signSize,
            fontWeight = DgTokens.Type.signWeight,
            lineHeight = 16.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(
                start = if (style.expressBar) 10.dp else 8.dp,
                end = 8.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
        )
    }
}

@Composable
fun LowFloorMark(lowFloor: Boolean?, modifier: Modifier = Modifier) {
    if (lowFloor != true) return
    val tint = Dg.colors.accent
    Canvas(modifier = modifier.size(14.dp).semantics { contentDescription = "저상" }) {
        val w = size.width
        val h = size.height
        val sw = w * 0.13f
        drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.44f, h * 0.2f))
        drawLine(tint, Offset(w * 0.44f, h * 0.34f), Offset(w * 0.44f, h * 0.58f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.44f, h * 0.58f), Offset(w * 0.72f, h * 0.58f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.72f, h * 0.58f), Offset(w * 0.8f, h * 0.84f), sw, StrokeCap.Round)
        drawArc(
            color = tint,
            startAngle = 35f,
            sweepAngle = 235f,
            useCenter = false,
            topLeft = Offset(w * 0.16f, h * 0.44f),
            size = Size(w * 0.46f, h * 0.46f),
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
    }
}

@Composable
fun ArrivalLine(
    row: ArrivalRow,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val isSoon = row.etaText == "곧 도착" || row.etaText == "1분" || row.etaText == "2분"
    val isEnded = row.etaText.contains("종료") || row.etaText.contains("없음") || row.etaText == "-"
    val etaColor = when {
        isSoon -> colors.accent
        isEnded -> colors.muted
        else -> colors.fg
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteSign(row.routeNo, row.region, row.express)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!row.dirLabel.isNullOrBlank()) {
                Text(
                    text = row.dirLabel,
                    color = if (isEnded) colors.muted else colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    fontWeight = DgTokens.Type.strongWeight,
                    lineHeight = 20.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!row.stopsLeftText.isNullOrBlank() || row.lowFloor == true) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LowFloorMark(row.lowFloor)
                    if (!row.stopsLeftText.isNullOrBlank()) {
                        Text(
                            text = row.stopsLeftText,
                            color = colors.muted,
                            fontSize = DgTokens.Type.chipSize,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Text(
            text = row.etaText,
            color = etaColor,
            fontSize = if (isEnded) DgTokens.Type.smallSize else 16.sp,
            fontWeight = if (isEnded) DgTokens.Type.strongWeight else FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun StopRowItem(stop: StopSummary, onClick: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    StopRowItem(stop.name, stop.sub, stop.distanceM, onClick, modifier)
}

@Composable
fun StopRowItem(
    name: String,
    subtitle: String? = null,
    distanceM: Int? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(colors.bg)
                .border(2.dp, colors.fg, CircleShape),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = name,
                color = colors.fg,
                fontSize = DgTokens.Type.bodySize,
                fontWeight = FontWeight.Medium,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (distanceM != null) {
            Text(
                text = formatDistance(distanceM),
                color = colors.muted,
                fontSize = DgTokens.Type.smallSize,
                fontWeight = DgTokens.Type.strongWeight,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
            )
        }
        Icon(DgIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
    }
}

@Composable
fun IconButtonGlass(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    active: Boolean = false,
    tint: Color? = null,
) {
    val colors = Dg.colors
    val base = if (active) {
        modifier.size(DgTokens.Size.touch).clip(CircleShape).background(colors.accent)
    } else {
        modifier.size(DgTokens.Size.touch).glass(shape = CircleShape)
    }
    Box(
        modifier = base.clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) colors.onAccent else (tint ?: colors.fg),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Dg.colors.muted,
        fontSize = DgTokens.Type.chipSize,
        fontWeight = DgTokens.Type.strongWeight,
        lineHeight = 16.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Dg.colors.muted,
        fontSize = DgTokens.Type.smallSize,
        lineHeight = 18.sp,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
    )
}

private fun formatDistance(distanceM: Int): String =
    if (distanceM < 1000) "${distanceM}m" else String.format(Locale.US, "%.1fkm", distanceM / 1000.0)
