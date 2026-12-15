package dev.sid.klefki.ui

import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.screens.codes.CodesState
import dev.sid.klefki.ui.screens.groups.GroupsState
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus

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
    visible: StateFlow<Boolean> = MutableStateFlow(true),
    millis: () -> Long = { clock() * 1_000 },
    start: Route = Route.Codes,
) {
    constructor(
        platform: Platform,
        clock: () -> Long,
        scope: CoroutineScope,
        windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
        visible: StateFlow<Boolean> = MutableStateFlow(true),
        millis: () -> Long = { clock() * 1_000 },
    ) : this(VaultRepository(platform.secureStore, clock), platform, clock, scope, windowFocused, visible, millis)

    private val _stack = MutableStateFlow(listOf(start))

    /** A pilha inteira, da raiz ao topo. */
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    /** A tela do topo da pilha. */
    val route: StateFlow<Route> = _stack.map { it.last() }.stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, start)

    val codes = CodesState(repo, platform, clock, scope, windowFocused, visible, millis)

    val groups = GroupsState(repo)

    /** Empurrar a rota que já está no topo (toque duplo) não faz nada. */
    fun push(r: Route) = _stack.update { if (it.last() == r) it else it + r }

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
