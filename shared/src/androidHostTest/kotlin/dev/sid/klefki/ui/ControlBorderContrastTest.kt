package dev.sid.klefki.ui

import androidx.compose.ui.graphics.Color
import dev.sid.klefki.ui.theme.KlefkiColors
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertTrue

// A11Y-002: contorno de controle com contraste >= 3:1 (WCAG 1.4.11) sobre todo fundo onde ele aparece. O app é só escuro.
class ControlBorderContrastTest {
    private fun lum(c: Color): Double {
        fun ch(v: Float): Double = v.toDouble().let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun controlBorderReaches3To1OnEveryBackground() {
        for ((name, bg) in listOf("ground" to KlefkiColors.ground, "surface" to KlefkiColors.surface, "surface2" to KlefkiColors.surface2)) {
            val r = ratio(KlefkiColors.controlBorder, bg)
            assertTrue(r >= 3.0, "controlBorder sobre $name: $r")
        }
    }
}
