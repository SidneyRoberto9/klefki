package dev.sid.klefki.vault

import dev.sid.klefki.model.VaultSettings
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
