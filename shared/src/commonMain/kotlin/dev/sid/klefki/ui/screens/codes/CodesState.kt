package dev.sid.klefki.ui.screens.codes

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.params
import dev.sid.klefki.platform.PendingClear
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.Totp
import dev.sid.klefki.totp.TotpGenerator
import dev.sid.klefki.ui.components.COPIED_MILLIS
import dev.sid.klefki.ui.screens.groups.GroupSuggestion
import dev.sid.klefki.ui.screens.groups.groupSuggestion
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

sealed interface CodesItem {
    val key: String

    /**
     * [code] é null quando o segredo da conta não gera código (a Task 7 mostra "Chave inválida"). Sem os segundos
     * restantes de propósito: eles mudam a cada segundo e a linha os lê do relógio ([CodesState.tick]), então a
     * lista fica igual entre as viradas de período.
     */
    data class Row(
        val account: Account,
        val code: String?,
        val copied: Boolean,
        val inSingleServiceGroup: Boolean = false,
        val inGroup: Boolean = false,
    ) : CodesItem {
        override val key get() = account.id
    }

    /**
     * Cabeçalho de grupo: de propósito sem código nem tempo (grupo fechado não pisca quando os códigos
     * expiram). [matched] != null na busca ("3 de 5"); [singleIssuer] != null = grupo de um serviço só.
     * Na busca [group] vem aberto, mesmo que esteja fechado no cofre.
     */
    data class Header(val group: Group, val count: Int, val matched: Int?, val singleIssuer: String?) : CodesItem {
        override val key get() = "group:${group.id}"
    }
}

/**
 * [clock] em segundos desde a época; [millis] é a mesma hora em milissegundos e só serve para o relógio
 * acordar na virada do segundo. [windowFocused] controla a limpeza da área de transferência; [visible]
 * (Activity pelo menos STARTED) liga e desliga o relógio, que não anda com o app fora da tela.
 */
class CodesState(
    private val repo: VaultRepository,
    private val platform: Platform,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    private val windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
    private val visible: StateFlow<Boolean> = MutableStateFlow(true),
    private val millis: () -> Long = { clock() * 1_000 },
) {
    val query = MutableStateFlow("")

    /** A busca aberta vive aqui (e não na tela) para sobreviver a ir e voltar de outra tela. */
    val searching = MutableStateFlow(false)

    /** Segundos desde a época, uma vez por segundo enquanto a Activity está visível; a lista de códigos e o relógio das linhas o coletam. */
    val tick: Flow<Long> = visible.flatMapLatest { isVisible ->
        if (!isVisible) emptyFlow() else flow {
            while (true) {
                emit(clock())
                delay(1_000 - millis() % 1_000)
            }
        }
    }.onStart { emit(clock()) }

    /** Bloqueado: [items] fica vazio, sem códigos derivados na memória. [AppState.openCodes] volta a liberar. */
    private val hidden = MutableStateFlow(false)

    private val copiedId = MutableStateFlow<String?>(null)
    private val cache = HashMap<String, Cached>()
    private val toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private var copyJob: Job? = null
    private var waitJob: Job? = null
    private var clearJob: Job? = null

    /** Recados passageiros ("Código copiado", só antes do Android 13, que já confirma sozinho). */
    val snackbars: SharedFlow<String> = toasts

    /**
     * Recado deixado por outra tela para a lista mostrar quando voltar ("GitHub adicionada"): sem a lista
     * composta não há quem escute [snackbars], então ele espera aqui até ser mostrado.
     */
    val pendingToast: StateFlow<String?> get() = _pendingToast

    private val _pendingToast = MutableStateFlow<String?>(null)

    /** Deixa [text] para a lista mostrar quando voltar a ser composta. */
    fun postToast(text: String) {
        _pendingToast.value = text
    }

    /** A lista mostrou o recado deixado: ele sai da espera. */
    fun consumeToast() {
        _pendingToast.value = null
    }

    /** Id da conta que a lista deve rolar até mostrar quando voltar (conta nova, [pendingToast] vem junto). */
    val reveal = MutableStateFlow<String?>(null)

    val accountCount: StateFlow<Int> =
        repo.vault.map { it.accounts.size }.stateIn(scope, SharingStarted.Eagerly, repo.vault.value.accounts.size)

    val items: StateFlow<List<CodesItem>> = combine(
        repo.vault,
        tick,
        query,
        copiedId,
        hidden,
    ) { vault, now, query, copied, isHidden ->
        if (isHidden) {
            cache.clear()
            return@combine emptyList()
        }
        val ids = vault.accounts.mapTo(HashSet()) { it.id }
        cache.keys.retainAll(ids)
        val needle = query.fold()
        val searching = needle.isNotEmpty()
        fun row(a: Account, single: Boolean, grouped: Boolean) =
            CodesItem.Row(a, cachedCode(a, now), a.id == copied, single, grouped)
        val (pinned, rest) = vault.accounts.partition { it.pinned }
        val byGroup = rest.groupBy { it.groupId }
        val out = ArrayList<CodesItem>()
        // Fixadas no topo, fora do grupo; depois os grupos na ordem do cofre; depois as contas soltas (inclui as de um
        // grupo que não existe mais). Dentro de cada parte, a ordem manual.
        pinned.filter { !searching || it.matches(needle) }.mapTo(out) { row(it, false, false) }
        for (g in vault.groups) {
            val members = byGroup[g.id].orEmpty()
            val shown = if (searching) members.filter { it.matches(needle) } else members
            if (searching && shown.isEmpty()) continue
            val single = isSingleService(members.map { it.issuer })
            val open = g.expanded || searching
            out += CodesItem.Header(g.copy(expanded = open), members.size, if (searching) shown.size else null, if (single) members.first().issuer else null)
            if (open) shown.mapTo(out) { row(it, single, true) }
        }
        val groupIds = vault.groups.mapTo(HashSet()) { it.id }
        rest
            .filter { it.groupId == null || it.groupId !in groupIds }
            .filter { !searching || it.matches(needle) }
            .mapTo(out) { row(it, false, false) }
        out
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), emptyList())

    // A dispensa fica nas preferências locais, não no cofre: o cofre é sincronizado e tem formato fixo.
    private val reminderDismissedAt = MutableStateFlow(platform.localPrefs.getLong(BACKUP_REMINDER_KEY))

    /** Lembrete de backup (BACKUP-004): vale enquanto não há nuvem nem backup recente e não foi dispensado. */
    val backupReminder: StateFlow<Boolean> = combine(repo.vault, reminderDismissedAt) { vault, dismissed ->
        backupReminderDue(vault, dismissed, clock())
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    fun dismissBackupReminder() {
        val now = clock()
        platform.localPrefs.putLong(BACKUP_REMINDER_KEY, now)
        reminderDismissedAt.value = now
    }

    /** Texto do aviso de relógio (TOTP-002), ou null quando o relógio está bem ou não foi possível medir. */
    val clockWarning = MutableStateFlow<String?>(null)
    private var clockDismissed = false

    /** Dispensa o aviso de relógio até o app ser reaberto. */
    fun dismissClockWarning() {
        clockDismissed = true
        clockWarning.value = null
    }

    // Fora da thread principal: a leitura da hora de rede passa pelo sistema. Antes do Android 13 não há hora de rede;
    // então vale o ajuste "hora automática" do sistema.
    suspend fun checkClock() {
        val offset = withContext(Dispatchers.Default) {
            try {
                platform.networkTime.offsetSeconds()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        clockWarning.value = when {
            clockDismissed -> null
            offset != null && abs(offset) > CLOCK_WARN_SECONDS -> {
                val side = if (offset > 0) "atrasado" else "adiantado"
                "O relógio do aparelho está $side em ${abs(offset)} s. Os códigos podem ser recusados."
            }
            offset == null && !platform.isAndroid13OrNewer && platform.clockSettings.autoTimeEnabled() == false ->
                "A hora automática está desligada. Se o relógio errar, os códigos serão recusados."
            else -> null
        }
    }

    fun openDateSettings() = platform.clockSettings.openDateSettings()

    val suggestion: StateFlow<GroupSuggestion?> =
        repo.vault.map(::groupSuggestion).stateIn(scope, SharingStarted.Eagerly, groupSuggestion(repo.vault.value))

    init {
        // Ao voltar ao app (visível e com foco) a limpeza vencida em segundo plano roda.
        scope.launch { combine(windowFocused, visible) { f, v -> f && v }.collect { if (it) clearIfDue() } }
        // Uma limpeza que a Activity anterior deixou marcada (ela foi destruída) segue valendo para o prazo que falta.
        platform.clipboard.pendingClear?.let { waitToClear(it.deadline - clock()) }
    }

    fun openSearch() {
        searching.value = true
    }

    fun closeSearch() {
        searching.value = false
        query.value = ""
    }

    /** Desbloqueio: [items] volta a mostrar a lista. */
    fun unhide() {
        hidden.value = false
    }

    /** Bloqueio: esquece o que estava na tela (busca, linha copiada). A limpeza pendente da área de transferência continua. */
    fun reset() {
        hidden.value = true
        cache.clear()
        closeSearch()
        copyJob?.cancel()
        waitJob?.cancel()
        copiedId.value = null
        consumeToast()
        reveal.value = null
    }

    fun copy(id: String) {
        val account = repo.vault.value.accounts.firstOrNull { it.id == id } ?: return
        waitJob?.cancel()
        val left = secondsLeftIn(account.periodSeconds, clock())
        if (account.periodSeconds > 0 && left <= COPY_WAIT_SECONDS) {
            waitJob = scope.launch {
                delay(left * 1_000L - millis() % 1_000)
                copyNow(id)
            }
            return
        }
        copyNow(id)
    }

    private fun copyNow(id: String) {
        val account = repo.vault.value.accounts.firstOrNull { it.id == id } ?: return
        val now = clock()
        val code = runCatching { Totp.code(account.params(), now) }.getOrNull() ?: return
        platform.clipboard.copySensitive(code)
        copiedId.value = id
        copyJob?.cancel()
        copyJob = scope.launch {
            delay(COPIED_MILLIS)
            copiedId.value = null
        }
        if (!platform.isAndroid13OrNewer) toasts.tryEmit("Código copiado")
        scheduleClear(code, now)
    }

    /** Copia o segredo Base32 da conta (tela "Mostrar segredo"); a área de transferência é limpa como a dos códigos. */
    fun copySecret(secret: String): String {
        platform.clipboard.copySensitive(secret)
        scheduleClear(secret, clock())
        val seconds = repo.vault.value.settings.clipboardClearSeconds
        return if (seconds > 0) {
            "Segredo copiado. Cole e depois limpe a área de transferência. O Klefki também tenta limpar quando você voltar a ele."
        } else {
            "Segredo copiado. A limpeza automática da área de transferência está desligada."
        }
    }

    // Só limpa com a janela em foco (no Android 10+ fora de foco a leitura da área vem vazia). Se o prazo
    // vence em segundo plano, a limpeza fica pendente e roda quando o foco volta.
    private fun scheduleClear(code: String, now: Long) {
        val seconds = repo.vault.value.settings.clipboardClearSeconds
        clearJob?.cancel()
        platform.clipboard.pendingClear = null
        if (seconds <= 0) return
        platform.clipboard.pendingClear = PendingClear(code, now + seconds)
        waitToClear(seconds.toLong())
    }

    private fun waitToClear(seconds: Long) {
        clearJob?.cancel()
        clearJob = scope.launch {
            delay(seconds.coerceAtLeast(0) * 1_000L)
            if (windowFocused.value) clearPending()
        }
    }

    private fun clearIfDue() {
        if (platform.clipboard.pendingClear?.let { clock() >= it.deadline } == true) clearPending()
    }

    private fun clearPending() {
        val pending = platform.clipboard.pendingClear ?: return
        platform.clipboard.pendingClear = null
        platform.clipboard.clearIfStill(pending.code)
    }

    // Recalcula o código só quando a janela do período mudou (ou a conta mudou de segredo/parâmetros).
    private fun cachedCode(a: Account, now: Long): String? {
        val key = ParamsKey(a.secretBase32, a.algorithm, a.digits, a.periodSeconds)
        val window = if (a.periodSeconds > 0) now / a.periodSeconds else -1L
        val hit = cache[a.id]
        if (hit != null && hit.key == key && hit.window == window) return hit.code
        // A chave HMAC decodificada fica com a conta: na virada do período só se assina de novo.
        val generator = hit?.takeIf { it.key == key }?.generator ?: runCatching { TotpGenerator(a.params()) }.getOrNull()
        val code = generator?.let { runCatching { it.code(now) }.getOrNull() }
        cache[a.id] = Cached(key, generator, window, code)
        return code
    }

    /** A hora agora, em segundos: o ponto de partida do relógio das linhas antes do primeiro [tick]. */
    fun clockSeconds(): Long = clock()

    private data class ParamsKey(val secret: String, val algorithm: HashAlgorithm, val digits: Int, val period: Int)

    private class Cached(val key: ParamsKey, val generator: TotpGenerator?, val window: Long, val code: String?)
}

/** Segundos até a conta de período [period] trocar de código; 0 para uma conta sem período. */
internal fun secondsLeftIn(period: Int, now: Long): Int = if (period > 0) period - (now % period).toInt() else 0

internal fun backupReminderDue(vault: Vault, dismissedAt: Long?, now: Long): Boolean {
    if (vault.accounts.isEmpty() || vault.cloud?.enabled == true) return false
    fun recent(at: Long?) = at != null && now - at < REMINDER_SECONDS
    return !recent(vault.settings.lastBackupAt) && !recent(dismissedAt)
}

internal const val BACKUP_REMINDER_KEY = "backupReminderDismissedAt"
private const val REMINDER_SECONDS = 30 * 86_400L
private const val CLOCK_WARN_SECONDS = 30

// Com tão pouco tempo no código o serviço o recusaria: espera a virada e copia o próximo.
private const val COPY_WAIT_SECONDS = 3

private fun Account.matches(needle: String) =
    issuer.fold().contains(needle) || label.fold().contains(needle) || nickname.orEmpty().fold().contains(needle)

/** Todas as contas são do mesmo serviço (ignora caixa e acento): o grupo mostra o logo dele em vez de uma pasta. */
internal fun isSingleService(issuers: List<String>): Boolean = issuers.map { it.fold() }.distinct().size == 1

private const val ACCENTED = "àáâãäåçèéêëìíîïñòóôõöùúûüýÿ"
private const val PLAIN = "aaaaaaceeeeiiiinooooouuuuyy"

// Sem caixa e sem acentos do latim (cobre pt-BR e o resto do latim-1); o resto passa como está.
internal fun String.fold(): String = lowercase().map { c ->
    val i = ACCENTED.indexOf(c)
    if (i >= 0) PLAIN[i] else c
}.joinToString("").trim()
