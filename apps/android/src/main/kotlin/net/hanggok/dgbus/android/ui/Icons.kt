package net.hanggok.dgbus.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object DgIcons {
    private val Ink = SolidColor(Color.Black)

    val Search: ImageVector by lazy {
        vector("Search") {
            stroke {
                circle(11f, 11f, 6.5f)
                moveTo(15.6f, 15.6f)
                lineTo(20.5f, 20.5f)
            }
        }
    }

    val Star: ImageVector by lazy {
        vector("Star") {
            stroke {
                starPath()
            }
        }
    }

    val StarFilled: ImageVector by lazy {
        vector("StarFilled") {
            path(
                fill = Ink,
                stroke = Ink,
                strokeLineWidth = 1.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                starPath()
            }
        }
    }

    val Gear: ImageVector by lazy {
        vector("Gear") {
            stroke {
                circle(12f, 12f, 3f)
                moveTo(12f, 3f)
                lineTo(12f, 5.2f)
                moveTo(12f, 18.8f)
                lineTo(12f, 21f)
                moveTo(3f, 12f)
                lineTo(5.2f, 12f)
                moveTo(18.8f, 12f)
                lineTo(21f, 12f)
                moveTo(5.6f, 5.6f)
                lineTo(7.2f, 7.2f)
                moveTo(16.8f, 16.8f)
                lineTo(18.4f, 18.4f)
                moveTo(18.4f, 5.6f)
                lineTo(16.8f, 7.2f)
                moveTo(7.2f, 16.8f)
                lineTo(5.6f, 18.4f)
                circle(12f, 12f, 6.8f)
            }
        }
    }

    val Locate: ImageVector by lazy {
        vector("Locate") {
            stroke {
                circle(12f, 12f, 3.2f)
                circle(12f, 12f, 7.5f)
                moveTo(12f, 2.5f)
                lineTo(12f, 5f)
                moveTo(12f, 19f)
                lineTo(12f, 21.5f)
                moveTo(2.5f, 12f)
                lineTo(5f, 12f)
                moveTo(19f, 12f)
                lineTo(21.5f, 12f)
            }
        }
    }

    val Back: ImageVector by lazy {
        vector("Back") {
            stroke {
                moveTo(15f, 5f)
                lineTo(8f, 12f)
                lineTo(15f, 19f)
            }
        }
    }

    val Close: ImageVector by lazy {
        vector("Close") {
            stroke {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }
    }

    val Bus: ImageVector by lazy {
        vector("Bus") {
            stroke {
                moveTo(7f, 4f)
                lineTo(17f, 4f)
                arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 19f, 6f)
                lineTo(19f, 16f)
                arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.5f, 17.5f)
                lineTo(6.5f, 17.5f)
                arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5f, 16f)
                lineTo(5f, 6f)
                arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 7f, 4f)
                close()
                moveTo(5f, 11.5f)
                lineTo(19f, 11.5f)
                moveTo(8f, 14.5f)
                lineTo(8.5f, 14.5f)
                moveTo(15.5f, 14.5f)
                lineTo(16f, 14.5f)
                moveTo(7.5f, 17.5f)
                lineTo(7.5f, 20f)
                moveTo(16.5f, 17.5f)
                lineTo(16.5f, 20f)
            }
        }
    }

    val Chevron: ImageVector by lazy {
        vector("Chevron") {
            stroke {
                moveTo(9f, 6f)
                lineTo(15f, 12f)
                lineTo(9f, 18f)
            }
        }
    }

    private fun vector(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.stroke(block: PathBuilder.() -> Unit) {
        path(
            stroke = Ink,
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx - r, cy)
        close()
    }

    private fun PathBuilder.starPath() {
        moveTo(12f, 3.5f)
        lineTo(14.6f, 8.8f)
        lineTo(20.5f, 9.7f)
        lineTo(16.2f, 13.8f)
        lineTo(17.2f, 19.6f)
        lineTo(12f, 16.9f)
        lineTo(6.8f, 19.6f)
        lineTo(7.8f, 13.8f)
        lineTo(3.5f, 9.7f)
        lineTo(9.4f, 8.8f)
        close()
    }
}
