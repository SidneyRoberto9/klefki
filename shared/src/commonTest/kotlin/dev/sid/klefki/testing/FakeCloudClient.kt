package dev.sid.klefki.testing

import dev.sid.klefki.cloud.CloudClient
import dev.sid.klefki.cloud.CloudException
import dev.sid.klefki.cloud.Remote
import dev.sid.klefki.cloud.VersionInfo
import kotlinx.coroutines.CompletableDeferred

/** A nuvem de mentira: as mesmas regras de versão do relay (`409`, `404`, `401`), em memória. [now] em segundos. */
class FakeCloudClient(var now: () -> Long = { 0L }) : CloudClient {
    class Stored(val token: String, val deleteToken: String, val versions: MutableList<Remote> = mutableListOf())

    val vaults = mutableMapOf<String, Stored>()

    /** Quantas chamadas chegaram, com ou sem falha. */
    var calls = 0
        private set

    /** O servidor de cada chamada que chegou, na ordem. */
    val servers = mutableListOf<String>()

    /** Quando não nulo, toda chamada lança (sem rede). */
    var failWith: Exception? = null

    /** Os vaultIds de cada `DELETE` que chegou, com ou sem falha. */
    val deleteCalls = mutableListOf<String>()

    /** Quando não nulo, só o `DELETE` lança. */
    var failDeleteWith: Exception? = null

    /** Quando não nulo, o `DELETE` espera por ele (o pedido fica no ar). */
    var deleteGate: CompletableDeferred<Unit>? = null

    /** Quando não nulo, o `GET` espera por ele (o pedido fica no ar). */
    var getGate: CompletableDeferred<Unit>? = null

    /** true = o `PUT` responde `507` (espaço cheio). */
    var full = false

    /** Todos os blobs que chegaram ao servidor, de todos os cofres. */
    val blobs get() = vaults.values.flatMap { v -> v.versions.map { it.blob } }

    private fun enter(server: String) {
        calls++
        servers += server
        failWith?.let { throw it }
    }

    private fun open(id: String, token: String): Stored? {
        val v = vaults[id] ?: return null
        if (v.token != token) throw CloudException(401)
        return v
    }

    override suspend fun put(server: String, id: String, token: String, ifMatch: Int, blob: String, deleteToken: String?): Int {
        enter(server)
        val v = vaults[id] ?: run {
            if (ifMatch != 0) throw CloudException(404)
            Stored(token, requireNotNull(deleteToken) { "creation needs a deleteToken" })
        }
        if (v.token != token) throw CloudException(401)
        val current = v.versions.lastOrNull()?.version ?: 0
        if (current != ifMatch) throw CloudException(409, current)
        if (full) throw CloudException(507)
        vaults[id] = v
        v.versions += Remote(current + 1, blob, now())
        return current + 1
    }

    override suspend fun get(server: String, id: String, token: String): Remote? {
        enter(server)
        getGate?.await()
        return open(id, token)?.versions?.lastOrNull()
    }

    override suspend fun versions(server: String, id: String, token: String): List<VersionInfo> {
        enter(server)
        val v = open(id, token) ?: throw CloudException(404)
        return v.versions.reversed().map { VersionInfo(it.version, it.createdAt) }
    }

    override suspend fun version(server: String, id: String, token: String, n: Int): Remote? {
        enter(server)
        return open(id, token)?.versions?.firstOrNull { it.version == n }
    }

    override suspend fun delete(server: String, id: String, deleteToken: String) {
        enter(server)
        deleteCalls += id
        deleteGate?.await()
        failDeleteWith?.let { throw it }
        val v = vaults[id] ?: throw CloudException(404)
        if (v.deleteToken != deleteToken) throw CloudException(401)
        vaults.remove(id)
    }
}
