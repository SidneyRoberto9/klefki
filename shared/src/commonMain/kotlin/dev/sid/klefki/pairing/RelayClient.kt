package dev.sid.klefki.pairing

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** O repasse respondeu com um status inesperado. Falhas de rede chegam como as exceções do próprio cliente HTTP. */
class RelayException(val status: Int) : Exception("relay answered HTTP $status")

/** O repasse HTTP (relay/README.md). Os blobs já chegam selados: aqui nada é legível. */
interface RelayClient {
    suspend fun put(relay: String, channel: String, slot: Slot, blob: String)

    /** null quando o slot está vazio (204), depois de esperar até [waitSeconds] (0..25). */
    suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String?

    suspend fun delete(relay: String, channel: String, slot: Slot)
}

class KtorRelayClient(http: HttpClient) : RelayClient {
    // O tempo limite de cada chamada é definido por pedido (espera + folga); o plugin precisa estar instalado.
    private val http = http.config { install(HttpTimeout) }

    private fun url(relay: String, channel: String, slot: Slot) = "${relay.trimEnd('/')}/v1/c/$channel/${slot.wire}"

    override suspend fun put(relay: String, channel: String, slot: Slot, blob: String) {
        val res = http.put(url(relay, channel, slot)) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("blob", blob) }.toString())
            timeout { requestTimeoutMillis = SLACK_MILLIS }
        }
        if (res.status.value != 204) throw RelayException(res.status.value)
    }

    override suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String? {
        val res = http.get("${url(relay, channel, slot)}?wait=$waitSeconds") {
            timeout { requestTimeoutMillis = waitSeconds * 1_000L + SLACK_MILLIS }
        }
        return when (res.status.value) {
            204 -> null
            200 -> Json.parseToJsonElement(res.bodyAsText()).jsonObject.getValue("blob").jsonPrimitive.content
            else -> throw RelayException(res.status.value)
        }
    }

    override suspend fun delete(relay: String, channel: String, slot: Slot) {
        val res = http.delete(url(relay, channel, slot)) { timeout { requestTimeoutMillis = SLACK_MILLIS } }
        if (res.status.value != 204) throw RelayException(res.status.value)
    }

    private companion object {
        const val SLACK_MILLIS = 10_000L
    }
}
