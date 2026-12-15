package dev.sid.klefki.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.sid.klefki.resources.JetBrainsMono_Regular
import dev.sid.klefki.resources.JetBrainsMono_SemiBold
import dev.sid.klefki.resources.Res
import org.jetbrains.compose.resources.Font

@Immutable
class KlefkiTypes(private val family: FontFamily) {
    private fun style(size: TextUnit, weight: FontWeight, leading: Float, tracking: TextUnit = 0.sp) = TextStyle(
        fontFamily = family,
        fontSize = size,
        fontWeight = weight,
        lineHeight = size * leading,
        letterSpacing = tracking,
    )

    val xs = style(12.sp, FontWeight.Normal, BODY)
    val sm = style(13.sp, FontWeight.Normal, BODY)
    val md = style(15.sp, FontWeight.Normal, BODY)
    val lg = style(20.sp, FontWeight.SemiBold, TIGHT)
    val xl = style(28.sp, FontWeight.SemiBold, TIGHT)
    val code = style(32.sp, FontWeight.SemiBold, TIGHT, 0.04.em)
    val codeLong = style(28.sp, FontWeight.SemiBold, TIGHT, 0.04.em)

    private companion object {
        const val TIGHT = 1.15f
        const val BODY = 1.4f
    }
}

internal val LocalKlefkiTypes = staticCompositionLocalOf<KlefkiTypes> {
    error("KlefkiTheme ausente")
}

@Composable
internal fun rememberKlefkiTypes(): KlefkiTypes {
    val family = FontFamily(
        Font(Res.font.JetBrainsMono_Regular, FontWeight.Normal),
        Font(Res.font.JetBrainsMono_SemiBold, FontWeight.SemiBold),
    )
    return remember(family) { KlefkiTypes(family) }
}

object KlefkiType {
    val xs: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.xs
    val sm: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.sm
    val md: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.md
    val lg: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.lg
    val xl: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.xl
    val code: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.code
    val codeLong: TextStyle @Composable @ReadOnlyComposable get() = LocalKlefkiTypes.current.codeLong
}
