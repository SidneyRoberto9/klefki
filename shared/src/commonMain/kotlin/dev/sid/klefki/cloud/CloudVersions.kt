package dev.sid.klefki.cloud

import dev.sid.klefki.model.Vault
import dev.sid.klefki.vault.VaultRepository

/** As versões que a nuvem guarda do cofre ativo: listar, abrir e trazer de volta. Só lê o servidor; o envio segue o motor. */
internal class CloudVersions(
    private val repo: VaultRepository,
    private val client: CloudClient,
    private val crypto: CloudCrypto,
    private val clockSeconds: () -> Long,
) {
    suspend fun list(): List<VersionInfo> {
        val c = cloudOf(repo)
        val keys = crypto.keys(rootOf(c))
        return client.versions(c.server, keys.vaultId, keys.writeToken)
    }

    suspend fun open(n: Int): Vault {
        val c = cloudOf(repo)
        val keys = crypto.keys(rootOf(c))
        val r = client.version(c.server, keys.vaultId, keys.writeToken, n) ?: throw CloudSyncError("Essa versão não existe mais na nuvem.")
        return openRemote(crypto, keys, r)
    }

    /** Traz de volta o que a versão [n] tinha, sem apagar o que nasceu depois; o envio segue como qualquer mudança. */
    suspend fun restore(n: Int) {
        val old = open(n)
        repo.applyMerged { VaultMerge.restoreVersion(it, old, clockSeconds()) }
    }
}
