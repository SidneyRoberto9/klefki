package dev.sid.klefki.backup

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.vault.VaultCodec
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BackupFileTest {
    private val vault = Vault(groups = listOf(Group("g1", "Trabalho")))
    private val envelope = Regex("\"v\":1")

    @Test
    fun roundTripAndWrongPassword() = runTest {
        val bytes = BackupFile.write(vault, "senha-certa")
        assertEquals(vault, BackupFile.read(bytes, "senha-certa").getOrThrow())
        val wrong = BackupFile.read(bytes, "senha-errada").exceptionOrNull()
        assertIs<BackupError.WrongPassword>(wrong)
        assertEquals("Senha incorreta. Use a mesma senha do backup.", wrong.message)
    }

    @Test
    fun backupCarriesNeitherComputersNorSiteChoices() = runTest {
        val paired = vault.copy(
            computers = listOf(Computer("c", "Chrome", "http://r", "key", 1L)),
            siteChoices = mapOf("google.com" to "a1"),
        )
        val back = BackupFile.read(BackupFile.write(paired, "p"), "p").getOrThrow()
        assertEquals(emptyList(), back.computers)
        assertEquals(emptyMap(), back.siteChoices)
        assertEquals(vault.groups, back.groups)
    }

    @Test
    fun theBackupFileNeverCarriesTheCloudRoot() = runTest {
        val synced = vault.copy(cloud = CloudConfig("root-secret", "https://s"))
        val bytes = BackupFile.write(synced, "p")
        assertEquals(null, BackupFile.read(bytes, "p").getOrThrow().cloud)
    }

    @Test
    fun aCloudBlockInsideAForeignBackupIsIgnoredOnRead() = runTest {
        val crafted = vault.copy(
            cloud = CloudConfig("attacker-root", "https://evil"),
            computers = listOf(Computer("c", "Chrome", "http://r", "key", 1L)),
            siteChoices = mapOf("c https://x" to "a1"),
        )
        val bytes = BackupFile.writeUnfiltered(VaultCodec.encode(crafted), "p")
        val back = BackupFile.read(bytes, "p").getOrThrow()
        assertEquals(null, back.cloud)
        assertEquals(emptyList(), back.computers)
        assertEquals(emptyMap(), back.siteChoices)
        assertEquals(vault.groups, back.groups)
    }

    @Test
    fun nonBackupInputsAreNotBackup() = runTest {
        val pdf = "%PDF-1.7\u0000\u0001binary".encodeToByteArray()
        assertIs<BackupError.NotBackup>(BackupFile.read(pdf, "x").exceptionOrNull())
        val other = """{"format":"other","v":1}""".encodeToByteArray()
        assertIs<BackupError.NotBackup>(BackupFile.read(other, "x").exceptionOrNull())
        val badB64 = """{"format":"klefki-backup","v":1,"kdf":"PBKDF2-SHA256","iter":600000,"salt":"!!","iv":"!!","ct":"!!"}"""
        assertIs<BackupError.NotBackup>(BackupFile.read(badB64.encodeToByteArray(), "x").exceptionOrNull())
    }

    @Test
    fun newerVersionIsUnsupportedAndWritesIter600000() = runTest {
        val text = BackupFile.write(vault, "p").decodeToString()
        assertTrue(envelope.containsMatchIn(text))
        val v2 = text.replace(envelope, "\"v\":2").encodeToByteArray()
        assertIs<BackupError.UnsupportedVersion>(BackupFile.read(v2, "p").exceptionOrNull())
        assertTrue(text.contains("\"iter\":600000"))
    }

    @Test
    fun suggestedNameUsesUtcDate() {
        assertEquals("klefki-2025-12-14.totp", BackupFile.suggestedName(1765670400))
        assertEquals("klefki-1970-01-01.totp", BackupFile.suggestedName(0))
        assertEquals("klefki-2024-02-29.totp", BackupFile.suggestedName(1709164800))
    }

    @Test
    fun checkTellsABackupFromOtherFilesWithoutAPassword() = runTest {
        val good = BackupFile.write(vault, "senha-certa")
        assertTrue(BackupFile.check(good).isSuccess)
        assertIs<BackupError.NotBackup>(BackupFile.check("%PDF-1.7\u0000\u0001binary".encodeToByteArray()).exceptionOrNull())
        assertIs<BackupError.NotBackup>(BackupFile.check("""{"format":"other","v":1}""".encodeToByteArray()).exceptionOrNull())
        val v2 = good.decodeToString().replace(envelope, "\"v\":2").encodeToByteArray()
        assertIs<BackupError.UnsupportedVersion>(BackupFile.check(v2).exceptionOrNull())
    }

    @Test
    fun theTrashTravelsInTheBackup() = runTest {
        val account = dev.sid.klefki.model.Account(
            "t1", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", dev.sid.klefki.totp.HashAlgorithm.SHA1, 6, 30, null, 0, trashUpdatedAt = 9L,
        )
        val back = BackupFile.read(BackupFile.write(vault.copy(trash = listOf(account)), "p"), "p").getOrThrow()
        assertEquals(listOf(account), back.trash)
    }

    @Test
    fun sitesSurviveABackupRoundTrip() = runTest {
        val account = dev.sid.klefki.model.Account(
            "a1", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", dev.sid.klefki.totp.HashAlgorithm.SHA1, 6, 30, null, 0,
            sites = listOf("https://github.com"),
        )
        val back = BackupFile.read(BackupFile.write(vault.copy(accounts = listOf(account)), "p"), "p").getOrThrow()
        assertEquals(listOf("https://github.com"), back.accounts.single().sites)
    }

    @Test
    fun aBackupWhoseInnerVaultIsNewerIsUnsupportedVersionNotNotBackup() = runTest {
        val bytes = BackupFile.writeUnfiltered("""{"version":3,"pinned":["a1"]}""".encodeToByteArray(), "p")
        val error = BackupFile.read(bytes, "p").exceptionOrNull()
        assertIs<BackupError.UnsupportedVersion>(error)
        assertEquals("Este backup foi feito por uma versão mais nova do Klefki. Atualize o app para abri-lo.", error.message)
    }

    // Golden: the envelope keys of backup format v1, as v0.3.1 writes them; the payload inside is the vault, pinned in
    // VaultCodecTest. A new envelope key means a new `v` (docs/compatibilidade.md).
    @Test
    fun theEnvelopeKeysOfFormatV1AreFixed() = runTest {
        val envelope = Json.parseToJsonElement(BackupFile.write(vault, "p").decodeToString()).jsonObject
        assertEquals(listOf("format", "v", "kdf", "iter", "salt", "iv", "ct"), envelope.keys.toList())
        assertEquals("1", envelope["v"].toString())
    }
}
