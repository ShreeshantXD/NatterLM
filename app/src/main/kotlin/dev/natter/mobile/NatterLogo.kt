package dev.natter.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** NatterLM logo drawn from path data in code: white N with speech-bubble tail and blue dot on charcoal. */
val NatterLogo: ImageVector by lazy {
    ImageVector.Builder(
        name = "NatterLogo",
        defaultWidth = 512.dp,
        defaultHeight = 512.dp,
        viewportWidth = 512f,
        viewportHeight = 512f,
    ).apply {
        // Pure black lets the in-chat mark blend into the dark chat background; launcher keeps handoff charcoal.
        addPath(pathData = addPathNodes("M0,0h512v512h-512z"), fill = SolidColor(Color.Black))
        addGroup(
            scaleX = 0.86f,
            scaleY = 0.86f,
            translationX = 53.9f,
            translationY = 10.04f,
        )
        addPath(
            pathData = addPathNodes("M130 396C162 386 176 362 176 326V176L336 332V262"),
            stroke = SolidColor(Color.White),
            strokeLineWidth = 44f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        addPath(
            pathData = addPathNodes("M305 176a31 31 0 1 0 62 0a31 31 0 1 0-62 0z"),
            fill = SolidColor(Color(0xFF1B9BF2)),
        )
        clearGroup()
    }.build()
}
