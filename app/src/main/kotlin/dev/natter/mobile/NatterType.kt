@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.natter.mobile

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

const val NATTER_FONT_DEFAULT = "Manrope"
const val NATTER_FONT_SYSTEM = "System"

/** Curated UI/chat font choices; the user picks one in Appearance settings. */
val NATTER_FONT_OPTIONS = listOf(
    NATTER_FONT_DEFAULT,
    "Inter",
    "Geist",
    "Plus Jakarta Sans",
    "Hanken Grotesk",
    "DM Sans",
    NATTER_FONT_SYSTEM,
)

private fun variableFamily(resId: Int): FontFamily = FontFamily(
    Font(resId, FontWeight.Thin, variationSettings = FontVariation.Settings(FontVariation.weight(100))),
    Font(resId, FontWeight.Light, variationSettings = FontVariation.Settings(FontVariation.weight(300))),
    Font(resId, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(resId, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(resId, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(resId, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(resId, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800))),
    Font(resId, FontWeight.Black, variationSettings = FontVariation.Settings(FontVariation.weight(900))),
)

private val natterFontFamilies: Map<String, FontFamily> by lazy {
    mapOf(
        "Inter" to variableFamily(R.font.inter_variable),
        "Geist" to variableFamily(R.font.geist_variable),
        "Manrope" to variableFamily(R.font.manrope_variable),
        "Plus Jakarta Sans" to variableFamily(R.font.plus_jakarta_sans_variable),
        "Hanken Grotesk" to variableFamily(R.font.hanken_grotesk_variable),
        "DM Sans" to variableFamily(R.font.dm_sans_variable),
    )
}

fun natterFontFamily(name: String): FontFamily =
    if (name == NATTER_FONT_SYSTEM) FontFamily.Default
    else natterFontFamilies[name] ?: natterFontFamilies.getValue(NATTER_FONT_DEFAULT)

fun natterTypography(fontName: String): Typography {
    val family = natterFontFamily(fontName)
    if (family == FontFamily.Default) return Typography()
    val base = Typography()
    fun TextStyle.withFamily() = copy(fontFamily = family)
    return Typography(
        displayLarge = base.displayLarge.withFamily(),
        displayMedium = base.displayMedium.withFamily(),
        displaySmall = base.displaySmall.withFamily(),
        headlineLarge = base.headlineLarge.withFamily(),
        headlineMedium = base.headlineMedium.withFamily(),
        headlineSmall = base.headlineSmall.withFamily(),
        titleLarge = base.titleLarge.withFamily(),
        titleMedium = base.titleMedium.withFamily(),
        titleSmall = base.titleSmall.withFamily(),
        bodyLarge = base.bodyLarge.withFamily(),
        bodyMedium = base.bodyMedium.withFamily(),
        bodySmall = base.bodySmall.withFamily(),
        labelLarge = base.labelLarge.withFamily(),
        labelMedium = base.labelMedium.withFamily(),
        labelSmall = base.labelSmall.withFamily(),
    )
}
