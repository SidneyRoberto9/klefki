package dev.sid.klefki.ui

import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.screens.codes.CodesState
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Estado raiz do app: o cofre, a pilha de navegação e o estado da lista de códigos (que precisa viver
 * enquanto o app vive, para o relógio e a limpeza da área de transferência não morrerem ao trocar de tela).
 * [clock] devolve segundos desde a época. [windowFocused] é alimentado pela casca da plataforma.
 */
class AppState(
    val repo: VaultRepository,
    val platform: Platform,
    val clock: () -> Long,
    scope: CoroutineScope,
    windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
    start: Route = Route.Codes,
) {
    constructor(
        platform: Platform,
        clock: () -> Long,
        scope: CoroutineScope,
        windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
    ) : this(VaultRepository(platform.secureStore, clock), platform, clock, scope, windowFocused)

    private val _stack = MutableStateFlow(listOf(start))
    private val _route = MutableStateFlow(start)

    /** A pilha inteira, da raiz ao topo. */
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    /** A tela do topo da pilha. */
    val route: StateFlow<Route> = _route.asStateFlow()

    val codes = CodesState(repo, platform, clock, scope, windowFocused)

    fun push(r: Route) = set(_stack.value + r)

    /** Volta uma tela; false quando já está na raiz (a casca deixa o sistema tratar o Voltar). */
    fun pop(): Boolean {
        if (_stack.value.size <= 1) return false
        set(_stack.value.dropLast(1))
        return true
    }

    private fun set(next: List<Route>) {
        _stack.value = next
        _route.value = next.last()
    }
}
