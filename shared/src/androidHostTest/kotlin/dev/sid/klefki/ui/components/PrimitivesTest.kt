package dev.sid.klefki.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.ui.captureScreen
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import dev.sid.klefki.ui.theme.NoIndication
import kotlin.test.assertEquals
import kotlin.test.assertSame

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1400dp-h2800dp-xhdpi")
class PrimitivesTest {
    @Test
    fun disabledButtonDoesNotCallOnClick() = runComposeUiTest {
        var clicks = 0
        setContent {
            KlefkiTheme {
                Column {
                    Button("Salvar", onClick = { clicks++ }, state = ButtonState.Disabled)
                    Button("Importar", onClick = { clicks += 10 })
                }
            }
        }
        onNodeWithText("Salvar").assertIsNotEnabled().performClick()
        assertEquals(0, clicks)
        onNodeWithText("Importar").performClick()
        assertEquals(10, clicks)
    }

    @Test
    fun loadingButtonDoesNotCallOnClickAndKeepsItsLabel() = runComposeUiTest {
        var clicks = 0
        setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                KlefkiTheme { Button("Exportando", onClick = { clicks++ }, state = ButtonState.Loading) }
            }
        }
        onNodeWithText("Exportando").assertIsDisplayed().performClick()
        assertEquals(0, clicks)
    }

    @Test
    fun errorTextFieldShowsItsHelper() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                KlefkiTheme {
                    TextField(
                        value = "JBSWY3DPEH1K8PXP",
                        onValueChange = {},
                        label = "Segredo",
                        state = TextFieldState.Error,
                        helper = "Use só letras A–Z e números 2–7.",
                    )
                }
            }
        }
        onNodeWithText("Use só letras A–Z e números 2–7.").assertIsDisplayed()
    }

    @Test
    fun restTextFieldWithoutHelperShowsNoHelperLine() = runComposeUiTest {
        setContent { KlefkiTheme { TextField(value = "x", onValueChange = {}, label = "Conta") } }
        onNodeWithText("Conta").assertIsDisplayed()
        onNodeWithTag("text-field-helper").assertDoesNotExist()
    }

    @Test
    fun serviceIconFallsBackToTheUppercaseInitial() = runComposeUiTest {
        setContent { KlefkiTheme { ServiceIcon("Zzz Corp") } }
        onNodeWithText("Z").assertIsDisplayed()
        onNodeWithTag("service-logo").assertDoesNotExist()
    }

    @Test
    fun serviceIconMatchesTheLogoCaseInsensitively() = runComposeUiTest {
        setContent { KlefkiTheme { ServiceIcon("github") } }
        onNodeWithTag("service-logo").assertIsDisplayed()
        onNodeWithText("G").assertDoesNotExist()
    }

    @Test
    fun themeProvidesANoOpIndication() = runComposeUiTest {
        var provided: Any? = null
        setContent { KlefkiTheme { provided = LocalIndication.current } }
        assertSame(NoIndication, provided)
    }

    @Test
    fun disabledSwitchAndCheckboxReportOffAndDisabled() = runComposeUiTest {
        setContent {
            KlefkiTheme {
                Column {
                    Switch(checked = true, onCheckedChange = null, enabled = false)
                    Checkbox(checked = true, onCheckedChange = null, enabled = false)
                    Switch(checked = true, onCheckedChange = {}, enabled = false)
                }
            }
        }
        val toggles = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
        toggles.assertCountEquals(3)
        toggles.assertAll(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        toggles.assertAll(isNotEnabled())
    }

    @Test
    fun secretTextFieldNeverTakesANewline() = runComposeUiTest {
        var value = ""
        setContent {
            KlefkiTheme { TextField(value, { value = it }, "Segredo", variant = TextFieldVariant.Secret) }
        }
        onNode(hasSetTextAction()).assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        onNode(hasSetTextAction()).performTextInput("JBSW\nY3DP")
        assertEquals("JBSWY3DP", value)
    }

    @Test
    fun rendersEveryPrimitiveToPng() {
        captureScreen("primitives") {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                KlefkiTheme { PrimitivesSheet() }
            }
        }
    }
}

@Composable
private fun Cap(text: String) = BasicText(
    text,
    Modifier.padding(top = KlefkiSpacing.s2),
    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
)

@Composable
private fun Sec(title: String, note: String? = null, content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(bottom = 48.dp),
    verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
) {
    BasicText(title, style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold))
    if (note != null) {
        BasicText(note, Modifier.padding(bottom = KlefkiSpacing.s2), style = KlefkiType.xs.copy(color = KlefkiColors.inkFaint))
    }
    content()
}

@Composable
private fun Card(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(KlefkiShapes.card))
        .background(KlefkiColors.ground)
        .border(1.dp, KlefkiColors.line, RoundedCornerShape(KlefkiShapes.card)),
) { content() }

@Composable
private fun PrimitivesSheet() {
    Row(
        Modifier.width(1400.dp).background(KlefkiColors.ground).padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        Column(Modifier.weight(1f)) { ColumnOne() }
        Column(Modifier.weight(1f)) { ColumnTwo() }
        Column(Modifier.weight(1f)) { ColumnThree() }
    }
}

@Composable
private fun ColumnOne() {
    Sec("TextField", "rótulo em cima · caixa 52px · slot action à direita") {
        Card {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
                Cap("default · sem dica, a linha não aparece")
                TextField("sidneyroberto9", {}, "Conta")
                Cap("focus · vazio com placeholder")
                TextField("", {}, "Serviço", state = TextFieldState.Focus, placeholder = "ex.: GitHub", helper = "Aparece em negrito na lista")
                Cap("secret · Base32 em grupos de 4 + mostrar")
                TextField(
                    "JBSWY3DPEHPK3PXP4KQM7RTA", {}, "Segredo",
                    variant = TextFieldVariant.Secret, helper = "Fica só neste aparelho, cifrado",
                    action = { IconButton(IconName.EyeOff, "Ocultar segredo", {}) },
                )
                Cap("password · pontos, uma linha, mostrar")
                TextField(
                    "senha-do-backup", {}, "Senha do backup",
                    variant = TextFieldVariant.Password, helper = "Não há como recuperar a senha",
                    action = { IconButton(IconName.Eye, "Mostrar senha", {}) },
                )
                Cap("error · tremida de 300 ms, uma vez")
                TextField(
                    "JBSWY3DPEH1K8PXP", {}, "Segredo",
                    state = TextFieldState.Error, variant = TextFieldVariant.Secret, helper = "Use só letras A–Z e números 2–7.",
                    action = { IconButton(IconName.Paste, "Colar", {}) },
                )
                Cap("disabled")
                TextField("TOTP · 30 s · SHA-1", {}, "Tipo", state = TextFieldState.Disabled, helper = "Vem do QR, não muda depois")
                Cap("copied · accent-soft + borda accent por 1,2 s, depois volta a default")
                TextField("JBSWY3DPEHPK3PXP", {}, "Segredo (Base32)", state = TextFieldState.Copied, variant = TextFieldVariant.Secret, readOnly = true)
            }
        }
    }
}

@Composable
private fun ColumnTwo() {
    Sec("SectionLabel + ListItem", "56px (uma linha) ou 72px (duas) · trailing de 48px") {
        Card {
            SectionLabel("segurança")
            ListItem("Desbloquear com digital", supporting = "Pede a digital ao abrir o app", onClick = {}, icon = { KIcon(IconName.Fingerprint) }, trailing = { Switch(true, null) })
            ListItem("Ocultar códigos", supporting = "Mostra ••• ••• até tocar na linha", onClick = {}, icon = { KIcon(IconName.EyeOff) }, trailing = { Switch(false, null) })
            ListItem(
                "Bloquear ao sair", supporting = "Cadastre uma digital no Android para usar", onClick = {}, state = ListItemState.Disabled,
                icon = { KIcon(IconName.Lock) }, trailing = { Switch(false, null, enabled = false) },
            )
            ListItem("Bloquear após", onClick = {}, icon = { KIcon(IconName.Clock) }, trailing = { ListItemValue("30 s") })
            SectionLabel("backup")
            ListItem("Exportar backup", supporting = "Arquivo cifrado com senha, 12 contas", onClick = {}, icon = { KIcon(IconName.Download) }, trailing = { KIcon(IconName.ChevronRight) })
            ListItem("Excluir conta", onClick = {}, tone = ListItemTone.Danger, icon = { KIcon(IconName.Trash) })
            Box(Modifier.height(8.dp))
        }
        Box(Modifier.height(16.dp))
        Card {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp)) { Cap("emphasis=strong · cabeçalho da folha, título em 600") }
            ListItem("GitHub", supporting = "sidneyroberto9", emphasis = ListItemEmphasis.Strong, icon = { ServiceIcon("GitHub") })
            Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(KlefkiColors.line))
            ListItem("Copiar código", onClick = {}, icon = { KIcon(IconName.Copy) })
            Box(Modifier.height(8.dp))
        }
    }
    Sec("Checkbox · Radio", "caixa 56x48 para o trailing de uma ListItem") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(true, null); Checkbox(false, null); Checkbox(false, null, enabled = false)
            Radio(true, null); Radio(false, null)
        }
    }
    Sec("SegmentedChoice", "uma entre 2 ou 3 · segmento de 48px") {
        SegmentedChoice("Dígitos", listOf("6", "8"), 0, {})
        SegmentedChoice("Algoritmo", listOf("SHA-1", "SHA-256", "SHA-512"), 1, {})
    }
    Sec("ProgressBar", "4px · accent / ok / neutral / danger · indeterminada") {
        ProgressBar(0.6f)
        ProgressBar(1f, tone = ProgressTone.Ok)
        ProgressBar(0.66f, tone = ProgressTone.Neutral)
        ProgressBar(0.3f, tone = ProgressTone.Danger)
        ProgressBar(null)
    }
    Sec("EmptyState", "desenho do produto · título · frase · ação") {
        Card {
            EmptyState(
                "Nenhuma conta ainda",
                "Ative a verificação em duas etapas no serviço e leia o QR que ele mostra.",
                action = { Button("Adicionar conta", {}, icon = IconName.Plus) },
            )
        }
    }
}

@Composable
private fun ColumnThree() {
    Sec("Banner", "aviso que fica, preso à tela · borda na cor do tom") {
        Cap("warn · relógio fora de sincronia")
        Banner("Relógio do aparelho 47 s adiantado. Códigos podem falhar.", actionLabel = "Ajustar", onAction = {})
        Cap("danger")
        Banner("Não foi possível abrir o backup. A senha não confere.", tone = BannerTone.Danger, actionLabel = "Tentar", onAction = {})
        Cap("ok · sem ação")
        Banner("Backup feito hoje às 09:12.", tone = BannerTone.Ok)
        Cap("dismissible · x de 48px dispensa")
        Banner("Faça um backup: sem ele, perder o aparelho perde as contas.", tone = BannerTone.Info, onDismiss = {})
        Cap("info · sem ação")
        Banner("Contas HOTP só mudam quando você pede o próximo código.", tone = BannerTone.Info)
    }
    Sec("Button", "48px · primary só uma por tela") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
            Button("Salvar", {})
            Button("Importar", {}, tone = ButtonTone.Secondary)
            Button("Cancelar", {}, tone = ButtonTone.Ghost)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
            Button("Excluir", {}, tone = ButtonTone.Danger)
            Button("Salvar", {}, state = ButtonState.Disabled)
            Button("Salvar", {}, state = ButtonState.Loading)
        }
        Cap("com ícone · width=full")
        Button("Adicionar conta", {}, width = ButtonWidth.Full, icon = IconName.Plus)
        Button("Exportar backup", {}, tone = ButtonTone.Secondary, width = ButtonWidth.Full, icon = IconName.Download)
    }
    Sec("IconButton · Switch · ServiceIcon", "alvo 48px · tecla acesa = accent-soft + borda accent") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(IconName.MoreVertical, "Mais opções", {})
            IconButton(IconName.CameraOff, "Câmera indisponível", {}, tone = IconButtonTone.Filled)
            IconButton(IconName.Eye, "Mostrar códigos", {}, state = IconButtonState.Selected)
            IconButton(IconName.Trash, "Excluir", {}, state = IconButtonState.Disabled)
            IconButton(IconName.Paste, "Colar", {}, tone = IconButtonTone.Filled, state = IconButtonState.Disabled)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(true, null); Switch(false, null); Switch(false, null, enabled = false)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
            ServiceIcon("GitHub"); ServiceIcon("Cloudflare"); ServiceIcon("AWS"); ServiceIcon("Bitwarden")
            ServiceIcon("Discord"); ServiceIcon("DigitalOcean"); ServiceIcon("Proton"); ServiceIcon("Google")
            ServiceIcon("Sirius"); ServiceIcon("Mailbox")
        }
    }
    Sec("AppMark · BrandMark", "marca do app · 64px · o desenho vai no slot icon") {
        Row(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4), verticalAlignment = Alignment.CenterVertically) {
            AppMark()
            AppMark(tone = AppMarkTone.Dim, icon = { KIcon(IconName.CameraOff) })
            BrandMark(BrandMarkSize.Regular)
            BrandMark(BrandMarkSize.Small)
        }
    }
    Sec("SearchField") {
        Cap("vazio")
        SearchField("", {})
        Cap("focus · com busca e limpar")
        SearchField("cloud", {}, state = SearchFieldState.Focus)
    }
}
