package dev.sid.klefki.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.launch

// Sincronia do relógio (frame 6.6, coluna 2): quanto o relógio do aparelho difere da hora de rede do Android, por que isso
// importa, e os dois caminhos: abrir os ajustes de data e hora, ou ler a hora de rede de novo. Sem leitura (a hora de
// rede sumiu) não há o que mostrar e a tela volta aos Ajustes.
@Composable
fun ClockSyncScreen(app: AppState) {
    val state = app.settings
    val reading by state.clockReading.collectAsState()
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(reading == null) {
        if (reading == null && app.route.value == Route.ClockSync) app.pop()
    }
    val current = reading ?: return
    val row = clockRow(current.offset)

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar("Sincronia do relógio", onBack = { app.pop() }, scrolled = scroll.value > 0)
        Column(
            Modifier.weight(1f).verticalScroll(scroll).padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2),
            verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
        ) {
            val shape = RoundedCornerShape(KlefkiShapes.card)
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(KlefkiColors.surface, shape)
                    .border(1.dp, KlefkiColors.line, shape)
                    .padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s1),
            ) {
                Column(Modifier.padding(top = 20.dp, bottom = KlefkiSpacing.s4), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s1)) {
                    BasicText(
                        row.value,
                        style = KlefkiType.xl.copy(color = if (row.warn) KlefkiColors.warn else KlefkiColors.ok, fontWeight = FontWeight.SemiBold),
                    )
                    BasicText(row.caption, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
                }
                Divider()
                Fact("Hora do aparelho", state.clockTime(current.deviceEpochSeconds))
                Divider()
                Fact("Hora da rede", state.clockTime(current.deviceEpochSeconds + current.offset))
                Divider()
                Fact("Fonte", "hora de rede do Android")
            }
            Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
                Paragraph("O TOTP depende da hora. Com mais de 30 s de diferença, o serviço recusa o código, mesmo digitado certo.")
                Paragraph("Ative “Data e hora automáticas” no Android e volte aqui.")
                BasicText("Compara com a hora de rede do Android. É uma dica, não segurança.", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
            }
        }
        Column(
            Modifier.navigationBarsPadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4),
            verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
        ) {
            Button("Abrir ajustes de data e hora", state::openDateSettings, width = ButtonWidth.Full, icon = IconName.Clock)
            Button(
                "Verificar de novo",
                {
                    checking = true
                    scope.launch {
                        state.refreshClock()
                        checking = false
                    }
                },
                tone = ButtonTone.Ghost,
                width = ButtonWidth.Full,
                state = if (checking) ButtonState.Loading else ButtonState.Rest,
                icon = IconName.Refresh,
            )
        }
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(KlefkiColors.line))

@Composable
private fun Fact(label: String, value: String) = Row(
    Modifier.fillMaxWidth().padding(vertical = KlefkiSpacing.s3),
    horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
    verticalAlignment = Alignment.Top,
) {
    BasicText(label, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
    BasicText(value, Modifier.weight(1f), style = KlefkiType.sm.copy(color = KlefkiColors.ink, textAlign = TextAlign.End))
}

@Composable
private fun Paragraph(text: String) = BasicText(text, style = KlefkiType.md.copy(color = KlefkiColors.inkDim))
