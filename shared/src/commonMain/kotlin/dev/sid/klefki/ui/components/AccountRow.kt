package dev.sid.klefki.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.sid.klefki.model.Account
import dev.sid.klefki.ui.screens.codes.fold
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

// Título e subtítulo da linha (DESIGN.md, 2026-12-14):
// - fora de grupo: serviço, e "apelido · e-mail" (ou só o e-mail) embaixo;
// - em grupo de um serviço só (serviço e logo já estão no cabeçalho): o apelido, ou a parte local do
//   e-mail, vira título, e embaixo vem o e-mail inteiro (com apelido) ou o domínio (sem apelido).
// Sem serviço o título segue a regra de [accountDisplayName]: o nome da conta, ou "Conta sem nome".
internal const val UNNAMED_ACCOUNT = "Conta sem nome"

/** Quanto tempo o aviso de copiado ("Copiado", o check) fica na tela. */
internal const val COPIED_MILLIS = 1_200L

/** "1 conta", "12 contas". */
internal fun accountsLabel(count: Int) = if (count == 1) "1 conta" else "$count contas"

/** Como uma conta é chamada nas confirmações e recados: serviço, senão o nome da conta, senão [UNNAMED_ACCOUNT]. */
internal fun accountDisplayName(issuer: String, label: String): String = issuer.ifBlank { label }.ifBlank { UNNAMED_ACCOUNT }

internal fun accountRowTexts(account: Account, inSingleServiceGroup: Boolean): Pair<String, String?> {
    val nickname = account.nickname?.takeIf { it.isNotBlank() }
    val label = account.label.takeIf { it.isNotBlank() }
    if (!inSingleServiceGroup) {
        if (account.issuer.isBlank()) return (label ?: UNNAMED_ACCOUNT) to nickname
        return account.issuer to listOfNotNull(nickname, label).joinToString(" · ").ifEmpty { null }
    }
    if (nickname != null) return nickname to label
    val at = account.label.indexOf('@')
    return when {
        at > 0 -> account.label.substring(0, at) to account.label.substring(at)
        label != null -> label to null
        else -> UNNAMED_ACCOUNT to null
    }
}

// [needle] vem já normalizado (fold). O texto só é marcado quando a normalização não muda as posições.
private fun String.underlined(needle: String): AnnotatedString {
    val at = if (needle.isEmpty()) -1 else fold().takeIf { it.length == length }?.indexOf(needle) ?: -1
    if (at < 0) return AnnotatedString(this)
    return buildAnnotatedString {
        append(this@underlined)
        addStyle(SpanStyle(textDecoration = TextDecoration.Underline), at, at + needle.length)
    }
}

// A linha inteira é o botão de copiar (toque) e abre o menu (toque longo): 88dp em todos os estados com a fonte a 100%;
// com fonte maior o texto cresce e a linha acompanha (altura mínima, nunca fixa, senão o subtítulo é cortado).
// invalid (frame 1.4, "Segredo inválido"): sem código, copiar nem trilho; o toque (onCopy) passa a editar a conta.
// O código é medido primeiro e tem largura fixa; título e subtítulo dividem o que sobra e cortam
// (emissor no fim, e-mail no meio), então nada passa por cima do código.
@Composable
fun AccountRow(
    account: Account,
    code: String,
    // Lida só dentro do relógio da linha: a cada segundo só ele recompõe, não a linha inteira.
    secondsLeft: () -> Int,
    copied: Boolean,
    inSingleServiceGroup: Boolean,
    onCopy: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    invalid: Boolean = false,
    // Linha do menu aberto (frame 4.1): sobre o fundo da folha, no tom surface.
    lit: Boolean = false,
    // Busca em andamento (frame 1.2): o trecho que casou com ela fica sublinhado no título e no subtítulo.
    highlight: String = "",
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduceMotion = LocalReduceMotion.current
    val background by animateColorAsState(
        when {
            copied && !invalid -> KlefkiColors.accentSoft
            pressed || lit -> KlefkiColors.surface
            else -> KlefkiColors.ground
        },
        tween(if (reduceMotion) 0 else 160),
    )
    val (title, subtitle) = accountRowTexts(account, inSingleServiceGroup)
    Column(
        modifier
            .testTag("account-row")
            .fillMaxWidth()
            .heightIn(min = 88.dp)
            .background(background)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel = if (invalid) "Editar conta" else "Copiar código",
                onLongClickLabel = "Abrir menu da conta",
                onClick = onCopy,
                onLongClick = onMenu,
            )
            .semantics { if (copied && !invalid) stateDescription = "Código copiado" }
            .padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s3),
    ) {
        Row(
            Modifier.heightIn(min = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServiceIcon(account.issuer)
            Column(Modifier.weight(1f)) {
                BasicText(
                    title.underlined(highlight),
                    style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    BasicText(
                        subtitle.underlined(highlight),
                        style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
            if (invalid) {
                InvalidSecret()
            } else {
                // O código (32sp) tem linha mais alta que os 40dp da linha; limitado a 40dp na escala da fonte, ele não empurra a altura.
                Row(
                    Modifier.heightIn(max = 40.dp * LocalDensity.current.fontScale),
                    horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CodeDigits(code, if (copied) CodeState.Copied else CodeState.Visible, long = account.digits > 6)
                    KIcon(
                        if (copied) IconName.Check else IconName.Copy,
                        size = 20.dp,
                        tint = if (copied) KlefkiColors.accent else KlefkiColors.inkFaint,
                    )
                }
            }
        }
        Spacer(Modifier.height(KlefkiSpacing.s2))
        if (invalid) {
            BasicText(
                "Toque para editar a conta",
                Modifier.height(16.dp).padding(start = 52.dp),
                style = KlefkiType.xs.copy(color = KlefkiColors.inkDim),
                maxLines = 1,
            )
        } else {
            RowTimer(secondsLeft, account.periodSeconds)
        }
    }
}

@Composable
private fun RowTimer(secondsLeft: () -> Int, period: Int) = PeriodTimer(secondsLeft(), period, Modifier.padding(start = 52.dp))

// Triângulo e texto em danger; o texto cabe em 9 caracteres de largura e quebra em "Segredo / inválido".
@Composable
private fun InvalidSecret() {
    Row(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2), verticalAlignment = Alignment.CenterVertically) {
        KIcon(IconName.AlertTriangle, size = 20.dp, tint = KlefkiColors.danger)
        BasicText(
            "Segredo inválido",
            Modifier.widthIn(max = 72.dp),
            style = KlefkiType.sm.copy(color = KlefkiColors.danger, fontWeight = FontWeight.SemiBold, lineHeight = 1.2.em),
        )
    }
}
