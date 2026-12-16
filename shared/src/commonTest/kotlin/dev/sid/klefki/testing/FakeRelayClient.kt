package dev.sid.klefki.testing

import dev.sid.klefki.pairing.RelayClient
import dev.sid.klefki.pairing.Slot

/** O repasse de mentira: slots em memória, com falha e "extensão que lê o slot pair" ligáveis pelo teste. */
class FakeRelayClient : RelayClient {
    val slots = mutableMapOf<Pair<String, Slot>, String>()

    /** Quantas chamadas (put, get, delete) chegaram, com ou sem falha. */
    var calls = 0
        private set

    /** Quando não nulo, toda chamada lança (repasse fora do ar, sem rede). */
    var failWith: Exception? = null

    /** true = a extensão consome o slot pair assim que o app o grava (o pareamento conclui). */
    var extensionConsumesPair = false

    override suspend fun put(relay: String, channel: String, slot: Slot, blob: String) {
        calls++
        failWith?.let { throw it }
        if (slot == Slot.PAIR && extensionConsumesPair) return
        slots[channel to slot] = blob
    }

    override suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String? {
        calls++
        failWith?.let { throw it }
        return slots[channel to slot]
    }

    override suspend fun delete(relay: String, channel: String, slot: Slot) {
        calls++
        failWith?.let { throw it }
        slots.remove(channel to slot)
    }
}
