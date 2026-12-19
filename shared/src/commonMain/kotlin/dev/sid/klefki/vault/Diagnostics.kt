package dev.sid.klefki.vault

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** The last few failures, newest first, in memory only: where it happened, what kind, when. Never a message or a secret. */
class Diagnostics(private val clock: () -> Long, private val keep: Int = 10) {
    data class Entry(val at: Long, val where: String, val failure: VaultFailure)

    private val entries = MutableStateFlow<List<Entry>>(emptyList())

    val recent: StateFlow<List<Entry>> = entries

    fun record(where: String, e: Throwable) {
        if (e is CancellationException) return
        entries.update { (listOf(Entry(clock(), where, VaultFailure.of(e))) + it).take(keep) }
    }
}
