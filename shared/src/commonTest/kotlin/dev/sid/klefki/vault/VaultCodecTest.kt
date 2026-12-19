package dev.sid.klefki.vault

import dev.sid.klefki.model.VaultSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class VaultCodecTest {
    // The vault JSON exactly as plan 1 wrote it: settings had only the first three fields. VaultCodec stays strict about
    // unknown keys (a recorded decision), so every field added since must have a default or old vaults turn "corrupt".
    private val plan1Vault = """
        {"version":1,
         "accounts":[{"id":"a1","issuer":"GitHub","label":"sid","secretBase32":"JBSWY3DPEHPK3PXP","algorithm":"SHA1","digits":6,"periodSeconds":30,"createdAt":1000}],
         "groups":[{"id":"g1","name":"Trabalho","expanded":false}],
         "settings":{"clipboardClearSeconds":15,"blockScreenshots":false,"groupSuggestionDismissed":true}}
    """.trimIndent()

    @Test
    fun aPlan1VaultDecodesWithTheDefaultsForTheSettingsAddedLater() {
        val vault = VaultCodec.decode(plan1Vault.encodeToByteArray()).getOrThrow()
        assertEquals(
            VaultSettings(clipboardClearSeconds = 15, blockScreenshots = false, groupSuggestionDismissed = true),
            vault.settings,
        )
        assertEquals(30, vault.settings.lockAfterSeconds)
        assertEquals(null, vault.settings.lastBackupAt)
        assertEquals(null, vault.settings.lastBackupAccounts)
        assertEquals("GitHub", vault.accounts.single().issuer)
        assertEquals(false, vault.groups.single().expanded)
    }

    @Test
    fun settingsOutsideTheUiOptionsDecodeAsDefaults() {
        val forged = """{"version":1,"settings":{"clipboardClearSeconds":0,"lockAfterSeconds":2147483647,"blockScreenshots":false}}"""
        val settings = VaultCodec.decode(forged.encodeToByteArray()).getOrThrow().settings
        assertEquals(VaultSettings().clipboardClearSeconds, settings.clipboardClearSeconds)
        assertEquals(VaultSettings().lockAfterSeconds, settings.lockAfterSeconds)
        assertEquals(false, settings.blockScreenshots)
    }

    @Test
    fun aPlan1VaultWithNoSettingsAtAllDecodesToDefaultSettings() {
        val vault = VaultCodec.decode("""{"version":1}""".encodeToByteArray()).getOrThrow()
        assertEquals(VaultSettings(), vault.settings)
    }

    @Test
    fun aVaultWithoutSitesDecodesWithEmptySites() {
        val vault = VaultCodec.decode(plan1Vault.encodeToByteArray()).getOrThrow()
        assertEquals(emptyList(), vault.accounts.single().sites)
    }

    @Test
    fun aVaultWithoutChangeStampsDecodesWithTheDefaults() {
        val vault = VaultCodec.decode(plan1Vault.encodeToByteArray()).getOrThrow()
        assertEquals(0L, vault.accounts.single().updatedAt)
        assertEquals(0L, vault.groups.single().updatedAt)
        assertEquals(emptyMap(), vault.deleted)
        assertEquals(0L, vault.orderUpdatedAt)
        assertEquals(0L, vault.settingsUpdatedAt)
        assertEquals(null, vault.cloud)
    }

    @Test
    fun aCloudWrittenBeforePendingDeletesDecodesWithNone() {
        val json = """{"version":1,"cloud":{"rootB64":"r","server":"https://s","enabled":true,"lastVersion":3}}"""
        val cloud = VaultCodec.decode(json.encodeToByteArray()).getOrThrow().cloud!!
        assertEquals(3, cloud.lastVersion)
        assertEquals(emptyList(), cloud.pendingDeletes)
    }

    // Golden: a vault with every field filled, byte for byte as v0.3.1 and v0.4.0 write it (schema version 1). Never edit
    // it: it must keep opening, promoted to the current version with every value kept (docs/compatibilidade.md).
    private val v031Vault = """{"version":1,""" +
        """"accounts":[{"id":"a1","issuer":"GitHub","label":"sid","nickname":"pessoal","secretBase32":"JBSWY3DPEHPK3PXP","algorithm":"SHA256","digits":8,"periodSeconds":60,"groupId":"g1","createdAt":1000,"sites":["https://github.com"],"updatedAt":2000}],""" +
        """"groups":[{"id":"g1","name":"Trabalho","expanded":false,"updatedAt":3000}],""" +
        """"settings":{"clipboardClearSeconds":15,"blockScreenshots":false,"groupSuggestionDismissed":true,"lockAfterSeconds":0,"lastBackupAt":4000,"lastBackupAccounts":1,"cloudAskDismissed":true},""" +
        """"computers":[{"channel":"ch","name":"Chrome","relay":"https://relay","sessionKeyB64":"key","pairedAt":5000,"lastRequestAt":6000}],""" +
        """"siteChoices":{"ch https://github.com":"a1"},""" +
        """"deleted":{"gone":7000},""" +
        """"orderUpdatedAt":8000,""" +
        """"settingsUpdatedAt":9000,""" +
        """"cloud":{"rootB64":"root","server":"https://cloud","enabled":false,"lastVersion":3,"lastOkAt":10000,"dirtySince":11000,"lastError":"falhou","pendingDeletes":[{"server":"https://old","vaultId":"v","deleteToken":"t"}]}}"""

    // Golden: schema version 2 (v0.5.0), every field filled, byte for byte. A new field (even with a default) changes the
    // encoded bytes and fails here. Until v0.5.0 is published, fields of that release join this golden under version 2;
    // after it, a new field means version 3 and a new golden, never an edit to this one (docs/compatibilidade.md).
    private val v050Vault = """{"version":2,""" +
        """"accounts":[{"id":"a1","issuer":"GitHub","label":"sid","nickname":"pessoal","secretBase32":"JBSWY3DPEHPK3PXP","algorithm":"SHA256","digits":7,"periodSeconds":15,"groupId":"g1","createdAt":1000,"sites":["https://github.com"],"updatedAt":2000,"pinned":true,"pinnedUpdatedAt":2500,"trashUpdatedAt":0}],""" +
        """"groups":[{"id":"g1","name":"Trabalho","expanded":false,"updatedAt":3000}],""" +
        """"settings":{"clipboardClearSeconds":15,"blockScreenshots":false,"groupSuggestionDismissed":true,"lockAfterSeconds":0,"lastBackupAt":4000,"lastBackupAccounts":1,"cloudAskDismissed":true},""" +
        """"computers":[{"channel":"ch","name":"Chrome","relay":"https://relay","sessionKeyB64":"key","pairedAt":5000,"lastRequestAt":6000,"routeKeyB64":"route","next":12,"revokedAt":13000}],""" +
        """"siteChoices":{"ch https://github.com":"a1"},""" +
        """"deleted":{"gone":7000},""" +
        """"trash":[{"id":"t1","issuer":"Banco","label":"sid","nickname":null,"secretBase32":"GEZDGNBVGY3TQOJQ","algorithm":"SHA1","digits":6,"periodSeconds":30,"groupId":null,"createdAt":1000,"sites":[],"updatedAt":1500,"pinned":false,"pinnedUpdatedAt":0,"trashUpdatedAt":7500}],""" +
        """"orderUpdatedAt":8000,""" +
        """"settingsUpdatedAt":9000,""" +
        """"cloud":{"rootB64":"root","server":"https://cloud","enabled":false,"lastVersion":3,"lastOkAt":10000,"dirtySince":11000,"lastError":"falhou","pendingDeletes":[{"server":"https://old","vaultId":"v","deleteToken":"t"}]}}"""

    @Test
    fun theV050VaultOpensAndReEncodesToTheSameBytesUnderSchemaVersion2() {
        assertEquals(2, VaultCodec.CURRENT_VERSION)
        val vault = VaultCodec.decode(v050Vault.encodeToByteArray()).getOrThrow()
        assertEquals(
            v050Vault,
            VaultCodec.encode(vault).decodeToString(),
            "The vault keys changed: raise VaultCodec.CURRENT_VERSION and add a golden for it (docs/compatibilidade.md).",
        )
    }

    @Test
    fun theV031VaultOpensPromotedToSchemaVersion2WithEveryValueKept() {
        val vault = VaultCodec.decode(v031Vault.encodeToByteArray()).getOrThrow()
        assertEquals(VaultCodec.CURRENT_VERSION, vault.version)
        val promoted = v031Vault
            .replace(""""version":1,""", """"version":2,""")
            .replace(""""updatedAt":2000}""", """"updatedAt":2000,"pinned":false,"pinnedUpdatedAt":0,"trashUpdatedAt":0}""")
            .replace(""""deleted":{"gone":7000},""", """"deleted":{"gone":7000},"trash":[],""")
            .replace(""""lastRequestAt":6000}""", """"lastRequestAt":6000,"routeKeyB64":null,"next":0,"revokedAt":null}""")
        assertEquals(promoted, VaultCodec.encode(vault).decodeToString())
    }

    // The v0.4.0 gate is `version > 1` before the strict decode: a schema 2 vault (local, `.totp` or cloud) reads there as
    // "newer version", never as corrupt, and is not touched.
    @Test
    fun aSchema2VaultIsUnsupportedVersionForADecoderThatKnowsOnlySchema1() {
        val error = VaultCodec.decode(v050Vault.encodeToByteArray(), supported = 1).exceptionOrNull()
        assertEquals(2, assertIs<VaultError.UnsupportedVersion>(error).version)
    }

    @Test
    fun aNewerVersionWithAnUnknownFieldIsUnsupportedNotCorrupt() {
        val newer = """{"version":3,"pinned":["a1"],"accounts":[]}""".encodeToByteArray()
        assertEquals(3, assertIs<VaultError.UnsupportedVersion>(VaultCodec.decode(newer).exceptionOrNull()).version)
    }

    @Test
    fun anUnknownFieldUnderTheCurrentVersionIsStillCorrupt() {
        assertIs<VaultError.Corrupt>(VaultCodec.decode("""{"version":1,"pinned":["a1"]}""".encodeToByteArray()).exceptionOrNull())
        assertIs<VaultError.Corrupt>(VaultCodec.decode("""{"version":2,"trash":["a1"]}""".encodeToByteArray()).exceptionOrNull())
        assertIs<VaultError.Corrupt>(VaultCodec.decode("[1]".encodeToByteArray()).exceptionOrNull())
        assertIs<VaultError.Corrupt>(VaultCodec.decode("isto não é json".encodeToByteArray()).exceptionOrNull())
    }
}
