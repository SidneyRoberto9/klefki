package dev.sid.klefki.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.lucidePaths
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.KlefkiType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w600dp-h1400dp-xxhdpi")
class ThemeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun tokensMatchTheDesign() {
        assertEquals(Color(0xFFA970FF), KlefkiColors.accent)
        assertEquals(Color(0xFF0F1011), KlefkiColors.ground)
        assertEquals(Color(0xFFEE6A5F), KlefkiColors.danger)
        assertEquals(6.dp, KlefkiShapes.control)
        assertEquals(48.dp, KlefkiSpacing.touch)
    }

    @Test
    fun everyIconNameHasLucidePaths() {
        assertEquals(53, IconName.entries.size)
        IconName.entries.forEach { assert(lucidePaths[it.id].orEmpty().isNotEmpty()) { it.id } }
    }

    @Test
    fun rendersColorsAndIconsToPng() {
        val swatches = listOf(
            "ground" to KlefkiColors.ground, "surface" to KlefkiColors.surface,
            "surface-2" to KlefkiColors.surface2, "line" to KlefkiColors.line,
            "line-hover" to KlefkiColors.lineHover, "ink" to KlefkiColors.ink,
            "ink-dim" to KlefkiColors.inkDim, "ink-faint" to KlefkiColors.inkFaint,
            "accent" to KlefkiColors.accent, "accent-soft" to KlefkiColors.accentSoft,
            "accent-hover" to KlefkiColors.accentHover, "on-accent" to KlefkiColors.onAccent,
            "ok" to KlefkiColors.ok, "warn" to KlefkiColors.warn, "danger" to KlefkiColors.danger,
        )
        rule.setContent {
            KlefkiTheme {
                Column(
                    Modifier.background(KlefkiColors.ground).padding(KlefkiSpacing.s5),
                    verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
                ) {
                    BasicText("Klefki 482 913", style = KlefkiType.code.copy(color = KlefkiColors.ink))
                    BasicText("Código copiado", style = KlefkiType.md.copy(color = KlefkiColors.accent))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                    ) {
                        swatches.forEach { (name, color) ->
                            Column(Modifier.width(88.dp), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s1)) {
                                Box(
                                    Modifier.fillMaxWidth().size(KlefkiSpacing.touch)
                                        .background(color, RoundedCornerShape(KlefkiShapes.control))
                                        .border(1.dp, KlefkiColors.line, RoundedCornerShape(KlefkiShapes.control)),
                                )
                                BasicText(name, style = KlefkiType.xs.copy(color = KlefkiColors.inkDim))
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
                    ) {
                        IconName.entries.forEach {
                            Row(Modifier.width(172.dp), horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
                                KIcon(it, tint = KlefkiColors.inkDim)
                                BasicText(it.id, style = KlefkiType.xs.copy(color = KlefkiColors.inkDim))
                            }
                        }
                    }
                }
            }
        }
        rule.onRoot().captureRoboImage(
            "build/outputs/roborazzi/theme.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
    }
}
