package com.silverccd.camera.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val SilverCcdDarkColorScheme = darkColorScheme(
    primary = PrimaryCyberCobalt,
    onPrimary = Color(0xFF061B3B),
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = OnPrimaryContainer,
    secondary = SecondaryIceCyan,
    onSecondary = Color(0xFF04262B),
    secondaryContainer = SecondaryContainerDark,
    onSecondaryContainer = OnSecondaryContainer,
    tertiary = TertiaryXenonAmber,
    onTertiary = Color(0xFF2B1700),
    tertiaryContainer = TertiaryContainerDark,
    onTertiaryContainer = OnTertiaryContainer,
    background = SurfaceVoid,
    onBackground = OnSurfacePrimary,
    surface = SurfaceContainerLow,
    onSurface = OnSurfacePrimary,
    surfaceVariant = SurfaceContainer,
    onSurfaceVariant = OnSurfaceSecondary,
    surfaceContainerLowest = SurfaceContainerLowest,
    surfaceContainerLow = SurfaceContainerLow,
    surfaceContainer = SurfaceContainer,
    surfaceContainerHigh = SurfaceContainerHigh,
    surfaceContainerHighest = SurfaceContainerHighest,
    outline = OutlineSubtle,
    error = StatusWarningRed,
    onError = Color(0xFF2B0606)
)

@Composable
fun SilverCcdTheme(
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context)
    } else {
        SilverCcdDarkColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SilverCcdTypography,
        content = content
    )
}
