package dev.sid.klefki.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.params
import dev.sid.klefki.otpauth.OtpAuthUri
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconButtonState
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemEmphasis
import dev.sid.klefki.ui.components.PeriodTimer
import dev.sid.klefki.ui.components.QrCode
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TextFieldVariant
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.COPIED_MILLIS
import dev.sid.klefki.ui.components.accountRowTexts
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.delay

private const val VISIBLE_SECONDS = 60
private const val NO_SCREEN_LOCK = "Configure um bloqueio de tela para ver a chave."

// Mostrar segredo (frames 4.3 e 4.5): pede o desbloqueio (digital ou PIN) toda vez (e, se não for dado, nada aparece e a tela volta),
// mostra o QR da conta e o segredo em Base32 agrupado, e fecha sozinha em 60 s. O segredo só existe na composição
// desta tela; não vai para nenhum estado que sobreviva a ela. Com a tela aberta, as capturas ficam bloqueadas
// à força e o ajuste do usuário volta ao sair.
@Composable
fun ShowSecretScreen(id: String, app: AppState) {
    val vault by app.repo.vault.collectAsState()
    val account = vault.accounts.firstOrNull { it.id == id }
    var unlocked by remember(id) { mutableStateOf(false) }
    var copied by remember(id) { mutableStateOf(false) }
    var copyNotice by remember(id) { mutableStateOf<String?>(null) }
    var secondsLeft by remember(id) { mutableIntStateOf(VISIBLE_SECONDS) }

    DisposableEffect(Unit) {
        app.platform.screenSecurity.setBlockScreenshots(true)
        onDispose { app.platform.screenSecurity.setBlockScreenshots(app.repo.vault.value.settings.blockScreenshots) }
    }
    LaunchedEffect(id) {
        val target = app.repo.vault.value.accounts.firstOrNull { it.id == id }
        // No Android 26-29 o PIN do aparelho é outra Activity: sem `external`, "Imediatamente" bloquearia o app na volta dela.
        val auth = target?.let { app.external { app.account.authenticate(it) } }
        if (auth == AuthResult.Success) {
            unlocked = true
        } else {
            // A tela volta para a lista, que mostra o recado.
            if (auth == AuthResult.NoDeviceCredential) app.codes.pendingToast.value = NO_SCREEN_LOCK
            app.pop()
        }
    }
    LaunchedEffect(unlocked) {
        if (!unlocked) return@LaunchedEffect
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
        app.pop()
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MILLIS)
            copied = false
        }
    }

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar(title = "Mostrar segredo", onBack = { app.pop() })
        if (account == null || !unlocked) return@Column
        val (title, subtitle) = accountRowTexts(account, inSingleServiceGroup = false)
        // Conta com segredo inválido não chega aqui pelo menu; se chegar, sem QR e sem segredo legível.
        val params = runCatching { account.params() }.getOrNull() ?: return@Column
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            ListItem(title, supporting = subtitle, emphasis = ListItemEmphasis.Strong, icon = { ServiceIcon(account.issuer) })
            Column(
                Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
            ) {
                Banner("Quem vê este QR gera seus códigos. Não mostre a ninguém.", tone = BannerTone.Info, icon = IconName.AlertTriangle)
                Box(Modifier.align(Alignment.CenterHorizontally).testTag("secret-qr")) {
                    QrCode(OtpAuthUri.format(ParsedAccount(account.issuer, account.label, params)))
                }
                TextField(
                    account.secretBase32,
                    {},
                    "Segredo (Base32)",
                    state = if (copied) TextFieldState.Copied else TextFieldState.Rest,
                    variant = TextFieldVariant.Secret,
                    helper = "Digite este segredo se o outro app não ler o QR",
                    readOnly = true,
                    action = {
                        if (copied) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BasicText("Copiado", style = KlefkiType.xs.copy(color = KlefkiColors.accent, fontWeight = FontWeight.SemiBold))
                                IconButton(IconName.Check, "Segredo copiado", {}, state = IconButtonState.Selected)
                            }
                        } else {
                            IconButton(IconName.Copy, "Copiar segredo", {
                                copyNotice = app.codes.copySecret(account.secretBase32)
                                copied = true
                            })
                        }
                    },
                )
                Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
                    copyNotice?.let { Note(IconName.AlertTriangle, it) }
                    Note(IconName.Check, "Desbloqueado. A tela fecha sozinha.")
                    PeriodTimer(secondsLeft, VISIBLE_SECONDS, Modifier.padding(start = KlefkiSpacing.s5))
                    Note(IconName.ShieldCheck, "Capturas de tela ficam bloqueadas aqui")
                }
            }
        }
    }
}

@Composable
private fun Note(icon: IconName, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
    Box(Modifier.padding(top = 1.dp)) { KIcon(icon, size = 16.dp, tint = KlefkiColors.inkFaint) }
    BasicText(text, style = KlefkiType.xs.copy(color = KlefkiColors.inkDim))
}
