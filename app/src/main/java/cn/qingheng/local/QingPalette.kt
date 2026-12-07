package cn.qingheng.local

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size

// Oura roles from DESIGN.md. Explicit surface roles prevent default Material tints.
private val Ink = Color(0xff1c1b1a)
private val Stone = Color(0xff4a4741)
private val Paper = Color(0xfff7f1e8)
private val Hairline = Color(0xffe1dcd3)
private val ActionBlue = Color(0xff2a72de)
private val Forest = Color(0xff224228)
private val Sage = Color(0xffced4b8)
private val Gold = Color(0xffddbe78)
private val Clay = Color(0xff6b443d)
private val SoftBlack = Color(0xff19191c)
private val Mute = Color(0xffa8a5a0)
private val White = Color.White
internal val DeletionWarning = Color(0xffe33a22)

internal val QingLight = lightColorScheme(
    primary = Forest, onPrimary = White, primaryContainer = Sage, onPrimaryContainer = Forest,
    inversePrimary = Sage, secondary = Stone, onSecondary = White,
    secondaryContainer = Sage, onSecondaryContainer = Forest,
    tertiary = Clay, onTertiary = White, tertiaryContainer = Gold, onTertiaryContainer = Ink,
    background = Paper, onBackground = Ink, surface = White, onSurface = Ink,
    surfaceVariant = Paper, onSurfaceVariant = Stone, surfaceTint = Color.Transparent,
    inverseSurface = SoftBlack, inverseOnSurface = White, outline = Stone, outlineVariant = Hairline,
    surfaceDim = Hairline, surfaceBright = White, surfaceContainerLowest = White,
    surfaceContainerLow = White, surfaceContainer = Paper, surfaceContainerHigh = Paper,
    surfaceContainerHighest = Hairline, error = Clay, onError = White,
    errorContainer = Paper, onErrorContainer = Clay,
)
internal val QingDark = darkColorScheme(
    primary = Sage, onPrimary = SoftBlack, primaryContainer = Sage, onPrimaryContainer = Forest,
    inversePrimary = Forest, secondary = Mute, onSecondary = SoftBlack,
    secondaryContainer = Sage, onSecondaryContainer = Forest,
    tertiary = Gold, onTertiary = Ink, tertiaryContainer = Gold, onTertiaryContainer = Ink,
    background = Color.Black, onBackground = White, surface = SoftBlack, onSurface = White,
    surfaceVariant = SoftBlack, onSurfaceVariant = Mute, surfaceTint = Color.Transparent,
    inverseSurface = Paper, inverseOnSurface = Ink, outline = Mute, outlineVariant = Stone,
    surfaceDim = Color.Black, surfaceBright = SoftBlack, surfaceContainerLowest = Color.Black,
    surfaceContainerLow = SoftBlack, surfaceContainer = SoftBlack, surfaceContainerHigh = SoftBlack,
    surfaceContainerHighest = SoftBlack, error = White, onError = SoftBlack,
    errorContainer = SoftBlack, onErrorContainer = White,
)

@Composable internal fun QingAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled,
        colors = ButtonDefaults.buttonColors(containerColor = ActionBlue, contentColor = White)) { content() }
}

@Composable internal fun QingFilter(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(selected, onClick, label, modifier.heightIn(min = 48.dp), leadingIcon = if (selected) {{
        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize))
    }} else null, colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = Sage, selectedLabelColor = Forest, selectedLeadingIconColor = Forest,
    ))
}

@Composable internal fun chartColors(): List<Color> = if (isSystemInDarkTheme()) listOf(Sage, Gold, Mute) else listOf(Forest, Clay, Stone)
@Composable internal fun chartSelectionColor(): Color = if (isSystemInDarkTheme()) Gold else Forest
