package dev.sid.klefki.pairing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Pedido da extensão (slot req). */
@Serializable
data class RequestMsg(val t: String, val id: String, val o: String, val ts: Long)

/** Resposta do app (slot res): `t = "code"` com [c], ou `t = "reject"` com [r] ("nomatch", "expired" ou "ignored"). */
@Serializable
data class ResponseMsg(val t: String, val id: String, val c: String? = null, val r: String? = null, val ts: Long)

/** Corpo do slot pair; [m] é o selo de "klefki-pair" para a extensão confirmar a chave. */
@Serializable
data class PairMsg(val v: Int, val k: String, val n: String, val m: String)

object Messages {
    // explicitNulls = false: c e r ausentes saem do JSON, como na extensão. A ordem das propriedades é a do protocolo.
    val json = Json {
        explicitNulls = false
        ignoreUnknownKeys = true
    }
}
