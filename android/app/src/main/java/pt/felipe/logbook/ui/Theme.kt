package pt.felipe.logbook.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

// The web logbook's palette (MUI blue brand, grey surfaces), so the app looks
// like the same product.
private val Brand = Color(0xFF0B6BCB)
private val BrandDark = Color(0xFF5BA7F7)

private val Light = lightColorScheme(
    primary = Brand, onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFB), onPrimaryContainer = Color(0xFF02294F),
    secondaryContainer = Color(0xFFDCEBFB), onSecondaryContainer = Color(0xFF02294F),
    secondary = Color(0xFF47536B), background = Color(0xFFFCFCFC), surface = Color.White,
    surfaceVariant = Color(0xFFF0F4F8), outline = Color(0xFFCDD7E1), outlineVariant = Color(0xFFE4EAF1),
    error = Color(0xFFC41C1C),
)
private val Dark = darkColorScheme(
    primary = BrandDark, onPrimary = Color(0xFF02294F),
    primaryContainer = Color(0xFF0A3A6B), onPrimaryContainer = Color(0xFFDCEBFB),
    secondaryContainer = Color(0xFF0A3A6B), onSecondaryContainer = Color(0xFFDCEBFB),
    secondary = Color(0xFF9FA6AD), background = Color(0xFF0B0D0E), surface = Color(0xFF121416),
    surfaceVariant = Color(0xFF1B1F24), outline = Color(0xFF32383E), outlineVariant = Color(0xFF25292D),
    error = Color(0xFFF09898),
)

object ThemeMode {
    val dark = mutableStateOf<Boolean?>(null) // null = follow the system

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
        dark.value = if (p.contains("dark")) p.getBoolean("dark", false) else null
    }

    fun toggle(ctx: Context, current: Boolean) {
        dark.value = !current
        ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean("dark", !current).apply()
    }
}

@Composable
fun LogbookTheme(content: @Composable () -> Unit) {
    val dark = ThemeMode.dark.value ?: isSystemInDarkTheme()
    val base = Typography()
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = base.copy(
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
        ),
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(10.dp), large = RoundedCornerShape(12.dp)),
        content = content,
    )
}
