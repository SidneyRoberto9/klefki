package dev.sid.klefki.ui

import androidx.compose.ui.geometry.Rect
import dev.sid.klefki.cloud.CloudSync
import dev.sid.klefki.backup.ImportReport
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.screens.account.AccountState
import dev.sid.klefki.ui.screens.add.AddState
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.ui.screens.cloud.CloudState
import dev.sid.klefki.ui.screens.codes.CodesState
import dev.sid.klefki.ui.screens.computers.ComputersState
import dev.sid.klefki.ui.screens.groups.GroupsState
import dev.sid.klefki.ui.screens.lock.LockState
import dev.sid.klefki.ui.screens.request.RequestState
import dev.sid.klefki.ui.screens.settings.SettingsState
import dev.sid.klefki.vault.Diagnostics
import dev.sid.klefki.vault.LoadResult
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.plus

/** O recado quando o sistema não conseguiu confirmar a pessoa (falha do sensor, não um cancelamento). */
internal const val AUTH_FAILED = "Não foi possível confirmar que é você."

/** Maior ausência que um fluxo externo (ver [AppState.external]) segura sem bloquear: a maior opção de "Bloquear após". */
private val EXTERNAL_HOLD_MAX = 5.minutes

/**
 * Estado raiz do app: o cofre, a pilha de navegação e o estado da lista de códigos (que precisa viver
 * enquanto o app vive, para o relógio e a limpeza da área de transferência não morrerem ao trocar de tela).
 * [clock] devolve segundos desde a época. [windowFocused] é alimentado pela casca da plataforma.
 */
class AppState(
    val repo: VaultRepository,
    val platform: Platform,
    val clock: () -> Long,
    private val scope: CoroutineScope,
    windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
    /** A Activity pelo menos STARTED; sair dela bloqueia o app e a tela de bloqueio só pede a biometria com ela visível. */
    val visible: StateFlow<Boolean> = MutableStateFlow(true),
    millis: () -> Long = { clock() * 1_000 },
    start: Route = Route.Lock,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    constructor(
        platform: Platform,
        clock: () -> Long,
        scope: CoroutineScope,
        windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
        visible: StateFlow<Boolean> = MutableStateFlow(true),
        millis: () -> Long = { clock() * 1_000 },
        start: Route = Route.Lock,
        timeSource: TimeSource = TimeSource.Monotonic,
    ) : this(VaultRepository(platform.secureStore, clock), platform, clock, scope, windowFocused, visible, millis, start, timeSource)

    /** As últimas falhas (só o tipo e onde), para Ajustes › Sobre. */
    val diagnostics = Diagnostics(clock)

    private val _stack = MutableStateFlow(listOf(start))

    /** A pilha inteira, da raiz ao topo. */
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    /** A tela do topo da pilha. */
    val route: StateFlow<Route> = _stack.map { it.last() }.stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, start)

    val codes = CodesState(repo, platform, clock, scope, windowFocused, visible, millis)

    val groups = GroupsState(repo, diagnostics) { codes.pendingToast.value = it }

    /** Onde, na tela (raiz), está a linha da conta ou o cabeçalho do grupo com o menu aberto: o véu da folha deixa um vão nela (frames 4.1 e 1.8). */
    val litBounds = MutableStateFlow<Rect?>(null)

    val add = AddState(repo)

    val account = AccountState(repo, platform, diagnostics)

    val settings = SettingsState(repo, platform, clock)

    // O RequestHandler conta o tempo em milissegundos (como o `ts` do protocolo).
    private val requests = RequestHandler(repo, platform.relay, millis)

    /** Computadores pareados e o fluxo de parear. */
    val computers = ComputersState(repo, platform, requests, millis, onPaired = { pop() })

    /** O pedido de código de um computador: a folha abre sobre a lista (só se ela está no topo) e fecha voltando a ela. */
    val request = RequestState(
        repo, requests, scope, millis,
        onOpen = { (_stack.value.last() == Route.Codes).also { if (it) push(Route.Request) } },
        onClose = { if (_stack.value.last() == Route.Request) pop() },
    )

    /** A nuvem: envia em segundo plano e busca o que outro aparelho escreveu a cada desbloqueio. */
    val cloud = CloudSync(repo, platform.cloud, scope = scope, clockSeconds = clock, diagnostics = diagnostics)

    init {
        scope.launch { platform.networkAvailable.collect { cloud.onConnected() } }
    }

    /** Textos e recado das telas da nuvem (Ajustes › Nuvem). */
    val cloudUi = CloudState(platform, clock)

    // A confirmação que acabou de autorizar "Gerar código novo" vale para mostrar o código dele, uma vez só.
    private var codeConfirmed = false

    /** true uma única vez depois de [regenerateCloudCode]: a tela do código não pede a digital de novo. */
    fun consumeCodeConfirmation(): Boolean = codeConfirmed.also { codeConfirmed = false }

    /** "Gerar código novo" em andamento; as telas desligam as ações da nuvem enquanto isso. */
    val regeneratingCode = MutableStateFlow(false)

    /**
     * Gera o código novo no escopo do app, não no da tela: a troca de raiz não pode acabar sem que as palavras novas
     * apareçam, mesmo que a pessoa saia da tela no meio. Ao terminar abre o código; [onFailure] recebe a falha.
     */
    fun regenerateCloudCode(onFailure: (Exception) -> Unit) {
        if (!regeneratingCode.compareAndSet(false, true)) return
        scope.launch {
            try {
                if (!confirmCloudAction("Gerar código novo", "Confirme que é você para trocar o código de recuperação.")) return@launch
                cloud.regenerate()
                codeConfirmed = true
                push(Route.CloudCode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure(e)
            } finally {
                regeneratingCode.value = false
            }
        }
    }

    /** Contas lidas de um QR de exportação do Google Authenticator, à espera da tela de importação (que as consome). */
    var pendingImport: ImportReport? = null

    val lock = LockState(repo, platform, scope, onOpen = ::openCodes, onImport = { push(Route.Import) })

    private var fadeCodes = false

    private var hiddenAt: TimeMark? = null

    // Só a thread principal mexe aqui (a casca e as telas rodam nela), como no resto do estado.
    private var externalFlows = 0

    init {
        // Unconfined: o bloqueio roda dentro do próprio onStart, antes do primeiro quadro, então os códigos nunca piscam na volta.
        scope.launch(Dispatchers.Unconfined) { visible.collect(::onVisibility) }
    }

    // Bloquear após o tempo dos ajustes (frame 6.6; padrão 30 s), contado com relógio monotônico: mudar a hora do sistema não burla o bloqueio.
    // Um prompt aberto na tela de bloqueio nunca é derrubado: no Android 26-29 o PIN do aparelho é outra Activity,
    // que tira o app de vista e o devolve com a autenticação ainda em andamento.
    // Um fluxo externo aberto (seletor de arquivos, ver [external]) também segura o bloqueio, mas só até [EXTERNAL_HOLD_MAX]:
    // com "Imediatamente" (0 s) qualquer ida e volta bloquearia e o resultado do fluxo se perderia, e sem teto uma ausência
    // longa deixaria o cofre aberto na volta. O prompt da tela de bloqueio não tem teto: ele nunca mostra o cofre.
    private fun onVisibility(isVisible: Boolean) {
        if (!isVisible) {
            if (hiddenAt == null) hiddenAt = timeSource.markNow()
            return
        }
        val mark = hiddenAt ?: return
        hiddenAt = null
        val promptOpen = _stack.value.last() == Route.Lock && lock.prompting
        val lockAfter = repo.vault.value.settings.lockAfterSeconds.seconds
        val away = mark.elapsedNow()
        val externalHolds = externalFlows > 0 && away < EXTERNAL_HOLD_MAX
        if (away >= lockAfter && !promptOpen && !externalHolds) lockNow()
        if (_stack.value.last() == Route.Codes) {
            request.check()
            cloud.onReturned()
        }
    }

    /**
     * Roda [block] (um seletor de arquivos ou outra tela do sistema que tira o app de vista) sem que o app bloqueie ao
     * voltar, para o resultado chegar a quem o espera. Solto quando [block] termina, mesmo com exceção; a ausência de
     * [EXTERNAL_HOLD_MAX] ou mais bloqueia mesmo assim. Chame de uma corrotina da thread principal: o contador é um var simples.
     */
    suspend fun <T> external(block: suspend () -> T): T {
        externalFlows++
        try {
            return block()
        } finally {
            externalFlows--
        }
    }

    /**
     * Pede a digital (ou o PIN) antes de uma ação sensível. Sem bloqueio de tela no aparelho não há o que confirmar
     * ([AuthResult.NoDeviceCredential] segue como sucesso): negar tiraria do usuário o próprio backup.
     */
    suspend fun reauthenticate(title: String, subtitle: String): AuthResult {
        val auth = external { platform.biometric.authenticate(title, subtitle) }
        return if (auth == AuthResult.NoDeviceCredential) AuthResult.Success else auth
    }

    /** [reauthenticate] para as ações da nuvem: true = pode seguir; uma falha do sistema vira recado, cancelar fica em silêncio. */
    suspend fun confirmCloudAction(title: String, subtitle: String): Boolean {
        val auth = reauthenticate(title, subtitle)
        if (auth is AuthResult.Error) cloudUi.notice.value = AUTH_FAILED
        return auth == AuthResult.Success
    }

    /** Volta para a tela de bloqueio e esquece o que a tela de códigos mostrava (busca, linha copiada, aviso de grupo). */
    fun lockNow() {
        _stack.value = listOf(Route.Lock)
        lock.reset()
        codes.reset()
        groups.clearNotice()
        account.clear()
        request.reset()
        cloudUi.notice.value = null
        cloudUi.askAfterRestore.value = null
        codeConfirmed = false
        pendingImport = null
        add.clearBatch()
    }

    /** Troca a pilha por Códigos (com o fade de quando se desbloqueia). */
    internal fun openCodes() {
        fadeCodes = true
        codes.unhide()
        _stack.value = listOf(Route.Codes)
        request.check()
        cloud.onUnlocked()
    }

    /** true uma única vez depois de desbloquear: a lista entra em fade (frame 2.2, "Desbloqueado"). */
    fun consumeUnlockFade(): Boolean = fadeCodes.also { fadeCodes = false }

    // Com o bloqueio no topo só a importação de um cofre ilegível (Unavailable ou Corrupt) navega: um toque que chega
    // depois do bloqueio (corrotina de tela, atraso do sistema) não pode abrir uma tela do cofre por cima dele, e um
    // cofre de um app mais novo (UnsupportedVersion) nunca chega à troca. Dali em diante o topo já é a Importação, que
    // segue livre (inclusive para Ler QR e Restaurar da nuvem).
    private fun List<Route>.allows(r: Route) =
        last() != Route.Lock || (r == Route.Import && (repo.locked == LoadResult.Unavailable || repo.locked == LoadResult.Corrupt))

    /** Empurrar a rota que já está no topo (toque duplo) não faz nada. */
    fun push(r: Route) = _stack.update { if (it.last() == r || !it.allows(r)) it else it + r }

    /** Troca a tela do topo (a folha de escolha some e o Voltar da nova tela vai direto à lista). */
    fun replace(r: Route) = _stack.update { if (it.allows(r)) it.dropLast(1) + r else it }

    /** Desempilha até [r] ficar no topo; sem [r] na pilha não faz nada. */
    fun popTo(r: Route) = _stack.update { stack ->
        val i = stack.lastIndexOf(r)
        if (i < 0) stack else stack.take(i + 1)
    }

    /** Volta uma tela; false quando já está na raiz (a casca deixa o sistema tratar o Voltar). */
    fun pop(): Boolean {
        var popped = false
        _stack.update {
            popped = it.size > 1
            if (popped) it.dropLast(1) else it
        }
        return popped
    }
}
