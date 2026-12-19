package dev.sid.klefki.backup

import dev.sid.klefki.model.params
import dev.sid.klefki.otpauth.OtpAuthError
import dev.sid.klefki.otpauth.OtpAuthUri
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

sealed class ImportError(message: String) : Exception(message) {
    data object EncryptedAegis : ImportError("Exporte do Aegis sem senha e tente de novo.")
    data object Encrypted2fas : ImportError("Exporte do 2FAS sem senha e tente de novo.")
    data object UnknownJson : ImportError("Não foi possível ler o arquivo. Formatos aceitos: .totp e .json.")
    data class BadLine(val lineNumber: Int) : ImportError("Não foi possível ler a linha $lineNumber.")
    data object BadMigration : ImportError("Não foi possível ler o QR de exportação do Google Authenticator.")
    data object Empty : ImportError("Nenhuma conta TOTP encontrada.")
}

sealed interface ImportSource {
    class KlefkiBackup(val bytes: ByteArray, val password: String) : ImportSource
    class Json(val bytes: ByteArray) : ImportSource
    data class OtpAuthList(val text: String) : ImportSource
    data class GoogleMigration(val uri: String) : ImportSource
}

/** Uma entrada da origem que não entrou: [label] a identifica, [reason] diz por quê (já em pt-BR, curto). */
data class Skipped(val label: String, val reason: String)

/** Este é o QR [index] (a partir de 1) de [size] do mesmo lote do Google Authenticator. */
data class Batch(val index: Int, val size: Int)

/** O que a origem trouxe: as contas lidas, o que ficou de fora com o motivo e, no Google, o lote (só quando tem mais de um QR). */
data class ImportReport(val accounts: List<ParsedAccount>, val skipped: List<Skipped> = emptyList(), val batch: Batch? = null, val batchId: Long = 0)

private const val UNNAMED = "Conta sem nome"

private class Reject(val reason: String) : Exception(reason)

internal fun rejected(reason: String): Nothing = throw Reject(reason)

internal fun hotpRejected(): Nothing = rejected("HOTP não é suportado")

internal fun secretRejected(empty: Boolean): Nothing = rejected(if (empty) "sem chave secreta" else "chave secreta inválida")

internal fun digitsRejected(digits: Int?): Nothing = rejected(if (digits == null) "número de dígitos inválido" else if (digits == 1) "1 dígito não é suportado" else "$digits dígitos não são suportados")

internal fun periodRejected(seconds: Int?): Nothing = rejected(if (seconds == null) "período inválido" else "período de $seconds s não é suportado")

internal fun algorithmRejected(name: String?): Nothing = rejected(if (name == null) "algoritmo inválido" else "algoritmo $name não é suportado")

internal fun skippedLabel(issuer: String, label: String): String =
    listOf(issuer.trim(), label.trim()).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { UNNAMED }

/** Junta o que entrou e o que ficou de fora, entrada por entrada. */
internal class ReportBuilder {
    private val accounts = ArrayList<ParsedAccount>()
    private val skipped = ArrayList<Skipped>()

    fun take(label: String, read: () -> ParsedAccount) {
        try {
            accounts += read()
        } catch (e: Reject) {
            skipped += Skipped(label, e.reason)
        }
    }

    fun skip(label: String, reason: String) {
        skipped += Skipped(label, reason)
    }

    fun build(batch: Batch? = null, batchId: Long = 0) = ImportReport(accounts, skipped, batch, batchId)
}

object Importers {
    suspend fun read(source: ImportSource): Result<ImportReport> {
        val result = try {
            when (source) {
                is ImportSource.KlefkiBackup -> BackupFile.read(source.bytes, source.password).map { vault ->
                    ReportBuilder().also { out ->
                        vault.accounts.forEach { a ->
                            out.take(skippedLabel(a.issuer, a.label)) {
                                val params = try {
                                    a.params()
                                } catch (e: Exception) {
                                    secretRejected(empty = false)
                                }
                                ParsedAccount(a.issuer, a.label, params, a.nickname)
                            }
                        }
                    }.build()
                }
                is ImportSource.Json -> runCatching { json(source.bytes) }
                is ImportSource.OtpAuthList -> runCatching { otpAuthList(source.text) }
                is ImportSource.GoogleMigration -> runCatching { GoogleMigration.parse(source.uri) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        return result.mapCatching { if (it.accounts.isEmpty() && it.skipped.isEmpty()) throw ImportError.Empty else it }
    }

    private fun otpAuthList(text: String): ImportReport {
        val out = ReportBuilder()
        var recognized = false
        var firstBad = 0
        text.lines().withIndex().forEach { (i, raw) ->
            val line = raw.trim { it.isWhitespace() || it == '﻿' }
            if (line.isEmpty()) return@forEach
            if (line.startsWith("otpauth://", ignoreCase = true)) recognized = true else if (firstBad == 0) firstBad = i + 1
            val path = line.substringAfter("://", "").substringAfter('/', "").substringBefore('?')
            val label = GoogleMigration.percentDecode(path).replaceFirst(":", " · ").trim().ifEmpty { "Linha ${i + 1}" }
            out.take(label) {
                OtpAuthUri.parse(line).getOrElse { error ->
                    when (error) {
                        is OtpAuthError.Hotp -> hotpRejected()
                        is OtpAuthError.MissingSecret -> secretRejected(empty = true)
                        is OtpAuthError.BadSecret -> secretRejected(empty = false)
                        is OtpAuthError.BadParameter -> {
                            val value = Regex("[?&]${error.name}=([^&#]*)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)
                            when (error.name) {
                                "digits" -> digitsRejected(value?.toIntOrNull())
                                "period" -> periodRejected(value?.toIntOrNull())
                                else -> algorithmRejected(value?.uppercase())
                            }
                        }
                        else -> rejected("formato não reconhecido")
                    }
                }
            }
        }
        // Nenhuma linha é otpauth://: não é um formato conhecido, então o erro de antes continua (não uma prévia vazia).
        if (!recognized && firstBad > 0) throw ImportError.BadLine(firstBad)
        return out.build()
    }

    private fun json(bytes: ByteArray): ImportReport {
        val root = try {
            Json.parseToJsonElement(bytes.decodeToString().removePrefix("\uFEFF")) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw ImportError.UnknownJson
        return when {
            "db" in root -> aegis(root["db"])
            "servicesEncrypted" in root -> throw ImportError.Encrypted2fas
            "services" in root -> twoFas(root["services"])
            else -> throw ImportError.UnknownJson
        }
    }

    private fun aegis(db: JsonElement?): ImportReport {
        if (db is JsonPrimitive && db.isString) throw ImportError.EncryptedAegis
        val entries = (db as? JsonObject)?.get("entries") as? JsonArray ?: throw ImportError.UnknownJson
        val out = ReportBuilder()
        entries.forEachIndexed { i, e ->
            val o = e as? JsonObject ?: return@forEachIndexed out.skip("Entrada ${i + 1}", "formato não reconhecido")
            val issuer = o.str("issuer").orEmpty()
            val name = o.str("name").orEmpty()
            out.take(skippedLabel(issuer, name)) {
                rejectType(o.str("type"), "totp")
                val info = o["info"] as? JsonObject ?: secretRejected(empty = true)
                ParsedAccount(issuer, name, params(info.str("secret"), info, "algo"))
            }
        }
        return out.build()
    }

    private fun twoFas(services: JsonElement?): ImportReport {
        val list = services as? JsonArray ?: throw ImportError.UnknownJson
        val out = ReportBuilder()
        list.forEachIndexed { i, e ->
            val o = e as? JsonObject ?: return@forEachIndexed out.skip("Entrada ${i + 1}", "formato não reconhecido")
            val otp = o["otp"] as? JsonObject
            val issuer = otp?.str("issuer")?.takeIf { it.isNotBlank() } ?: o.str("name").orEmpty()
            val account = otp?.str("account").orEmpty()
            out.take(skippedLabel(issuer, account)) {
                otp?.str("tokenType")?.let { rejectType(it, "totp") }
                ParsedAccount(issuer, account, params(o.str("secret"), otp ?: JsonObject(emptyMap()), "algorithm"))
            }
        }
        return out.build()
    }

    private fun rejectType(type: String?, supported: String) {
        when (type?.lowercase()) {
            supported -> Unit
            "hotp" -> hotpRejected()
            "steam" -> rejected("Steam não é suportado")
            else -> rejected(if (type == null) "tipo não reconhecido" else "tipo ${type.uppercase()} não é suportado")
        }
    }

    // Absent or null fields fall back to defaults; present but unsupported ones reject the entry.
    private fun params(secret: String?, o: JsonObject, algorithmKey: String): TotpParams {
        val bytes = try {
            Base32.decode(secret.orEmpty())
        } catch (e: IllegalArgumentException) {
            secretRejected(empty = false)
        }
        if (bytes.isEmpty()) secretRejected(empty = true)
        val algorithm = if (o.has(algorithmKey)) {
            val name = o.str(algorithmKey)?.uppercase()
            HashAlgorithm.entries.firstOrNull { it.name == name } ?: algorithmRejected(name)
        } else {
            HashAlgorithm.SHA1
        }
        val digits = if (o.has("digits")) o.int("digits").let { d -> if (d != null && d in TotpParams.DIGITS) d else digitsRejected(d) } else 6
        val period = if (o.has("period")) o.int("period").let { p -> if (p != null && p in TotpParams.PERIODS) p else periodRejected(p) } else 30
        return TotpParams(bytes, algorithm, digits, period)
    }

    private fun JsonObject.has(key: String) = this[key].let { it != null && it !is JsonNull }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}
