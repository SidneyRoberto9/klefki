package dev.sid.klefki.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus

/**
 * A pilha de telas. [allowedOverLock] diz quais rotas podem ser abertas com o bloqueio no topo: um toque que chega
 * depois do bloqueio (corrotina de tela, atraso do sistema) não pode abrir uma tela do cofre por cima dele.
 */
class Navigator(start: Route, scope: CoroutineScope, private val allowedOverLock: (Route) -> Boolean) {
    private val _stack = MutableStateFlow(listOf(start))

    /** A pilha inteira, da raiz ao topo. */
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    /** A tela do topo da pilha. */
    val route: StateFlow<Route> = _stack.map { it.last() }.stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, start)

    val top: Route get() = _stack.value.last()

    private fun List<Route>.allows(r: Route) = last() != Route.Lock || allowedOverLock(r)

    /** Troca a pilha inteira por [r] (bloquear, desbloquear). */
    fun resetTo(r: Route) {
        _stack.value = listOf(r)
    }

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
