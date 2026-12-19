package dev.sid.klefki.model

import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.vault.VaultCodec
import kotlinx.serialization.Serializable

@Serializable
data class Account(
    val id: String,
    val issuer: String,
    val label: String,
    val nickname: String? = null,
    val secretBase32: String,
    val algorithm: HashAlgorithm,
    val digits: Int,
    val periodSeconds: Int,
    val groupId: String? = null,
    val createdAt: Long,
    /** Origens exatas (esquema, host e porta, como `RequestMsg.o`) para as quais um código desta conta já foi enviado. */
    val sites: List<String> = emptyList(),
    /** Última alteração, em segundos (relógio do app); 0 = cofre anterior aos carimbos. Decide a fusão com a nuvem. */
    val updatedAt: Long = 0,
    /** Fixada no topo da lista de códigos (esquema 2). */
    val pinned: Boolean = false,
    /** Quando [pinned] mudou (segundos): o carimbo próprio dele na fusão, à parte de [updatedAt]. */
    val pinnedUpdatedAt: Long = 0,
    /** Quando a conta entrou ou saiu da lixeira pela última vez (segundos); para uma conta em [Vault.trash], quando entrou. */
    val trashUpdatedAt: Long = 0,
)

fun Account.params() = TotpParams(Base32.decode(secretBase32), algorithm, digits, periodSeconds)

@Serializable
data class Group(val id: String, val name: String, val expanded: Boolean = true, val updatedAt: Long = 0)

/** Opções de "Bloquear após" e de "Limpar área de transferência", em segundos: o que a tela de ajustes oferece. */
val LOCK_AFTER_OPTIONS = listOf(0, 30, 60, 300)
val CLIPBOARD_CLEAR_OPTIONS = listOf(15, 30, 60)

@Serializable
data class VaultSettings(
    val clipboardClearSeconds: Int = 30,
    val blockScreenshots: Boolean = true,
    val groupSuggestionDismissed: Boolean = false,
    /** Segundos fora do app até pedir a digital de novo; 0 = ao voltar. */
    val lockAfterSeconds: Int = 30,
    /** Quando o último backup foi salvo (segundos desde a época, do relógio do app); null = nunca. */
    val lastBackupAt: Long? = null,
    /** Quantas contas o último backup levou. */
    val lastBackupAccounts: Int? = null,
    /** A pergunta "Guardar na nuvem também?" depois de restaurar um arquivo já foi respondida (ou dispensada): não volta. */
    val cloudAskDismissed: Boolean = false,
) {
    /** Valor fora das opções da tela (arquivo forjado, cofre de outro aparelho) volta ao padrão: nunca enfraquece o bloqueio. */
    fun normalized(): VaultSettings = copy(
        lockAfterSeconds = lockAfterSeconds.takeIf { it in LOCK_AFTER_OPTIONS } ?: DEFAULT.lockAfterSeconds,
        clipboardClearSeconds = clipboardClearSeconds.takeIf { it in CLIPBOARD_CLEAR_OPTIONS } ?: DEFAULT.clipboardClearSeconds,
    )

    private companion object {
        val DEFAULT = VaultSettings()
    }
}

/**
 * Um navegador pareado. [sessionKeyB64] é a chave de sessão AES-256 em base64url sem padding.
 * [pairedAt] e [lastRequestAt] são em milissegundos desde a época (como o `ts` do protocolo); [lastRequestAt] é o `ts`
 * do último pedido recebido deste computador, null se nenhum chegou.
 *
 * Protocolo v2 (só com [routeKeyB64]): [routeKeyB64] é o segredo dos canais por pedido; [next] é o número do pedido
 * seguinte ao último respondido; [revokedAt] (ms) marca o computador removido neste celular, que some da lista e só
 * espera o próximo pedido dele para responder "revoked". Os três são do esquema 2 do cofre.
 */
@Serializable
data class Computer(
    val channel: String,
    val name: String,
    val relay: String,
    val sessionKeyB64: String,
    val pairedAt: Long,
    val lastRequestAt: Long? = null,
    val routeKeyB64: String? = null,
    val next: Long = 0,
    val revokedAt: Long? = null,
)

@Serializable
data class Vault(
    val version: Int = VaultCodec.CURRENT_VERSION,
    val accounts: List<Account> = emptyList(),
    val groups: List<Group> = emptyList(),
    val settings: VaultSettings = VaultSettings(),
    val computers: List<Computer> = emptyList(),
    /** `"<canal do computador> <origem exata do pedido>"` (origem = esquema, host e porta, ex. `https://github.com`) -> id da conta escolhida da última vez. */
    val siteChoices: Map<String, String> = emptyMap(),
    /** Contas e grupos apagados: id -> segundos em que foram apagados. Some da fusão só o que não foi editado depois. */
    val deleted: Map<String, Long> = emptyMap(),
    /** Contas na lixeira (esquema 2): não geram código nem aparecem em lugar nenhum além da tela Lixeira; somem 90 dias depois. */
    val trash: List<Account> = emptyList(),
    /** Quando a ordem das contas mudou pela última vez (segundos). */
    val orderUpdatedAt: Long = 0,
    /** Quando [settings] mudou pela última vez (segundos). */
    val settingsUpdatedAt: Long = 0,
    /** Só deste aparelho: nunca vai para a nuvem nem para o backup. */
    val cloud: CloudConfig? = null,
)

/** A sincronização com a nuvem deste aparelho. [rootB64] é a raiz secreta; tempos em segundos. */
@Serializable
data class CloudConfig(
    val rootB64: String,
    val server: String,
    val enabled: Boolean = true,
    val lastVersion: Int = 0,
    val lastOkAt: Long? = null,
    val dirtySince: Long? = null,
    val lastError: String? = null,
    /** Cofres antigos ainda a apagar no servidor ("Gerar código novo" cujo DELETE não chegou); só saem com 204 ou 404. */
    val pendingDeletes: List<PendingDelete> = emptyList(),
)

/** O que basta para apagar um cofre antigo: o `deleteToken` dele, não a raiz. */
@Serializable
data class PendingDelete(val server: String, val vaultId: String, val deleteToken: String)

/** O que vai para a nuvem e para o backup: tudo menos o que é só deste aparelho (computadores, escolhas por site, nuvem). */
fun Vault.syncable(): Vault = copy(computers = emptyList(), siteChoices = emptyMap(), cloud = null)

/**
 * Os ajustes sem o que é só deste aparelho: o último backup e a pergunta "Guardar na nuvem também?". Esses campos
 * continuam no JSON (a v0.3.1 os lê), mas a fusão fica com os deste aparelho, e mudar só eles não carimba nem envia.
 */
fun VaultSettings.shared(): VaultSettings = copy(lastBackupAt = null, lastBackupAccounts = null, cloudAskDismissed = false)

/** O que outro aparelho aproveita da nuvem: [syncable] sem os campos só deste aparelho ([VaultSettings.shared] e grupo aberto ou fechado). Decide se há o que enviar. */
fun Vault.shared(): Vault = syncable().copy(groups = groups.map { it.copy(expanded = true) }, settings = settings.shared())
