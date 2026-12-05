package io.github.klark231.mhrport

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// Kamura's lacquer red and lantern gold (the MHGU Quest Editor's family, warmer)
private val Light = lightColorScheme(
    primary = Color(0xFF9A3B1F), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD0), onPrimaryContainer = Color(0xFF3B0A00),
    secondary = Color(0xFF77574D), secondaryContainer = Color(0xFFFFDBD0),
    tertiary = Color(0xFF6E5D16), tertiaryContainer = Color(0xFFF9E28E),
    background = Color(0xFFFFF8F4), surface = Color(0xFFFFF8F4),
    surfaceContainerLow = Color(0xFFFFF0EA), surfaceContainer = Color(0xFFFCEAE3),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFFFB59D), onPrimary = Color(0xFF5E1601),
    primaryContainer = Color(0xFF7C2A0F), onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = Color(0xFFE7BDB0), secondaryContainer = Color(0xFF5D4037),
    tertiary = Color(0xFFDCC674), tertiaryContainer = Color(0xFF544600),
    background = Color(0xFF1C110E), surface = Color(0xFF1C110E),
    surfaceContainerLow = Color(0xFF251915), surfaceContainer = Color(0xFF2A1D19),
)

@Composable
fun PortTheme(mode: Int, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = when (mode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val ctx = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
