package com.xern.xrnfit.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.xern.xrnfit.R
import com.xern.xrnfit.data.StepTier

/**
 * Dark first, like the fitness apps it replaces: near-black, raised cards, and one bright colour
 * per thing measured (steps blue, heart red, sleep violet, weight green), the same everywhere.
 */
@Immutable
data class Palette(
    val dark: Boolean,
    val bg: Color,
    val card: Color,
    val card2: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val good: Color,
    val warn: Color,
    val bad: Color,
    val steps: Color,
    val heart: Color,
    val sleep: Color,
    val weight: Color,
    val deep: Color,
    val light: Color,
    val rem: Color,
    val awake: Color,
    /** Active minutes, amber as Mi Fitness draws its moving ring. */
    val active: Color,
    /** Active energy, orange like a flame. */
    val energy: Color,
    val spo2: Color,
    val stress: Color,
    /** A day's steps past the goal, one and a half times it, twice it, and two and a half times it ([StepTier]). */
    val bronze: Color,
    val silver: Color,
    val gold: Color,
    val diamond: Color,
    /** Three times the goal: glossy black ([master]) with a [masterSheen] across it, a [masterRim] round it, white sparks on it. */
    val master: Color,
    val masterSheen: Color,
    val masterRim: Color,
    /** A master figure or tick, readable on the page: white on dark, black on light. */
    val masterInk: Color,
)

private val Dark = Palette(
    dark = true,
    bg = Color(0xFF0E0E10),
    card = Color(0xFF1C1C1F),
    card2 = Color(0xFF29292E),
    line = Color(0xFF34343A),
    text = Color(0xFFF5F5F7),
    muted = Color(0xFFA1A1AA),
    faint = Color(0xFF5E5E68),
    accent = Color(0xFF9775FA),
    good = Color(0xFF3DD68C),
    warn = Color(0xFFFFB020),
    bad = Color(0xFFFF5468),
    steps = Color(0xFF5B9BFF),
    heart = Color(0xFFFF5468),
    sleep = Color(0xFFA48CFF),
    weight = Color(0xFF2BC4A0),
    deep = Color(0xFF6A4BFF),
    light = Color(0xFFA48CFF),
    rem = Color(0xFF4FC3F7),
    awake = Color(0xFFFFB020),
    active = Color(0xFFFFC24D),
    energy = Color(0xFFFF8A3D),
    spo2 = Color(0xFF5EC8FF),
    stress = Color(0xFFF472B6),
    bronze = Color(0xFFD9895A),
    silver = Color(0xFFD5DCE6),
    gold = Color(0xFFF7C843),
    diamond = Color(0xFF7FE9FF),
    master = Color(0xFF040406),
    masterSheen = Color(0xFF5C5C6B),
    masterRim = Color(0xFF9A9AAA),
    masterInk = Color(0xFFFFFFFF),
)

private val Light = Palette(
    dark = false,
    bg = Color(0xFFF3F4F7),
    card = Color(0xFFFFFFFF),
    card2 = Color(0xFFEDEFF3),
    line = Color(0xFFE2E4EA),
    text = Color(0xFF15161A),
    muted = Color(0xFF6B6E78),
    faint = Color(0xFFB4B7BF),
    accent = Color(0xFF7048E8),
    good = Color(0xFF16A34A),
    warn = Color(0xFFE08A00),
    bad = Color(0xFFE5304A),
    steps = Color(0xFF2F6FE4),
    heart = Color(0xFFE5304A),
    sleep = Color(0xFF7056F0),
    weight = Color(0xFF0FA483),
    deep = Color(0xFF4B2FD6),
    light = Color(0xFF9580F5),
    rem = Color(0xFF26A6DA),
    awake = Color(0xFFF08C00),
    active = Color(0xFFC98A00),
    energy = Color(0xFFE5661A),
    spo2 = Color(0xFF1A8FCC),
    stress = Color(0xFFD13F8C),
    bronze = Color(0xFFAD5F2D),
    silver = Color(0xFF7C8796),
    gold = Color(0xFFC08F00),
    diamond = Color(0xFF0597B5),
    master = Color(0xFF050507),
    masterSheen = Color(0xFF6A6A78),
    masterRim = Color(0xFF050507),
    masterInk = Color(0xFF050507),
)

val LocalPalette = staticCompositionLocalOf { Dark }

val colors: Palette
    @Composable
    @ReadOnlyComposable
    get() = LocalPalette.current

/** A tier's name: "Gold", "Diamond", "Master". */
fun tierName(tier: StepTier): String = tier.name.lowercase().replaceFirstChar { it.uppercase() }

/**
 * A day's steps colour: blue short of the goal, then bronze, silver, gold, diamond and master's
 * black. Charts draw a bar or ring in [Palette.master] glossy ([masterBar], [masterArc]); text takes [tierInk].
 */
@Composable
@ReadOnlyComposable
fun tierColor(tier: StepTier): Color = when (tier) {
    StepTier.UNDER -> colors.steps
    StepTier.BRONZE -> colors.bronze
    StepTier.SILVER -> colors.silver
    StepTier.GOLD -> colors.gold
    StepTier.DIAMOND -> colors.diamond
    StepTier.MASTER -> colors.master
}

/** A tier's colour for a figure or a tick: [tierColor], but master's in [Palette.masterInk] so it reads on a dark page. */
@Composable
@ReadOnlyComposable
fun tierInk(tier: StepTier): Color = if (tier == StepTier.MASTER) colors.masterInk else tierColor(tier)

/** The ink for a colour that may be master's black: a figure, tick or line drawn in it. */
@Composable
@ReadOnlyComposable
fun inkOf(color: Color): Color = if (color == colors.master) colors.masterInk else color

/** A stage's colour, by the hub's name for it. */
@Composable
@ReadOnlyComposable
fun stageColor(stage: String): Color = when (stage) {
    "deep" -> colors.deep
    "rem" -> colors.rem
    "awake" -> colors.awake
    else -> colors.light // light, and "asleep" from a source that doesn't say which
}

val MiSans = FontFamily(
    Font(R.font.misans_regular, FontWeight.Normal),
    Font(R.font.misans_medium, FontWeight.Medium),
    Font(R.font.misans_demibold, FontWeight.SemiBold),
    Font(R.font.misans_semibold, FontWeight.Bold),
    Font(R.font.misans_bold, FontWeight.ExtraBold),
)

/** Digits the same width, so a number that changes doesn't shake. */
private const val TABULAR = "tnum"

object Type {
    /** The page's own name, big and light, as the fitness apps head their pages. */
    val title = TextStyle(fontFamily = MiSans, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Normal)
    val heading = TextStyle(fontFamily = MiSans, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
    val cardTitle = TextStyle(fontFamily = MiSans, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val hero = TextStyle(fontFamily = MiSans, fontSize = 48.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR)
    val big = TextStyle(fontFamily = MiSans, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR)
    val value = TextStyle(fontFamily = MiSans, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR)
    val unit = TextStyle(fontFamily = MiSans, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontFamily = MiSans, fontSize = 15.sp, lineHeight = 21.sp)
    val label = TextStyle(fontFamily = MiSans, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
    val small = TextStyle(fontFamily = MiSans, fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = TABULAR)
    val tiny = TextStyle(fontFamily = MiSans, fontSize = 11.sp, lineHeight = 14.sp, fontFeatureSettings = TABULAR)
    val number = TextStyle(fontFamily = MiSans, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
}

private val materialType = Typography().run {
    // Every style, so no Material component falls back to Roboto.
    copy(
        displayLarge = displayLarge.copy(fontFamily = MiSans),
        displayMedium = displayMedium.copy(fontFamily = MiSans),
        displaySmall = displaySmall.copy(fontFamily = MiSans),
        headlineLarge = headlineLarge.copy(fontFamily = MiSans),
        headlineMedium = headlineMedium.copy(fontFamily = MiSans),
        headlineSmall = headlineSmall.copy(fontFamily = MiSans),
        titleLarge = titleLarge.copy(fontFamily = MiSans),
        titleMedium = titleMedium.copy(fontFamily = MiSans),
        titleSmall = titleSmall.copy(fontFamily = MiSans),
        bodyLarge = bodyLarge.copy(fontFamily = MiSans),
        bodyMedium = bodyMedium.copy(fontFamily = MiSans),
        bodySmall = bodySmall.copy(fontFamily = MiSans),
        labelLarge = labelLarge.copy(fontFamily = MiSans),
        labelMedium = labelMedium.copy(fontFamily = MiSans, fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.copy(fontFamily = MiSans),
    )
}

@Composable
fun FitTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) Dark else Light
    val scheme = (if (palette.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = palette.accent,
        onPrimary = Color.White,
        secondaryContainer = palette.card2,
        onSecondaryContainer = palette.text,
        background = palette.bg,
        onBackground = palette.text,
        surface = palette.card,
        onSurface = palette.text,
        surfaceVariant = palette.card2,
        onSurfaceVariant = palette.muted,
        surfaceContainer = palette.card,
        surfaceContainerLow = palette.card,
        surfaceContainerHigh = palette.card,
        surfaceContainerHighest = palette.card2,
        outline = palette.line,
        outlineVariant = palette.line,
        error = palette.bad,
    )
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = materialType, content = content)
    }
}
