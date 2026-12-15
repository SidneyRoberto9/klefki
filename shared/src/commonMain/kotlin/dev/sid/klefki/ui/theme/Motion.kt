package dev.sid.klefki.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

// "Remover animações" do Android: o shell fornece true e todo componente troca de estado sem animar.
val LocalReduceMotion = staticCompositionLocalOf { false }
