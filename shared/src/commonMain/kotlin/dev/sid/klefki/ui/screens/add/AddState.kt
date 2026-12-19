package dev.sid.klefki.ui.screens.add

import dev.sid.klefki.backup.GoogleMigration
import dev.sid.klefki.backup.ImportError
import dev.sid.klefki.backup.ImportReport
import dev.sid.klefki.model.Account
import dev.sid.klefki.otpauth.OtpAuthError
import dev.sid.klefki.otpauth.OtpAuthUri
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.QrImageResult
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.accountDisplayName
import dev.sid.klefki.vault.AddResult
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException

private const val INVALID_QR = "Este QR não é de uma conta 2FA. Use o QR da verificação em duas etapas."
private const val NO_QR_IMAGE = "Não encontramos um QR nessa imagem. Tente uma captura mais nítida."
private const val UNREADABLE_IMAGE = "Não foi possível abrir essa imagem."
private const val MIGRATION_PREFIX = "otpauth-migration://"

internal const val SAVE_FAILED = "Não foi possível salvar a conta."

/** O que um QR lido significa para quem está adicionando uma conta (frames 3.4). */
sealed interface ScanResult {
    data class Found(val account: ParsedAccount) : ScanResult

    /** [existing] é a conta salva com o mesmo emissor, nome e segredo. */
    data class Duplicate(val account: ParsedAccount, val existing: Account) : ScanResult

    data class Invalid(val message: String) : ScanResult

    /** QR de exportação do Google Authenticator: as contas vão para a importação. */
    data class Migration(val report: ImportReport) : ScanResult

    /** Um QR de um lote de [size]: [scanned] já foram lidos e as contas só entram na importação quando o lote fecha. */
    data class Partial(val scanned: Int, val size: Int) : ScanResult
}

/** Ler o QR e gravar a conta; quem desenha as telas decide para onde ir depois. */
class AddState(private val repo: VaultRepository) {
    fun onScan(text: String): ScanResult {
        val qr = text.trim()
        if (qr.startsWith(MIGRATION_PREFIX, ignoreCase = true)) return migration(qr)
        return OtpAuthUri.parse(qr).fold(
            onSuccess = { p -> repo.findDuplicate(p)?.let { ScanResult.Duplicate(p, it) } ?: ScanResult.Found(p) },
            onFailure = { ScanResult.Invalid(if (it is OtpAuthError.Hotp || it is OtpAuthError.BadParameter) it.message.orEmpty() else INVALID_QR) },
        )
    }

    /** O QR de uma imagem escolhida segue o mesmo caminho do da câmera; null quando o usuário fechou o seletor. */
    fun onImage(r: QrImageResult): ScanResult? = when (r) {
        QrImageResult.Canceled -> null
        QrImageResult.NoQr -> ScanResult.Invalid(NO_QR_IMAGE)
        QrImageResult.Unreadable -> ScanResult.Invalid(UNREADABLE_IMAGE)
        is QrImageResult.Found -> onScan(r.text)
    }

    // Os QR de um mesmo lote (mesmo batch_id e tamanho) ficam aqui, por posição, até o último chegar; só então viram uma importação.
    private var batchId = 0L
    private var batchParts = mutableMapOf<Int, ImportReport>()

    /** Esquece o lote em andamento (bloquear o app): as contas lidas não ficam na memória. */
    fun clearBatch() = batchParts.clear()

    private fun migration(uri: String): ScanResult {
        val report = runCatching { GoogleMigration.parse(uri) }.getOrElse { return ScanResult.Invalid(ImportError.BadMigration.message.orEmpty()) }
        if (report.accounts.isEmpty() && report.skipped.isEmpty()) return ScanResult.Invalid(ImportError.Empty.message.orEmpty())
        val batch = report.batch ?: return ScanResult.Migration(report).also { clearBatch() }
        if (batchParts.isNotEmpty() && (report.batchId != batchId || batchParts.values.first().batch?.size != batch.size)) clearBatch()
        batchId = report.batchId
        batchParts[batch.index] = report
        if (batchParts.size < batch.size) return ScanResult.Partial(batchParts.size, batch.size)
        val parts = batchParts.toList().sortedBy { it.first }.map { it.second }
        clearBatch()
        return ScanResult.Migration(ImportReport(parts.flatMap { it.accounts }, parts.flatMap { it.skipped }))
    }

    suspend fun save(p: ParsedAccount): AddResult = repo.add(p)

    /** "Manter as duas": outra entrada com o mesmo nome. */
    suspend fun keepBoth(p: ParsedAccount): String? = (repo.add(p, allowDuplicate = true) as? AddResult.Added)?.account?.id

    /** "Substituir": a conta salva fica (id, apelido, grupo) e ganha o segredo e os parâmetros novos. */
    suspend fun replace(existing: Account, p: ParsedAccount) = repo.updateAccount(existing.id) {
        it.copy(
            secretBase32 = Base32.encode(p.params.secret),
            algorithm = p.params.algorithm,
            digits = p.params.digits,
            periodSeconds = p.params.periodSeconds,
        )
    }
}

internal val HashAlgorithm.label: String
    get() = when (this) {
        HashAlgorithm.SHA1 -> "SHA-1"
        HashAlgorithm.SHA256 -> "SHA-256"
        HashAlgorithm.SHA512 -> "SHA-512"
    }

/** Como a conta é chamada na confirmação e no recado: serviço, senão o nome da conta, senão "Conta sem nome". */
internal val ParsedAccount.displayName: String
    get() = accountDisplayName(issuer, label)

/**
 * Fim do fluxo: volta à lista, que mostra "<nome> <verb>" ("GitHub adicionada") quando voltar a ser composta e
 * rola até a conta [revealId] (a nova entra no fim, fora da tela). A importação, que traz várias, não passa [revealId].
 */
internal fun AppState.finishAdd(p: ParsedAccount, verb: String, revealId: String? = null) {
    codes.pendingToast.value = "${p.displayName} $verb"
    codes.reveal.value = revealId
    popTo(Route.Codes)
}

/**
 * Grava a conta nova. Segue para a lista se entrou; chama [onDuplicate] com a conta que já existe; devolve
 * [SAVE_FAILED] se não foi possível gravar (null nos outros casos).
 */
internal suspend fun AppState.saveNew(p: ParsedAccount, onDuplicate: (Account) -> Unit): String? = try {
    when (val r = add.save(p)) {
        is AddResult.Added -> finishAdd(p, "adicionada", r.account.id)
        is AddResult.Duplicate -> onDuplicate(r.existing)
    }
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    diagnostics.record("conta", e)
    SAVE_FAILED
}

/** Tira espaços, quebras de linha, tabs e hífens (como o serviço mostra a chave) e põe em maiúsculas, letra a letra. */
fun normalizeSecret(text: String): String = Base32.normalize(text)

private fun Char.isBase32() = this in 'A'..'Z' || this in '2'..'7'

/** O formulário de "Digitar chave" (frame 3.5). [secret] já vem de [normalizeSecret]. */
data class EnterKeyForm(
    val issuer: String = "",
    val label: String = "",
    val secret: String = "",
    val algorithm: HashAlgorithm = HashAlgorithm.SHA1,
    val digits: Int = 6,
    /** Período digitado, em segundos. */
    val period: String = "30",
) {
    private val key = secret.trimEnd('=')

    /** Motivo da chave não servir, ou null (também quando ainda está vazia). */
    val secretError: String?
        get() {
            val bad = key.indexOfFirst { !it.isBase32() }
            if (bad >= 0) {
                val where = when (bad) {
                    0 -> "no início"
                    key.lastIndex -> "no fim"
                    else -> "na posição ${bad + 1}"
                }
                return "O ${key[bad]} $where não existe em Base32. Use só letras A–Z e números 2–7."
            }
            return if (key.isNotEmpty() && Base32.decode(key).isEmpty()) "A chave é curta demais. Confira se copiou ela inteira." else null
        }

    private val periodSeconds: Int? get() = period.trim().toIntOrNull()?.takeIf { it in TotpParams.PERIODS }

    val periodError: String? get() = if (periodSeconds == null) "Use um período de 15 a 120 segundos." else null

    val canSave: Boolean get() = issuer.isNotBlank() && key.isNotEmpty() && secretError == null && periodError == null

    fun toParsed() = ParsedAccount(issuer.trim(), label.trim(), TotpParams(Base32.decode(key), algorithm, digits, periodSeconds!!))
}
