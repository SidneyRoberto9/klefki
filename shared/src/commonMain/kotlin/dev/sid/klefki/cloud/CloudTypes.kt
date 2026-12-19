package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.Vault
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultError
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlin.io.encoding.Base64

/** O que a linha "Nuvem" de Ajustes mostra. Tempos em segundos. */
sealed interface CloudStatus {
    data object Off : CloudStatus
    data object Sending : CloudStatus
    data class Saved(val at: Long) : CloudStatus
    data class Offline(val since: Long) : CloudStatus
    data object Full : CloudStatus
    data class Failed(val message: String) : CloudStatus
}

sealed interface RestoreResult {
    /** [accounts]: quantas contas o cofre tem depois da fusão. */
    data class Restored(val accounts: Int) : RestoreResult

    /** O aparelho sincronizava com outro código; agora usa este (o cofre antigo fica no servidor). */
    data class SwitchedVault(val accounts: Int) : RestoreResult
}

/**
 * Restaurar o código de [root] troca a nuvem em que este aparelho salva? Só quando ele já salva em outro código. Uma raiz
 * só preparada (nunca enviada, nunca ligada) não é "outro código": este aparelho não sincronizava com ela. A tela
 * pergunta antes de baixar e [CloudSync.restore] devolve `SwitchedVault` pela mesma regra.
 */
fun CloudConfig?.switchesTo(root: ByteArray): Boolean {
    val neverSent = this != null && !enabled && lastVersion == 0
    return this != null && !neverSent && rootB64 != b64u.encode(root)
}

/** A versão anterior à [current]: a mais nova abaixo dela, ou null quando a nuvem não guarda nenhuma. Uma regra para todas as telas. */
fun previousVersion(versions: List<VersionInfo>, current: Int): VersionInfo? = versions.filter { it.version < current }.maxByOrNull { it.version }

/** Falha da nuvem com uma mensagem para a pessoa. */
open class CloudSyncError(message: String) : Exception(message)

/** A cópia da nuvem é de um formato mais novo que este app lê; só atualizar o app resolve, então não há nova tentativa por tempo. */
class CloudFormatTooNew : CloudSyncError("Esta cópia foi salva por uma versão mais nova do Klefki. Atualize o app para abri-la.")

internal val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/** O texto de [CloudSyncError] quando o código não tem cofre no servidor; as telas o reconhecem por ele. */
internal const val NO_VAULT_MESSAGE = "Não há cofre na nuvem com este código."

/** O texto de [CloudStatus.Failed] quando o servidor responde 404 ao cofre ativo. */
internal const val VAULT_GONE_MESSAGE = "O cofre não existe mais na nuvem."
internal const val DELETE_FAILED = "Não foi possível apagar o cofre antigo. Tentando de novo."
private const val CANNOT_OPEN = "Não foi possível abrir a cópia da nuvem com este código."

internal fun rootOf(c: CloudConfig): ByteArray = b64u.decode(c.rootB64)

/** Decifra e decodifica a cópia [r] da nuvem; uma versão mais nova do formato vira [CloudFormatTooNew]. */
internal suspend fun openRemote(crypto: CloudCrypto, keys: CloudKeys, r: Remote): Vault {
    val plain = try {
        crypto.open(keys, r.version, r.blob)
    } catch (e: CancellationException) {
        throw e
    } catch (_: NewerEnvelope) {
        throw CloudFormatTooNew()
    } catch (_: Exception) {
        throw CloudSyncError(CANNOT_OPEN)
    }
    val decoded = VaultCodec.decode(plain)
    decoded.getOrNull()?.let { return it }
    // VaultCodec reads `version` before the strict decode, so a newer vault with unknown fields still lands here.
    if (decoded.exceptionOrNull() is VaultError.UnsupportedVersion) throw CloudFormatTooNew()
    throw CloudSyncError(CANNOT_OPEN)
}

internal fun cloudOf(repo: VaultRepository): CloudConfig = repo.vault.value.cloud ?: throw CloudSyncError("A nuvem não está ativa.")
