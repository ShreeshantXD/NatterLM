package dev.natter.mobile.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** A 16-unit icon with the same margin as a Material icon, so both kinds look equally large. */
internal fun monoIcon(name: String, mirrored: Boolean = false, build: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder("Mono.$name", 24.dp, 24.dp, 20f, 20f, autoMirror = mirrored).addGroup(translationX = 2f, translationY = 2f).apply(build).clearGroup().build()

internal fun ImageVector.Builder.shape(path: String, evenOdd: Boolean = false, alpha: Float = 1f) {
    addPath(addPathNodes(path), if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero, fill = SolidColor(Color.Black), fillAlpha = alpha)
}
