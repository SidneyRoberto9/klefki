package dev.sid.klefki.ui.screens.request

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.Account
import dev.sid.klefki.pairing.DomainMatch
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomSheet
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemEmphasis
import dev.sid.klefki.ui.components.ProgressBar
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.accountRowTexts
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

private val LIST_MAX_HEIGHT = 360.dp

// "Pedido do computador" (frames 8.1 a 8.5): a folha sobre a lista, aberta por RequestState depois do desbloqueio. O endereço do
// site aparece sempre inteiro, quebrando linha (nunca reticências): é o que o usuário confere antes de deixar o código sair.
// O estado "Confirm" (primeiro pedido de um site com uma só conta) não tem frame: é o layout do 8.1 com o botão "Enviar".
@Composable
fun RequestSheet(state: RequestState) {
    val ui by state.ui.collectAsState()
    val current = ui ?: return
    val site = current.req.msg.o.removePrefix("https://")
    BottomSheet("Pedido do computador", onDismiss = state::dismiss) {
        if (current !is Revoked) {
            Box(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s2)) {
                RequestHeader(site, current.req.computer.name, state.ago, DomainMatch.registrableDomain(current.req.msg.o))
            }
        }
        when (current) {
            is Revoked -> {
                Status(IconName.Unlink, KlefkiColors.inkDim, "O pareamento foi removido no computador", current.req.computer.name, KlefkiSpacing.s4)
                Actions { Button("Ok", state::dismiss, width = ButtonWidth.Full) }
            }
            is Confirm -> {
                AccountLine(current.account, sendIcon = false)
                Note("Confira se este endereço é o do site que você abriu.")
                Actions {
                    Button("Enviar", { state.choose(current.account) }, width = ButtonWidth.Full, icon = IconName.Send)
                    Cancel(state)
                }
            }
            is Sending -> {
                AccountLine(current.account)
                Column(
                    Modifier
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                        .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s3, bottom = KlefkiSpacing.s4),
                    verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
                ) {
                    BasicText("Enviando para o ${current.req.computer.name.substringBefore(" · ")}…", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
                    ProgressBar(null)
                }
                Actions { Cancel(state) }
            }
            is SendFailed -> {
                AccountLine(current.account)
                Box(Modifier.padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s3)) {
                    Banner(
                        "Não foi possível enviar.",
                        tone = BannerTone.Danger,
                        actionLabel = "Tentar de novo",
                        onAction = { state.choose(current.account) },
                    )
                }
                Actions { Cancel(state) }
            }
            is Sent -> Status(IconName.CircleCheck, KlefkiColors.ok, "Enviado", "O código está no campo de $site.", KlefkiSpacing.s5)
            is Pick -> {
                val issuers = current.accounts.map { it.issuer }.distinct()
                val of = issuers.singleOrNull()?.takeIf { it.isNotBlank() }?.let { " do $it" }.orEmpty()
                Note("${accountsLabel(current.accounts.size)}$of. Toque na que vai entrar.")
                Column(Modifier.heightIn(max = LIST_MAX_HEIGHT).verticalScroll(rememberScrollState())) {
                    current.accounts.forEach { AccountLine(it, onClick = { state.choose(it) }, lastUsed = it.id == current.lastUsedId) }
                }
                Actions(top = KlefkiSpacing.s2) { Cancel(state) }
            }
            is NoMatch -> {
                Box(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4)) {
                    Banner("Nenhuma conta para $site. Se você não abriu esse site, ignore.", tone = BannerTone.Info)
                }
                Actions {
                    Button("Ignorar pedido", state::dismiss, width = ButtonWidth.Full)
                    if (current.canChoose) Button("Escolher conta mesmo assim", state::chooseAnyAccount, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
                }
            }
            is Expired -> {
                Status(IconName.Clock, KlefkiColors.inkDim, "Pedido expirou", "Peça de novo no computador.", KlefkiSpacing.s4)
                Actions { Button("Ok", state::dismiss, width = ButtonWidth.Full) }
            }
        }
    }
}

// O domínio registrável fica em ink e o resto do endereço em ink-dim: é a parte que o golpista não controla.
private fun highlight(site: String, registrable: String?) = buildAnnotatedString {
    append(site)
    val start = registrable?.let { site.lastIndexOf(it) } ?: -1
    if (start >= 0) {
        addStyle(SpanStyle(color = KlefkiColors.inkDim, fontWeight = FontWeight.Normal), 0, start)
        addStyle(SpanStyle(color = KlefkiColors.inkDim, fontWeight = FontWeight.Normal), start + registrable!!.length, site.length)
    }
}

// Componente RequestHeader do Doop: o domínio em md 600 (quebra em vez de cortar) e "Notebook · Chrome · agora" em ink-dim.
@Composable
internal fun RequestHeader(site: String, device: String, ago: String, registrable: String? = null, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Row(
        modifier
            .fillMaxWidth()
            .background(KlefkiColors.surface2, shape)
            .border(1.dp, KlefkiColors.line, shape)
            .padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s3),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(KlefkiColors.ground, RoundedCornerShape(KlefkiShapes.control)),
            contentAlignment = Alignment.Center,
        ) { KIcon(IconName.Globe, tint = KlefkiColors.ink) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                highlight(site, registrable),
                style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold, lineHeight = KlefkiType.md.fontSize * 1.15f),
            )
            BasicText("$device · $ago", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
        }
    }
}

@Composable
private fun AccountLine(account: Account, onClick: (() -> Unit)? = null, lastUsed: Boolean = false, sendIcon: Boolean = true) {
    val (title, subtitle) = accountRowTexts(account, inSingleServiceGroup = false)
    ListItem(
        title,
        supporting = listOfNotNull(subtitle, "última usada".takeIf { lastUsed }).joinToString(" · ").ifEmpty { null },
        onClick = onClick,
        emphasis = ListItemEmphasis.Strong,
        icon = { ServiceIcon(account.issuer) },
        trailing = if (sendIcon) ({ KIcon(IconName.Send) }) else null,
    )
}

@Composable
private fun Note(text: String) = BasicText(
    text,
    Modifier.padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s3),
    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
)

@Composable
private fun Status(icon: IconName, tint: Color, title: String, body: String, bottom: Dp) = Row(
    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s3, bottom = bottom),
    horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
) {
    KIcon(icon, tint = tint)
    Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s1)) {
        BasicText(title, style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold))
        BasicText(body, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
    }
}

@Composable
private fun Actions(top: Dp = 0.dp, content: @Composable () -> Unit) =
    Column(
        Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = top),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
    ) { content() }

@Composable
private fun Cancel(state: RequestState) = Button("Cancelar", state::dismiss, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
