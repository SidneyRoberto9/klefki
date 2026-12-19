package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.totp.HashAlgorithm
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun account(
    issuer: String,
    label: String,
    nickname: String? = null,
    digits: Int = 6,
    period: Int = 30,
) = Account(
    id = "$issuer-$label",
    issuer = issuer,
    label = label,
    nickname = nickname,
    secretBase32 = "JBSWY3DPEHPK3PXP",
    algorithm = HashAlgorithm.SHA1,
    digits = digits,
    periodSeconds = period,
    createdAt = 0L,
)

// Textos que o TalkBack alcança: o mapa de nós "não cobertos" que o delegate de acessibilidade do Compose usa
// (nó sob uma barreira de interação, como o véu, fica de fora). API interna, por reflexão.
private fun uncoveredTexts(owner: SemanticsOwner, rootId: Int): Set<String> {
    val method = Class.forName("androidx.compose.ui.semantics.SemanticsOwnerKt").methods
        .first { it.name == "getAllUncoveredSemanticsNodesToIntObjectMap" }
    val map = method.invoke(null, owner, rootId, { _: SemanticsNode -> false }) as androidx.collection.IntObjectMap<Any?>
    val texts = mutableSetOf<String>()
    map.forEachValue { adjusted ->
        val node = adjusted!!.javaClass.getMethod("getSemanticsNode").invoke(adjusted) as SemanticsNode
        if (SemanticsProperties.Text in node.config) node.config[SemanticsProperties.Text].forEach { texts += it.text }
    }
    return texts
}

private fun still(content: @Composable () -> Unit): @Composable () -> Unit = {
    CompositionLocalProvider(LocalReduceMotion provides true) { KlefkiTheme(content) }
}

@OptIn(ExperimentalTestApi::class)
private fun timerShowsWarn(secondsLeft: Int): Boolean {
    var warn = false
    runComposeUiTest {
        setContent(
            still {
                Box(Modifier.width(240.dp).background(KlefkiColors.ground)) {
                    PeriodTimer(secondsLeft, 30, Modifier.testTag("timer"))
                }
            },
        )
        val pixels = onNodeWithTag("timer").captureToImage().toPixelMap()
        val target = KlefkiColors.warn.toArgb()
        warn = (0 until pixels.height).any { y -> (0 until pixels.width).any { x -> pixels[x, y].toArgb() == target } }
    }
    return warn
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1400dp-h2800dp-xhdpi")
class PatternsTest {
    @Test
    fun sixDigitCodeIsGroupedThreeAndThreeAndSpokenDigitByDigit() = runComposeUiTest {
        setContent(still { CodeDigits("482913") })
        onNodeWithText("482 913").assertContentDescriptionEquals("4 8 2 9 1 3")
    }

    @Test
    fun eightDigitCodeIsGroupedFourAndFour() = runComposeUiTest {
        setContent(still { CodeDigits("48291301", long = true) })
        onNodeWithText("4829 1301").assertContentDescriptionEquals("4 8 2 9 1 3 0 1")
    }

    @Test
    fun sevenNineAndTenDigitCodesAreGroupedEvenly() = runComposeUiTest {
        setContent(still { Column { CodeDigits("4829130"); CodeDigits("482913017"); CodeDigits("4829130175") } })
        onNodeWithText("4829 130").assertExists()
        onNodeWithText("482 913 017").assertExists()
        onNodeWithText("48291 30175").assertExists()
    }

    @Test
    fun hiddenCodeShowsBulletsAndNeverSpeaksTheDigits() = runComposeUiTest {
        setContent(still { CodeDigits("482913", state = CodeState.Hidden) })
        onNodeWithText("••• •••").assertContentDescriptionEquals("Código oculto. Toque para mostrar.")
    }

    @Test
    fun timerTurnsWarnAtFiveSecondsAndNotAtSix() {
        assertTrue(timerShowsWarn(5))
        assertFalse(timerShowsWarn(6))
    }

    @Test
    fun timerBarStepsOncePerSecondWithoutIntermediateValues() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalReduceMotion provides false) {
                KlefkiTheme { Box(Modifier.width(240.dp).background(KlefkiColors.ground)) { PeriodTimer(15, 30, Modifier.testTag("timer")) } }
            }
        }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(500)
        val pixels = onNodeWithTag("timer").captureToImage().toPixelMap()
        val y = pixels.height / 2
        val fill = (0 until pixels.width).count { pixels[it, y].toArgb() == KlefkiColors.inkDim.toArgb() }
        val track = (0 until pixels.width).count { pixels[it, y].toArgb() == KlefkiColors.surface2.toArgb() }
        // 15 de 30 s: metade do trilho, sem deslizar para 14/30 no meio do segundo.
        assertEquals(0.5f, fill.toFloat() / (fill + track), 0.005f)
    }

    @Test
    fun timerShowsTheSecondsLeft() = runComposeUiTest {
        setContent(still { PeriodTimer(18, 30) })
        onNodeWithText("18 s").assertExists()
    }

    @Test
    fun tapOnTheRowCopiesAndLongPressOpensTheMenu() = runComposeUiTest {
        var copies = 0
        var menus = 0
        setContent(
            still {
                AccountRow(
                    account = account("GitHub", "sidneyroberto9"),
                    code = "482913",
                    secondsLeft = { 18 },
                    copied = false,
                    inSingleServiceGroup = false,
                    onCopy = { copies++ },
                    onMenu = { menus++ },
                )
            },
        )
        onNodeWithTag("account-row").assertHeightIsEqualTo(88.dp).performClick()
        assertEquals(1, copies)
        assertEquals(0, menus)
        onNodeWithTag("account-row").performTouchInput { longClick() }
        assertEquals(1, menus)
        assertEquals(1, copies)
    }

    @Test
    fun rowTextsFollowNicknameAndSingleServiceGroupRules() {
        val plain = account("Google", "sidney@gmail.com")
        val named = account("Google", "sidney@gmail.com", nickname = "Pessoal")
        assertEquals("Google" to "sidney@gmail.com", accountRowTexts(plain, inSingleServiceGroup = false))
        assertEquals("Google" to "Pessoal · sidney@gmail.com", accountRowTexts(named, inSingleServiceGroup = false))
        assertEquals("Pessoal" to "sidney@gmail.com", accountRowTexts(named, inSingleServiceGroup = true))
        assertEquals("sidney" to "@gmail.com", accountRowTexts(plain, inSingleServiceGroup = true))
        assertEquals("root" to null, accountRowTexts(account("AWS", "root"), inSingleServiceGroup = true))
    }

    @Test
    fun rowTextsNameAnAccountWithoutIssuerLikeParsedAccountDoes() {
        val unnamed = account("", "")
        val labelOnly = account("", "sidney@gmail.com", nickname = "Pessoal")
        assertEquals("Conta sem nome" to null, accountRowTexts(unnamed, inSingleServiceGroup = false))
        assertEquals("Conta sem nome" to null, accountRowTexts(unnamed, inSingleServiceGroup = true))
        assertEquals("sidney@gmail.com" to "Pessoal", accountRowTexts(labelOnly, inSingleServiceGroup = false))
    }

    @Test
    fun wholeGroupHeaderRowToggles() = runComposeUiTest {
        var toggles = 0
        var menus = 0
        setContent(
            still {
                GroupHeader(
                    group = Group("g1", "Google", expanded = false),
                    count = 5,
                    singleIssuer = "Google",
                    onToggle = { toggles++ },
                    onMenu = { menus++ },
                )
            },
        )
        onNodeWithText("5 contas").assertExists()
        onNodeWithTag("group-header").assertHeightIsEqualTo(56.dp)
        onNodeWithTag("group-header").performTouchInput { click(Offset(4f, height / 2f)) }
        onNodeWithTag("group-header").performTouchInput { click(Offset(width - 4f, height / 2f)) }
        assertEquals(2, toggles)
        onNodeWithTag("group-header").performTouchInput { longClick() }
        assertEquals(1, menus)
        assertEquals(2, toggles)
    }

    @Test
    fun dialogShowsItsContentAndTheScrimDismisses() = runComposeUiTest {
        var dismissed = 0
        setContent(
            still {
                Box(Modifier.size(390.dp, 600.dp)) {
                    Dialog("Excluir GitHub?", onDismiss = { dismissed++ }, actions = { Button("Excluir", {}) }) {
                        BasicText("O código deixa de ser gerado.")
                    }
                }
            },
        )
        onNodeWithText("Excluir GitHub?").assertExists()
        onNodeWithText("O código deixa de ser gerado.").assertExists()
        onNodeWithTag("scrim").performTouchInput { click(Offset(8f, 8f)) }
        assertEquals(1, dismissed)
    }

    @Test
    fun snackbarActionCallsBack() = runComposeUiTest {
        var undone = 0
        setContent(still { Snackbar("Conta excluída", actionLabel = "Desfazer", onAction = { undone++ }) })
        onNodeWithText("Conta excluída").assertExists()
        onNodeWithText("Desfazer").performClick()
        assertEquals(1, undone)
    }

    @Test
    fun backDismissesDialogAndSheet() = runComposeUiTest {
        var dialog = 0
        var sheet = 0
        var show by mutableStateOf("dialog")
        var owner: OnBackPressedDispatcherOwner? = null
        setContent(
            still {
                owner = LocalOnBackPressedDispatcherOwner.current
                Box(Modifier.size(390.dp, 600.dp)) {
                    if (show == "dialog") {
                        Dialog("Excluir GitHub?", onDismiss = { dialog++ }, actions = {}) { BasicText("corpo") }
                    } else {
                        BottomSheet("Adicionar conta", onDismiss = { sheet++ }) { BasicText("item") }
                    }
                }
            },
        )
        runOnUiThread { owner!!.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, dialog)
        show = "sheet"
        waitForIdle()
        runOnUiThread { owner!!.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, sheet)
        assertEquals(1, dialog)
    }

    @Test
    fun overlaysNameTheirPaneAndGroupTheirContent() = runComposeUiTest {
        setContent(
            still {
                Column {
                    Box(Modifier.size(390.dp, 300.dp)) { Dialog("Excluir GitHub?", onDismiss = {}, actions = {}) { BasicText("corpo") } }
                    Box(Modifier.size(390.dp, 300.dp)) { BottomSheet("Adicionar conta", onDismiss = {}) { BasicText("item") } }
                }
            },
        )
        listOf("Excluir GitHub?", "Adicionar conta").forEach { title ->
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title).and(SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)))
                .assertExists()
        }
    }

    @Test
    fun scrimHidesTheListBeneathFromAccessibility() = runComposeUiTest {
        setContent(
            still {
                Box(Modifier.size(390.dp, 600.dp)) {
                    BasicText("Lista atrás", Modifier.testTag("behind"))
                    BottomSheet("Adicionar conta", onDismiss = {}) { BasicText("item") }
                }
            },
        )
        val root = onRoot().fetchSemanticsNode()
        val owner = root.root!!.semanticsOwner
        val visible = uncoveredTexts(owner, root.id)
        assertTrue("item" in visible, visible.toString())
        assertFalse("Lista atrás" in visible, visible.toString())
    }

    @Test
    fun listIsReachableByAccessibilityWithoutAnOverlay() = runComposeUiTest {
        setContent(still { Box(Modifier.size(390.dp, 600.dp)) { BasicText("Lista atrás") } })
        val root = onRoot().fetchSemanticsNode()
        assertTrue("Lista atrás" in uncoveredTexts(root.root!!.semanticsOwner, root.id))
    }

    @Test
    fun copiedRowAnnouncesStateSnackbarIsLiveAndTitleIsAHeading() = runComposeUiTest {
        setContent(
            still {
                Column {
                    AccountRow(account("GitHub", "sidneyroberto9"), "482913", { 18 }, true, false, {}, {})
                    Snackbar("Código copiado", Modifier.testTag("snack"))
                    TopBar("Códigos")
                }
            },
        )
        onNodeWithTag("account-row").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Código copiado"))
        onNodeWithTag("snack").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        onNodeWithText("Códigos").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun subtitleAndIssuerNeverReachTheCodeAt360dp() = runComposeUiTest {
        val issuer = "Clientes da consultoria de segurança"
        val email = "sidney.roberto.dev.pessoal@servidor-muito-longo.com.br"
        setContent(
            still {
                Box(Modifier.width(360.dp)) {
                    AccountRow(account(issuer, email), "309241", { 18 }, false, false, {}, {})
                }
            },
        )
        val codeLeft = onNodeWithText("309 241", useUnmergedTree = true).getBoundsInRoot().left
        val subtitleRight = onNodeWithText(email, useUnmergedTree = true).getBoundsInRoot().right
        val issuerRight = onNodeWithText(issuer, useUnmergedTree = true).getBoundsInRoot().right
        assertTrue(subtitleRight <= codeLeft, "subtitle $subtitleRight > code $codeLeft")
        assertTrue(issuerRight <= codeLeft, "issuer $issuerRight > code $codeLeft")
    }

    @Test
    fun rowKeepsItsHeightAt100PercentInEveryStateAndGrowsWithBigFonts() = runComposeUiTest {
        var copied by mutableStateOf(false)
        var left by mutableStateOf(18)
        var scale by mutableStateOf(1f)
        setContent(
            still {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    Box(Modifier.width(360.dp)) {
                        AccountRow(account("Google", "sidney@gmail.com", nickname = "Pessoal"), "309241", { left }, copied, false, {}, {})
                    }
                }
            },
        )
        onNodeWithTag("account-row").assertHeightIsEqualTo(88.dp)
        copied = true
        left = 3
        waitForIdle()
        onNodeWithTag("account-row").assertHeightIsEqualTo(88.dp)
        scale = 1.3f
        waitForIdle()
        val row = onNodeWithTag("account-row").getBoundsInRoot()
        val subtitle = onNodeWithText("Pessoal · sidney@gmail.com", useUnmergedTree = true).getBoundsInRoot()
        // o subtítulo mede 17,5 dp a 100%, então 22,75 dp a 130%: com a altura fixa o texto era medido numa fatia menor e cortado.
        assertTrue(row.bottom - row.top > 88.dp, "row ${row.bottom - row.top}")
        assertTrue(subtitle.bottom - subtitle.top >= 22.dp, "subtitle ${subtitle.bottom - subtitle.top}")
        assertTrue(subtitle.bottom <= row.bottom, "subtitle ${subtitle.bottom} > row ${row.bottom}")
    }

    @Test
    fun animatedPathsComposeAndSettleWithMotionOn() = runComposeUiTest {
        var code by mutableStateOf("482913")
        var left by mutableStateOf(18)
        var copied by mutableStateOf(false)
        var expanded by mutableStateOf(false)
        var fabOpen by mutableStateOf(true)
        setContent {
            KlefkiTheme {
                CompositionLocalProvider(LocalReduceMotion provides false) {
                    Column {
                        AccountRow(account("GitHub", "sidneyroberto9"), code, { left }, copied, false, {}, {})
                        GroupHeader(Group("g1", "Google", expanded = expanded), 5, "Google", {}, {})
                        Fab("Adicionar", {}, expanded = fabOpen)
                        Box(Modifier.size(390.dp, 300.dp)) { Dialog("Excluir?", onDismiss = {}, actions = {}) { BasicText("corpo") } }
                        Snackbar("Conta excluída")
                    }
                }
            }
        }
        code = "615204"
        left = 17
        copied = true
        expanded = true
        fabOpen = false
        waitForIdle()
        mainClock.advanceTimeBy(1500)
        onNodeWithText("615 204", useUnmergedTree = true).assertExists()
        assertTrue(onAllNodesWithText("17 s", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onNodeWithText("Excluir?").assertExists()
    }

    @Test
    fun rendersPatternsToPng() {
        captureScreen("patterns", content = still { PatternsSheet() })
    }

    @Test
    fun rendersAccountRowsToPng() {
        captureScreen("account-rows", content = still { AccountRowsSheet() })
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
private fun CardCap(text: String) = Box(Modifier.padding(horizontal = KlefkiSpacing.s4)) { Cap(text) }

@Composable
private fun Card(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(KlefkiShapes.card))
        .background(KlefkiColors.ground)
        .border(1.dp, KlefkiColors.line, RoundedCornerShape(KlefkiShapes.card)),
) { content() }

@Composable
private fun PatternsSheet() {
    Row(
        Modifier.width(1400.dp).background(KlefkiColors.ground).padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        Column(Modifier.weight(1f)) { PatternsOne() }
        Column(Modifier.weight(1f)) { PatternsTwo() }
        Column(Modifier.weight(1f)) { PatternsThree() }
    }
}

@Composable
private fun PatternsOne() {
    Sec("PeriodTimer", "trilho de 3px que encolhe · warn nos últimos 5 s, sem piscar") {
        Cap("30 s"); PeriodTimer(30, 30)
        Cap("18 s"); PeriodTimer(18, 30)
        Cap("6 s"); PeriodTimer(6, 30)
        Cap("5 s · vira warn"); PeriodTimer(5, 30)
        Cap("2 s"); PeriodTimer(2, 30)
        Cap("período de 60 s · 45 s"); PeriodTimer(45, 60)
    }
    Sec("GroupHeader", "56px · a linha inteira abre e fecha · toque longo = ações do grupo") {
        Card {
            CardCap("collapsed · um serviço = logo do serviço")
            GroupHeader(Group("g1", "Google", expanded = false), 5, "Google", {}, {})
            CardCap("expanded · serviços misturados = pasta")
            GroupHeader(Group("g2", "Trabalho"), 3, null, {}, {})
            CardCap("busca · contagem vira \"3 de 5\"")
            GroupHeader(Group("g3", "Google"), 5, "Google", {}, {}, matched = 3)
            CardCap("nome longo corta, contagem fica")
            GroupHeader(Group("g4", "Clientes da consultoria de segurança"), 1, null, {}, {})
        }
    }
    Sec("CodeDigits", "text-code 600 · 3+3 · TalkBack lê dígito a dígito") {
        Cap("normal"); CodeDigits("482913")
        Cap("copied"); CodeDigits("615204", state = CodeState.Copied)
        Cap("hidden"); CodeDigits("482913", state = CodeState.Hidden)
        Cap("8 dígitos · 4+4"); CodeDigits("48291357", long = true)
    }
}

@Composable
private fun PatternsTwo() {
    Sec("TopBar", "64px · scrolled = surface + linha") {
        Card {
            TopBar("Códigos", actions = {
                IconButton(IconName.Search, "Buscar", {})
                IconButton(IconName.MoreVertical, "Mais opções", {})
            })
            TopBar("Códigos", scrolled = true, actions = {
                IconButton(IconName.Search, "Buscar", {})
                IconButton(IconName.MoreVertical, "Mais opções", {})
            })
            TopBar("Adicionar conta", onBack = {})
            TopBar(onBack = {}) { SearchField("git", {}, state = SearchFieldState.Focus) }
        }
    }
    Sec("Fab · Snackbar", "única sombra além do item arrastado") {
        Row(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
            Fab("Adicionar", {}, expanded = true)
            Fab("Adicionar", {}, expanded = false)
        }
        Cap("com ação · Desfazer")
        Snackbar("Conta excluída", actionLabel = "Desfazer", onAction = {})
        Cap("sem ação")
        Snackbar("Código copiado")
    }
    Sec("BottomActionBar", "fio no topo · uma ação primária") {
        Card {
            BottomActionBar { Button("Salvar", {}, width = ButtonWidth.Full) }
            BottomActionBar {
                Button("Compartilhar", {}, width = ButtonWidth.Full)
                Button("Concluir", {}, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
            }
        }
    }
    Sec("BottomSheet", "sobe 250 ms · alça 32x4") {
        Box(Modifier.fillMaxWidth().height(330.dp).background(KlefkiColors.ground)) {
            BottomSheet("Adicionar conta", onDismiss = {}) {
                ListItem("Ler QR", supporting = "Aponte a câmera para o QR que o serviço mostra", onClick = {}, icon = { KIcon(IconName.Scan) }, trailing = { KIcon(IconName.ChevronRight) })
                ListItem("Digitar chave", supporting = "Cole ou digite o segredo Base32", onClick = {}, icon = { KIcon(IconName.Keyboard) }, trailing = { KIcon(IconName.ChevronRight) })
                ListItem("Importar arquivo", supporting = "Backup do Klefki ou lista otpauth://", onClick = {}, icon = { KIcon(IconName.FileUp) }, trailing = { KIcon(IconName.ChevronRight) })
            }
        }
    }
}

@Composable
private fun PatternsThree() {
    Sec("Dialog", "fade + escala 0.96 → 1 em 180 ms sobre o scrim") {
        Box(Modifier.fillMaxWidth().height(300.dp).background(KlefkiColors.ground)) {
            Dialog(
                "Excluir GitHub?",
                onDismiss = {},
                actions = {
                    Button("Cancelar", {}, tone = ButtonTone.Ghost)
                    Button("Excluir", {}, tone = ButtonTone.Danger)
                },
            ) {
                BasicText(
                    "O código de sidneyroberto9 deixa de ser gerado neste aparelho. Confira antes se há outro jeito de entrar na conta.",
                    style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
                )
            }
        }
    }
    Sec("QrCode", "cartão claro de 240dp · módulos em ground · correção M") {
        QrCode("otpauth://totp/GitHub:sidneyroberto9?secret=JBSWY3DPEHPK3PXP&issuer=GitHub&algorithm=SHA1&digits=6&period=30")
    }
    Sec("Viewfinder · ScannerBar", "recorte de 256dp com marcas de canto") {
        Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
            ViewfinderPreview(ViewfinderState.Searching, "Aponte para o QR que o serviço mostra")
            ViewfinderPreview(ViewfinderState.Detected, "")
            ViewfinderPreview(ViewfinderState.Invalid, "Este QR não é de uma conta 2FA")
        }
    }
}

@Composable
private fun ViewfinderPreview(state: ViewfinderState, hint: String) {
    Box(Modifier.fillMaxWidth().height(340.dp).background(KlefkiColors.camera)) {
        Viewfinder(state, hint)
        ScannerBar("Ler QR", torchOn = state == ViewfinderState.Detected, onBack = {}, onTorch = {})
    }
}

@Composable
private fun AccountRowsSheet() {
    Column(Modifier.width(360.dp).background(KlefkiColors.ground)) {
        val row = @Composable { a: Account, code: String, left: Int, copied: Boolean, group: Boolean ->
            AccountRow(a, code, { left }, copied, group, {}, {})
        }
        Cap("normal · 18 s")
        row(account("GitHub", "sidneyroberto9"), "482913", 18, false, false)
        Cap("expiring · 4 s")
        row(account("Google", "sidney.roberto.dev.pessoal@gmail.com"), "730158", 4, false, false)
        Cap("copied · 1,2 s")
        row(account("Cloudflare", "sid@naofoibugfoifeature.com.br"), "615204", 17, true, false)
        Cap("emissor longo + e-mail longo · nada passa do código")
        row(account("Clientes da consultoria de segurança", "sidney.roberto.dev.pessoal@servidor-muito-longo.com.br"), "309241", 18, false, false)
        Cap("8 dígitos · 4+4")
        row(account("npm", "sidneyroberto9", digits = 8), "48291357", 17, false, false)
        Cap("60 s · 45 s")
        row(account("DigitalOcean", "sidney@sidroberto.dev", period = 60), "884026", 45, false, false)
        Cap("apelido, fora de grupo · \"apelido · e-mail\"")
        row(account("Google", "sidney.roberto@gmail.com", nickname = "Pessoal"), "730158", 18, false, false)
        Cap("em grupo de um serviço · apelido é o título")
        row(account("Google", "sidney.roberto@gmail.com", nickname = "Pessoal"), "730158", 18, false, true)
        Cap("em grupo de um serviço · sem apelido: parte local + domínio")
        row(account("Google", "canal.dos.videos@gmail.com"), "904271", 18, false, true)
    }
}
