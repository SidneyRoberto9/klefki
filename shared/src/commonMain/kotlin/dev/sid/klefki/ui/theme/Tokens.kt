package dev.sid.klefki.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object KlefkiColors {
    val ground = Color(0xFF0F1011)
    val surface = Color(0xFF16171A)
    val surface2 = Color(0xFF1F2125)
    val line = Color(0xFF2B2E33)
    val lineHover = Color(0xFF41454C)
    // Contorno de controle (campo, chave desligada, caixa, rádio, segmentos): >= 3:1 sobre ground, surface e surface2 (WCAG 1.4.11).
    val controlBorder = Color(0xFF6F747B)
    val ink = Color(0xFFE8E9EB)
    val inkDim = Color(0xFFA2A6AD)
    val inkFaint = Color(0xFF8A8F97)
    val accent = Color(0xFFA970FF)
    val accentSoft = Color(0xFF2A2142)
    val accentHover = Color(0xFFBC8FFF)
    val onAccent = Color(0xFF0F1011)
    val ok = Color(0xFF5FC98A)
    val warn = Color(0xFFE6D05C)
    val danger = Color(0xFFEE6A5F)
    val scrim = Color(0xBF0A0A0C)
    val camera = Color(0xFF000000)
}

object KlefkiShapes {
    val control = 6.dp
    val card = 12.dp
    val track = 3.dp
}

object KlefkiSpacing {
    val s1 = 4.dp
    val s2 = 8.dp
    val s3 = 12.dp
    val s4 = 16.dp
    val s5 = 24.dp
    val s6 = 32.dp
    val touch = 48.dp
}
