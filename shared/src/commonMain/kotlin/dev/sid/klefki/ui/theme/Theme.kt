package dev.sid.klefki.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContentColor = staticCompositionLocalOf { KlefkiColors.ink }

@Composable
fun KlefkiTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalKlefkiTypes provides rememberKlefkiTypes(),
        LocalContentColor provides KlefkiColors.ink,
        content = content,
    )
}
