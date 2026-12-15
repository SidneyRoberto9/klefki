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

object Importers {
    suspend fun read(source: ImportSource): Result<List<ParsedAccount>> {
        val result = try {
            when (source) {
                is ImportSource.KlefkiBackup -> BackupFile.read(source.bytes, source.password).map { vault ->
                    vault.accounts.mapNotNull { a ->
                        runCatching { a.params() }.getOrNull()?.let { ParsedAccount(a.issuer, a.label, it, a.nickname) }
                    }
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
        return result.mapCatching { if (it.isEmpty()) throw ImportError.Empty else it }
    }

    private fun otpAuthList(text: String): List<ParsedAccount> = text.lines().withIndex().mapNotNull { (i, raw) ->
        val line = raw.trim { it.isWhitespace() || it == '﻿' }
        if (line.isEmpty()) {
            null
        } else {
            OtpAuthUri.parse(line).getOrElse { if (it is OtpAuthError.Hotp) null else throw ImportError.BadLine(i + 1) }
        }
    }

    private fun json(bytes: ByteArray): List<ParsedAccount> {
        val root = try {
            Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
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

    private fun aegis(db: JsonElement?): List<ParsedAccount> {
        if (db is JsonPrimitive && db.isString) throw ImportError.EncryptedAegis
        val entries = (db as? JsonObject)?.get("entries") as? JsonArray ?: throw ImportError.UnknownJson
        return entries.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            if (o.str("type")?.lowercase() != "totp") return@mapNotNull null
            val info = o["info"] as? JsonObject ?: return@mapNotNull null
            val params = params(info.str("secret"), info, "algo") ?: return@mapNotNull null
            ParsedAccount(o.str("issuer").orEmpty(), o.str("name").orEmpty(), params)
        }
    }

    private fun twoFas(services: JsonElement?): List<ParsedAccount> {
        val list = services as? JsonArray ?: throw ImportError.UnknownJson
        return list.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val otp = o["otp"] as? JsonObject
            val type = otp?.str("tokenType")
            if (type != null && type != "TOTP") return@mapNotNull null
            val params = params(o.str("secret"), otp ?: JsonObject(emptyMap()), "algorithm") ?: return@mapNotNull null
            val issuer = otp?.str("issuer")?.takeIf { it.isNotBlank() } ?: o.str("name").orEmpty()
            ParsedAccount(issuer, otp?.str("account").orEmpty(), params)
        }
    }

    // Absent or null fields fall back to defaults; present but unsupported ones reject the entry.
    private fun params(secret: String?, o: JsonObject, algorithmKey: String): TotpParams? {
        val bytes = try {
            Base32.decode(secret.orEmpty())
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (bytes.isEmpty()) return null
        val algorithm = if (o.has(algorithmKey)) {
            HashAlgorithm.entries.firstOrNull { it.name == o.str(algorithmKey)?.uppercase() } ?: return null
        } else {
            HashAlgorithm.SHA1
        }
        val digits = if (o.has("digits")) o.int("digits") ?: return null else 6
        val period = if (o.has("period")) o.int("period") ?: return null else 30
        if (digits != 6 && digits != 8) return null
        if (period != 30 && period != 60) return null
        return TotpParams(bytes, algorithm, digits, period)
    }

    private fun JsonObject.has(key: String) = this[key].let { it != null && it !is JsonNull }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}
