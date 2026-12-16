package dev.sid.klefki.cloud

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** O servidor da nuvem no app (o mesmo do repasse). */
const val DEFAULT_CLOUD_SERVER = "https://relay.naofoibugfoifeature.com.br"

/** Uma versão guardada. [createdAt] em segundos (o servidor manda milissegundos; o cliente converte). */
data class Remote(val version: Int, val blob: String, val createdAt: Long)

/** [createdAt] em segundos. */
data class VersionInfo(val version: Int, val createdAt: Long)

/** A nuvem respondeu com um status inesperado; num `409`, [current] é a versão que ela tem. Falha de rede chega como a exceção do cliente HTTP. */
class CloudException(val status: Int, val current: Int? = null) : Exception("cloud answered HTTP $status")

/** As rotas `/v1/vault/{id}` do relay (relay/README.md). Os tokens vão como estão; o servidor guarda só o hash. */
interface CloudClient {
    /** Grava [blob] como a versão `ifMatch + 1` e a devolve. Criação: `ifMatch = 0` com [deleteToken]. */
    suspend fun put(server: String, id: String, token: String, ifMatch: Int, blob: String, deleteToken: String? = null): Int

    /** A versão mais nova; null quando o cofre não existe. */
    suspend fun get(server: String, id: String, token: String): Remote?

    /** Da mais nova para a mais antiga. */
    suspend fun versions(server: String, id: String, token: String): List<VersionInfo>

    suspend fun version(server: String, id: String, token: String, n: Int): Remote?

    suspend fun delete(server: String, id: String, deleteToken: String)
}

class KtorCloudClient(http: HttpClient) : CloudClient {
    private val http = http.config { install(HttpTimeout) { requestTimeoutMillis = 30_000 } }

    private fun url(server: String, id: String) = "${server.trimEnd('/')}/v1/vault/$id"

    override suspend fun put(server: String, id: String, token: String, ifMatch: Int, blob: String, deleteToken: String?): Int {
        val res = http.put(url(server, id)) {
            bearerAuth(token)
            header(HttpHeaders.IfMatch, ifMatch.toString())
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("blob", blob)
                    if (deleteToken != null) put("deleteToken", deleteToken)
                }.toString(),
            )
        }
        return when (res.status.value) {
            200 -> res.json().int("version")
            409 -> throw CloudException(409, runCatching { res.json().int("version") }.getOrNull())
            else -> throw CloudException(res.status.value)
        }
    }

    override suspend fun get(server: String, id: String, token: String) = remote(http.get(url(server, id)) { bearerAuth(token) })

    override suspend fun version(server: String, id: String, token: String, n: Int) =
        remote(http.get("${url(server, id)}/versions/$n") { bearerAuth(token) })

    override suspend fun versions(server: String, id: String, token: String): List<VersionInfo> {
        val res = http.get("${url(server, id)}/versions") { bearerAuth(token) }
        if (res.status.value != 200) throw CloudException(res.status.value)
        return res.json().getValue("versions").jsonArray.map {
            val o = it.jsonObject
            VersionInfo(o.int("version"), o.getValue("createdAt").jsonPrimitive.long / 1_000)
        }
    }

    override suspend fun delete(server: String, id: String, deleteToken: String) {
        val res = http.delete(url(server, id)) { bearerAuth(deleteToken) }
        if (res.status.value != 204) throw CloudException(res.status.value)
    }

    private suspend fun remote(res: HttpResponse): Remote? = when (res.status.value) {
        404 -> null
        200 -> res.json().let {
            Remote(it.int("version"), it.getValue("blob").jsonPrimitive.content, it.getValue("createdAt").jsonPrimitive.long / 1_000)
        }
        else -> throw CloudException(res.status.value)
    }

    private suspend fun HttpResponse.json() = Json.parseToJsonElement(bodyAsText()).jsonObject

    private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.int
}
