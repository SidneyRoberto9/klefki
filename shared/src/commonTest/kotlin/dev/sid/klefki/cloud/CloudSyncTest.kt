package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.PendingDelete
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.syncable
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakeCloudClient
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.vault.LoadResult
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val BASE = 1_700_000_000L
private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE
private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

private fun parsed(issuer: String, label: String = "sid", secret: String = "JBSWY3DPEHPK3PXP") =
    ParsedAccount(issuer, label, TotpParams(Base32.decode(secret), HashAlgorithm.SHA1, 6, 30))

private fun Vault.issuers() = accounts.map { it.issuer }.sorted()

class CloudSyncTest {
    private class Phone(val repo: VaultRepository, val sync: CloudSync) {
        val issuers get() = repo.vault.value.issuers()
        val cloud get() = repo.vault.value.cloud!!
    }

    private fun TestScope.now() = BASE + testScheduler.currentTime / 1_000

    private fun TestScope.server() = FakeCloudClient { now() }

    /** [skew]: segundos que o relógio deste aparelho anda à frente (positivo) ou atrás (negativo). */
    private suspend fun TestScope.phone(server: FakeCloudClient, vararg issuers: String, skew: Long = 0): Phone {
        val repo = VaultRepository(FakeSecureStore()) { now() + skew }
        repo.load()
        issuers.forEach { repo.add(parsed(it)) }
        val sync = CloudSync(repo, server, scope = backgroundScope, clockSeconds = { now() + skew })
        runCurrent()
        return Phone(repo, sync)
    }

    /** O que a nuvem guarda por último para o cofre de [phone], decifrado com a raiz dele. */
    private suspend fun latest(server: FakeCloudClient, phone: Phone): Vault {
        val keys = CloudCrypto.keys(b64u.decode(phone.cloud.rootB64))
        val r = server.vaults.getValue(keys.vaultId).versions.last()
        return VaultCodec.decode(CloudCrypto.open(keys, r.version, r.blob)).getOrThrow()
    }

    private fun FakeCloudClient.versionCount() = vaults.values.single().versions.size

    @Test
    fun aChangeIsSentTwoSecondsLater() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        runCurrent()
        assertEquals(1, server.versionCount())
        a.repo.add(parsed("AWS"))
        runCurrent()
        assertNotNull(a.cloud.dirtySince)
        advanceTimeBy(1_900)
        runCurrent()
        assertEquals(1, server.versionCount())
        advanceTimeBy(200)
        runCurrent()
        assertEquals(2, server.versionCount())
        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
        assertEquals(2, a.cloud.lastVersion)
        assertNull(a.cloud.dirtySince)
        assertEquals(CloudStatus.Saved(now()), a.sync.status.value)
    }

    @Test
    fun statusOnlyWritesDoNotTriggerASend() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        runCurrent()
        val calls = server.calls
        a.repo.setCloud { it!!.copy(lastError = "teste") }
        a.repo.addComputer(Computer("c1AAAAAAAAAAAAAAAAAAAA", "Notebook", "http://relay", "k", 1L))
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(calls, server.calls)
        assertNull(a.cloud.dirtySince)
    }

    @Test
    fun twoPhonesEditingBothChangesSurvive() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server)
        b.sync.restore(words)
        runCurrent()
        assertEquals(listOf("GitHub"), b.issuers)

        a.repo.add(parsed("AWS"))
        b.repo.add(parsed("Google"))
        advanceTimeBy(3_000)
        runCurrent()
        a.sync.onUnlocked()
        advanceTimeBy(3_000)
        runCurrent()

        val all = listOf("AWS", "GitHub", "Google")
        assertEquals(all, a.issuers)
        assertEquals(all, b.issuers)
        assertEquals(all, latest(server, a).issuers())
    }

    @Test
    fun returningToTheAppPullsAtMostOncePerMinute() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        runCurrent()
        advanceTimeBy(61_000)
        val calls = server.calls

        a.sync.onReturned()
        runCurrent()
        assertEquals(calls + 1, server.calls)
        advanceTimeBy(30_000)
        a.sync.onReturned()
        runCurrent()
        assertEquals(calls + 1, server.calls)
        advanceTimeBy(31_000)
        a.sync.onReturned()
        runCurrent()
        assertEquals(calls + 2, server.calls)
    }

    @Test
    fun aNewerRemoteIsMergedOnUnlock() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server)
        b.sync.restore(words)
        b.repo.add(parsed("AWS"))
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(listOf("GitHub"), a.issuers)

        a.sync.onUnlocked()
        runCurrent()
        assertEquals(listOf("AWS", "GitHub"), a.issuers)
        assertEquals(server.vaults.values.single().versions.last().version, a.cloud.lastVersion)
    }

    @Test
    fun restoringOnAPhoneWithAccountsMerges() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server, "AWS")

        // Palavras como a pessoa digita (maiúsculas): o motor normaliza.
        assertEquals(RestoreResult.Restored(2), b.sync.restore(words.map { it.uppercase() }))
        runCurrent()
        assertEquals(listOf("AWS", "GitHub"), b.issuers)
        assertEquals(listOf("AWS", "GitHub"), latest(server, b).issuers())
        assertTrue(b.cloud.enabled)
        assertEquals(a.cloud.rootB64, b.cloud.rootB64)
    }

    @Test
    fun restoreTalksToTheServerOfTheStoredConfigNotTheDefault() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server, "AWS")
        b.repo.setCloud { CloudConfig(b64u.encode(CloudCrypto.newRoot()), "https://self-hosted.example", enabled = false) }
        server.servers.clear()

        b.sync.restore(words)
        runCurrent()

        assertTrue(server.servers.isNotEmpty() && server.servers.all { it == "https://self-hosted.example" })
        assertEquals("https://self-hosted.example", b.cloud.server)
    }

    @Test
    fun restoreOnAPhoneWithoutACloudUsesTheDefaultServer() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server)
        server.servers.clear()

        b.sync.restore(words)

        assertEquals(DEFAULT_CLOUD_SERVER, b.cloud.server)
        assertTrue(server.servers.all { it == DEFAULT_CLOUD_SERVER })
    }

    @Test
    fun restoringWithAnotherCodeReportsTheSwitch() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server, "AWS")
        b.sync.activate()

        assertEquals(RestoreResult.SwitchedVault(2), b.sync.restore(words))
        runCurrent()
        assertEquals(a.cloud.rootB64, b.cloud.rootB64)
        assertEquals(listOf("AWS", "GitHub"), latest(server, b).issuers())
        assertEquals(2, server.vaults.size) // o cofre antigo fica no servidor
    }

    @Test
    fun aWrongWordFailsBeforeAnyRequest() = runTest {
        val server = server()
        val a = phone(server)
        val words = RecoveryCode.encode(CloudCrypto.newRoot())
        assertFailsWith<RecoveryCodeError.UnknownWord> { a.sync.restore(words.toMutableList().also { it[3] = "xyzzy" }) }
        assertFailsWith<RecoveryCodeError.WrongCount> { a.sync.restore(words.drop(1)) }
        assertEquals(0, server.calls)
    }

    @Test
    fun theNetworkComingBackSendsThePendingChangeWithoutWaitingForTheBackoff() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.failWith = IOException("sem rede")
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertIs<CloudStatus.Offline>(a.sync.status.value)

        server.failWith = null
        a.sync.onConnected()
        runCurrent()

        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
        assertIs<CloudStatus.Saved>(a.sync.status.value)
    }

    @Test
    fun offlineRetriesWithBackoffAndShowsOffline() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.failWith = IOException("sem rede")
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        val since = BASE + 2
        assertEquals(CloudStatus.Offline(since), a.sync.status.value)
        assertNotNull(a.cloud.lastError)

        var calls = server.calls
        advanceTimeBy(4_800)
        runCurrent()
        assertEquals(calls, server.calls)
        // 5 s, 30 s, 2 min, 10 min e de novo 10 min depois de cada falha.
        for (wait in listOf(200L, 30_000L, 2 * MINUTE, 10 * MINUTE, 10 * MINUTE)) {
            advanceTimeBy(wait)
            runCurrent()
            assertEquals(++calls, server.calls)
        }
        assertEquals(CloudStatus.Offline(since), a.sync.status.value)

        a.sync.onUnlocked()
        runCurrent()
        assertTrue(server.calls > calls)

        server.failWith = null
        advanceTimeBy(10 * MINUTE)
        runCurrent()
        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
        assertIs<CloudStatus.Saved>(a.sync.status.value)
        assertNull(a.cloud.lastError)
        assertNull(a.cloud.dirtySince)
    }

    @Test
    fun offlineForThreeDaysRaisesTheWarning() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.failWith = IOException("sem rede")
        a.repo.add(parsed("AWS"))
        advanceTimeBy(3 * DAY - MINUTE)
        runCurrent()
        assertFalse(a.sync.showWarning.value)
        advanceTimeBy(20 * MINUTE)
        runCurrent()
        assertTrue(a.sync.showWarning.value)

        server.failWith = null
        advanceTimeBy(10 * MINUTE)
        runCurrent()
        assertFalse(a.sync.showWarning.value)
    }

    @Test
    fun fullServerShowsFull() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.full = true
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(CloudStatus.Full, a.sync.status.value)
        assertNotNull(a.cloud.lastError)
    }

    @Test
    fun activateTwiceReusesTheSameWords() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        server.failWith = IOException("sem rede")
        assertFails { a.sync.activate() }
        assertFalse(a.cloud.enabled) // a raiz fica guardada, mas a nuvem só liga depois do 200

        server.failWith = null
        val first = a.sync.activate()
        assertTrue(a.cloud.enabled)
        assertIs<CloudStatus.Saved>(a.sync.status.value)

        a.sync.disable()
        assertFalse(a.cloud.enabled)
        assertEquals(CloudStatus.Off, a.sync.status.value)
        assertEquals(first, a.sync.activate())
        assertEquals(first, a.sync.recoveryWords())
        assertEquals(1, server.vaults.size)
    }

    @Test
    fun prepareReturnsWordsWithoutTouchingTheServer() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.prepare()
        assertEquals(RecoveryCode.WORDS, words.size)
        assertEquals(words, a.sync.prepare()) // chamar de novo não troca a raiz
        assertEquals(0, server.calls)
        assertFalse(a.cloud.enabled)
        assertEquals(CloudStatus.Off, a.sync.status.value)
    }

    @Test
    fun prepareThenActivateKeepsTheSameWords() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.prepare()
        assertEquals(words, a.sync.activate())
        assertTrue(a.cloud.enabled)
        assertEquals(1, server.vaults.size)
    }

    @Test
    fun restoringAfterAnAbandonedActivationIsNotASwitch() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val b = phone(server, "AWS")
        b.sync.prepare() // abriu "Ativar nuvem" e voltou: nada foi enviado
        assertEquals(RestoreResult.Restored(2), b.sync.restore(words))
    }

    @Test
    fun regenerateCreatesANewVaultAndDeletesTheOld() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val old = a.sync.activate()
        val oldId = CloudCrypto.keys(b64u.decode(a.cloud.rootB64)).vaultId

        val fresh = a.sync.regenerate()
        assertNotEquals(old, fresh)
        assertEquals(fresh, a.sync.recoveryWords())
        assertFalse(oldId in server.vaults)
        assertEquals(1, server.vaults.size)
        assertEquals(listOf("GitHub"), latest(server, a).issuers())

        assertEquals(emptyList(), a.cloud.pendingDeletes)
    }

    @Test
    fun aFailedDeleteOfTheOldVaultIsKeptAndRetried() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        val oldId = CloudCrypto.keys(b64u.decode(a.cloud.rootB64)).vaultId
        server.failDeleteWith = IOException("sem rede")

        val fresh = a.sync.regenerate()
        assertEquals(fresh, a.sync.recoveryWords()) // o código novo vale mesmo assim
        assertEquals(listOf(oldId), a.cloud.pendingDeletes.map { it.vaultId })
        val failing = CloudStatus.Failed("Não foi possível apagar o cofre antigo. Tentando de novo.")
        assertEquals(failing, a.sync.status.value)

        // Um envio que dá certo não apaga o aviso enquanto o cofre antigo continua lá.
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
        assertEquals(failing, a.sync.status.value)
        assertTrue(oldId in server.vaults)

        server.failDeleteWith = null
        a.sync.onUnlocked()
        runCurrent()
        assertFalse(oldId in server.vaults)
        assertEquals(emptyList(), a.cloud.pendingDeletes)
        assertIs<CloudStatus.Saved>(a.sync.status.value)
    }

    @Test
    fun restoringTheOldWordsDropsItsPendingDelete() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val oldWords = a.sync.activate()
        val oldId = CloudCrypto.keys(b64u.decode(a.cloud.rootB64)).vaultId
        server.failDeleteWith = IOException("sem rede")
        a.sync.regenerate()
        assertEquals(listOf(oldId), a.cloud.pendingDeletes.map { it.vaultId })

        // A pessoa volta para o código antigo: o cofre dele passa a ser o ativo e não pode mais ser apagado.
        assertIs<RestoreResult.SwitchedVault>(a.sync.restore(oldWords))
        assertEquals(emptyList(), a.cloud.pendingDeletes)
        server.deleteCalls.clear()
        server.failDeleteWith = null
        a.sync.onUnlocked()
        advanceTimeBy(3_000)
        runCurrent()
        assertFalse(oldId in server.deleteCalls)
        assertTrue(oldId in server.vaults)
        assertEquals(listOf("GitHub"), latest(server, a).issuers())
    }

    @Test
    fun aPendingDeleteOfTheActiveVaultIsDroppedNotSent() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        val keys = CloudCrypto.keys(b64u.decode(a.cloud.rootB64))
        // Um cofre gravado antes da correção pode trazer o próprio cofre ativo na lista.
        a.repo.setCloud { it!!.copy(pendingDeletes = listOf(PendingDelete(it.server, keys.vaultId, keys.deleteToken))) }
        a.sync.onUnlocked()
        runCurrent()
        assertEquals(emptyList(), server.deleteCalls)
        assertEquals(emptyList(), a.cloud.pendingDeletes)
        assertTrue(keys.vaultId in server.vaults)
    }

    // DATA-001: with the vault unreadable the 12 words still bring the accounts back, link the cloud and keep the
    // unreadable bytes in quarantine.
    @Test
    fun restoreFromWordsRecoversAnUnreadableVault() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val garbage = "isto não é json".encodeToByteArray()
        val store = FakeSecureStore(garbage)
        val repo = VaultRepository(store) { now() }
        assertEquals(LoadResult.Corrupt, repo.load())
        val b = Phone(repo, CloudSync(repo, server, scope = backgroundScope, clockSeconds = { now() }))

        b.sync.restore(words)
        assertTrue(b.repo.writable)
        assertEquals(listOf("GitHub"), b.issuers)
        assertEquals(a.cloud.rootB64, b.cloud.rootB64)
        assertTrue(b.cloud.enabled)
        assertTrue(garbage.contentEquals(store.quarantined.single()))
    }

    // Bloquear o app no meio de "Restaurar da nuvem" cancela a corrotina da tela: antes de baixar nada muda.
    @Test
    fun lockingDuringTheDownloadAppliesNothing() = runTest {
        val server = server()
        val words = phone(server, "GitHub").sync.activate()
        val b = phone(server, "AWS")
        server.getGate = CompletableDeferred()
        val before = b.repo.vault.value

        val job = launch { b.sync.restore(words) }
        runCurrent()
        job.cancel()
        server.getGate!!.complete(Unit)
        runCurrent()

        assertEquals(before, b.repo.vault.value)
        assertNull(b.repo.vault.value.cloud)
    }

    // Cancelar com o cofre já sendo gravado não deixa meio feito: o cofre ilegível volta ligado à nuvem, com as contas.
    @Test
    fun lockingWhileTheRestoreIsWrittenStillLinksTheCloud() = runTest {
        val server = server()
        val words = phone(server, "GitHub").sync.activate()
        val store = FakeSecureStore("isto não é json".encodeToByteArray())
        val repo = VaultRepository(store) { now() }
        repo.load()
        val b = Phone(repo, CloudSync(repo, server, scope = backgroundScope, clockSeconds = { now() }))
        store.gate = CompletableDeferred()

        val job = launch { b.sync.restore(words) }
        runCurrent()
        job.cancel()
        store.gate!!.complete(Unit)
        runCurrent()

        assertEquals(listOf("GitHub"), b.issuers)
        assertTrue(b.repo.vault.value.cloud?.enabled == true)
    }

    // O cofre ligado à nuvem e com as contas dela é um passo só: nenhum instante tem uma coisa sem a outra.
    @Test
    fun restoringAnUnreadableVaultIsOneWrite() = runTest {
        val server = server()
        val words = phone(server, "GitHub").sync.activate()
        val store = FakeSecureStore("isto não é json".encodeToByteArray())
        val repo = VaultRepository(store) { now() }
        repo.load()
        val sync = CloudSync(repo, server, scope = backgroundScope, clockSeconds = { now() })

        sync.restore(words)

        assertEquals(1, store.writes)
    }

    @Test
    fun restoringOverALocalVaultIsOneWriteEvenWithLocalOnlyAccounts() = runTest {
        val server = server()
        val words = phone(server, "GitHub").sync.activate()
        val store = FakeSecureStore()
        val repo = VaultRepository(store) { now() }
        repo.load()
        repo.add(parsed("AWS"))
        val sync = CloudSync(repo, server, scope = backgroundScope, clockSeconds = { now() })
        val before = store.writes

        sync.restore(words)

        assertEquals(1, store.writes - before)
        assertNotNull(repo.vault.value.cloud?.dirtySince)
    }

    @Test
    fun restoreFromWordsIsRefusedOverAVaultFromANewerApp() = runTest {
        val server = server()
        val words = phone(server, "GitHub").sync.activate()
        val newer = """{"version":3,"pinned":["a1"]}""".encodeToByteArray()
        val store = FakeSecureStore(newer)
        val repo = VaultRepository(store) { now() }
        assertEquals(LoadResult.UnsupportedVersion, repo.load())
        val sync = CloudSync(repo, server, scope = backgroundScope, clockSeconds = { now() })

        assertFails { sync.restore(words) }
        assertFalse(repo.writable)
        assertTrue(newer.contentEquals(store.bytes))
        assertEquals(0, store.writes)
        assertTrue(store.quarantined.isEmpty())
    }

    @Test
    fun restoreKeepsAnUnrelatedPendingDelete() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        val oldId = CloudCrypto.keys(b64u.decode(a.cloud.rootB64)).vaultId
        server.failDeleteWith = IOException("sem rede")
        a.sync.regenerate()
        server.failDeleteWith = null
        val other = phone(server, "AWS")
        val otherWords = other.sync.activate()

        a.sync.restore(otherWords)
        assertEquals(listOf(oldId), a.cloud.pendingDeletes.map { it.vaultId })
        a.sync.onUnlocked()
        runCurrent()
        assertFalse(oldId in server.vaults)
        assertEquals(emptyList(), a.cloud.pendingDeletes)
        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
    }

    @Test
    fun aCancelAfterTheNewVaultExistsKeepsThePendingDelete() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        val oldRoot = a.cloud.rootB64
        val oldId = CloudCrypto.keys(b64u.decode(oldRoot)).vaultId
        server.deleteGate = CompletableDeferred()

        val job = launch { a.sync.regenerate() }
        runCurrent()
        job.cancel()
        runCurrent()
        assertNotEquals(oldRoot, a.cloud.rootB64)
        assertEquals(listOf(oldId), a.cloud.pendingDeletes.map { it.vaultId })
        assertTrue(oldId in server.vaults)
    }

    @Test
    fun anUnexpectedErrorIsNotShownAsOffline() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.failWith = IllegalStateException("bug")
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(CloudStatus.Failed("Erro inesperado na nuvem."), a.sync.status.value)
        assertEquals("Erro inesperado na nuvem.", a.cloud.lastError)
    }

    @Test
    fun restoreVersionKeepsNewerAccounts() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate() // v1: GitHub
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100) // v2: GitHub, AWS
        a.repo.delete(a.repo.vault.value.accounts.first { it.issuer == "GitHub" }.id)
        advanceTimeBy(2_100) // v3: AWS
        a.repo.add(parsed("Google"))
        advanceTimeBy(2_100) // v4: AWS, Google
        runCurrent()

        assertEquals(listOf(4, 3, 2, 1), a.sync.versions().map { it.version })
        assertEquals(listOf("GitHub"), a.sync.openVersion(1).issuers())
        a.sync.restoreVersion(1)
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(listOf("AWS", "GitHub", "Google"), a.issuers)
        assertEquals(5, server.versionCount())
        assertEquals(listOf("AWS", "GitHub", "Google"), latest(server, a).issuers())
    }

    @Test
    fun anAccountRestoredFromAFileSurvivesAnotherDevicesDeletion() = runTest {
        val server = server()
        val a = phone(server, "GitHub", "Banco")
        val words = a.sync.activate()
        val b = phone(server)
        b.sync.restore(words)
        val file = a.repo.vault.value // o que um .totp feito agora guardaria
        advanceTimeBy(60_000)

        // Tudo some: B apaga a conta e a exclusão chega a A; depois A fica sem nada.
        b.repo.delete(b.repo.vault.value.accounts.first { it.issuer == "Banco" }.id)
        advanceTimeBy(3_000)
        runCurrent()
        a.sync.onUnlocked()
        runCurrent()
        assertEquals(listOf("GitHub"), a.issuers)
        a.repo.delete(a.repo.vault.value.accounts.single().id)
        advanceTimeBy(3_000)
        runCurrent()
        b.sync.onUnlocked()
        runCurrent()
        assertEquals(emptyList(), b.issuers)

        advanceTimeBy(60_000)
        a.repo.restore(file)
        advanceTimeBy(3_000)
        runCurrent()
        b.sync.onUnlocked()
        advanceTimeBy(3_000)
        runCurrent()
        a.sync.onUnlocked()
        runCurrent()

        assertEquals(listOf("Banco", "GitHub"), a.issuers)
        assertEquals(listOf("Banco", "GitHub"), b.issuers)
    }

    @Test
    fun whatReachesTheServerIsNeverReadable() = runTest {
        val server = server()
        val a = phone(server)
        val secret = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP"
        a.repo.add(parsed("BancoSecreto", "conta@exemplo.com", secret))
        a.sync.activate()
        a.repo.add(parsed("OutroBanco", "outra@exemplo.com", secret))
        advanceTimeBy(2_100)
        runCurrent()

        assertEquals(2, server.blobs.size)
        for (blob in server.blobs) {
            for (plain in listOf("BancoSecreto", "conta@exemplo.com", "OutroBanco", "outra@exemplo.com", secret)) {
                assertFalse(plain in blob, "\"$plain\" chegou ao servidor")
            }
        }
    }

    @Test
    fun recreateUploadsTheVaultAgainUnderTheSameCodeAfterA404() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        server.vaults.clear()
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(CloudStatus.Failed("O cofre não existe mais na nuvem."), a.sync.status.value)

        a.sync.recreate()

        assertIs<CloudStatus.Saved>(a.sync.status.value)
        assertEquals(1, a.cloud.lastVersion)
        assertEquals(1, server.versionCount())
        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
        assertEquals(words, a.sync.recoveryWords())
    }

    @Test
    fun aNotFoundOnTheActiveVaultIsTypedAsGoneUntilASyncSucceeds() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        assertFalse(a.sync.vaultGone.value)

        server.failWith = IllegalStateException("bug")
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertFalse(a.sync.vaultGone.value)

        server.failWith = null
        server.vaults.clear()
        a.sync.onUnlocked()
        runCurrent()
        assertTrue(a.sync.vaultGone.value)

        server.failWith = IOException("sem rede")
        assertFails { a.sync.recreate() }
        assertTrue(a.sync.vaultGone.value)

        server.failWith = null
        a.sync.recreate()
        assertFalse(a.sync.vaultGone.value)
    }

    @Test
    fun permanentErrorsAreNotRetriedOnATimerButTheNextEditRetries() = runTest {
        for (status in listOf(401, 404, 413)) {
            val server = server()
            val a = phone(server, "GitHub")
            a.sync.activate()
            server.failWith = CloudException(status)
            a.repo.add(parsed("AWS"))
            advanceTimeBy(2_100)
            runCurrent()
            val calls = server.calls
            assertTrue(a.sync.status.value is CloudStatus.Failed, "HTTP $status")

            advanceTimeBy(30 * MINUTE)
            runCurrent()
            assertEquals(calls, server.calls, "HTTP $status retried on a timer")

            server.failWith = null
            if (status == 404) server.vaults.clear()
            a.repo.add(parsed("Google"))
            advanceTimeBy(2_100)
            runCurrent()
            assertTrue(server.calls > calls, "HTTP $status was not retried by the next edit")
        }
    }

    @Test
    fun aRateLimitOrServerErrorKeepsTheBackoff() = runTest {
        for (status in listOf(429, 503)) {
            val server = server()
            val a = phone(server, "GitHub")
            a.sync.activate()
            server.failWith = CloudException(status)
            a.repo.add(parsed("AWS"))
            advanceTimeBy(2_100)
            runCurrent()
            val calls = server.calls
            advanceTimeBy(5_100)
            runCurrent()
            assertTrue(server.calls > calls, "HTTP $status was not retried")
        }
    }

    @Test
    fun thePreviousVersionIsTheNewestBelowTheCurrentOne() {
        val versions = listOf(VersionInfo(5, 50), VersionInfo(3, 30), VersionInfo(2, 20))
        assertEquals(VersionInfo(3, 30), previousVersion(versions, 5))
        assertEquals(VersionInfo(3, 30), previousVersion(versions, 4))
        assertEquals(VersionInfo(2, 20), previousVersion(versions, 3))
        assertNull(previousVersion(versions, 2))
        assertNull(previousVersion(emptyList(), 1))
    }

    @Test
    fun aCopyFromANewerKlefkiSaysToUpdateAndAWrongCodeSaysItCannotOpen() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val keys = CloudCrypto.keys(b64u.decode(a.cloud.rootB64))
        val stored = server.vaults.getValue(keys.vaultId)
        val newer = a.repo.vault.value.syncable().copy(version = VaultCodec.CURRENT_VERSION + 1)
        stored.versions += Remote(2, CloudCrypto.seal(keys, 2, VaultCodec.encode(newer)), now())

        val b = phone(server)
        val newerError = assertFailsWith<CloudSyncError> { b.sync.restore(words) }
        assertEquals("Esta cópia foi salva por uma versão mais nova do Klefki. Atualize o app para abri-la.", newerError.message)

        stored.versions += Remote(3, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", now())
        val garbled = assertFailsWith<CloudSyncError> { b.sync.restore(words) }
        assertEquals("Não foi possível abrir a cópia da nuvem com este código.", garbled.message)
    }

    private val newerMessage = "Esta cópia foi salva por uma versão mais nova do Klefki. Atualize o app para abri-la."

    @Test
    fun aNewerVaultWithAnUnknownFieldIsStillSaidToBeNewer() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val keys = CloudCrypto.keys(b64u.decode(a.cloud.rootB64))
        val newer = a.repo.vault.value.syncable().copy(version = VaultCodec.CURRENT_VERSION + 1)
        val json = VaultCodec.encode(newer).decodeToString()
        val withExtra = "{\"futureField\":{\"x\":1}," + json.drop(1)
        server.vaults.getValue(keys.vaultId).versions += Remote(2, CloudCrypto.seal(keys, 2, withExtra.encodeToByteArray()), now())

        val b = phone(server)
        assertEquals(newerMessage, assertFailsWith<CloudSyncError> { b.sync.restore(words) }.message)
    }

    @Test
    fun aNewerEnvelopeIsSaidToBeNewerAndAnOlderOneIsNot() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val keys = CloudCrypto.keys(b64u.decode(a.cloud.rootB64))
        val stored = server.vaults.getValue(keys.vaultId)
        val sealed = stored.versions.last().blob
        stored.versions += Remote(2, sealed.replace("\"v\":1", "\"v\":2"), now())

        val b = phone(server)
        assertEquals(newerMessage, assertFailsWith<CloudSyncError> { b.sync.restore(words) }.message)

        stored.versions += Remote(3, sealed.replace("\"v\":1", "\"v\":0"), now())
        assertEquals("Não foi possível abrir a cópia da nuvem com este código.", assertFailsWith<CloudSyncError> { b.sync.restore(words) }.message)
    }

    @Test
    fun aNewerFormatIsNotRetriedOnATimer() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        val keys = CloudCrypto.keys(b64u.decode(a.cloud.rootB64))
        val newer = a.repo.vault.value.syncable().copy(version = VaultCodec.CURRENT_VERSION + 1)
        server.vaults.getValue(keys.vaultId).versions += Remote(2, CloudCrypto.seal(keys, 2, VaultCodec.encode(newer)), now())

        a.sync.onUnlocked()
        runCurrent()
        assertEquals(CloudStatus.Failed(newerMessage), a.sync.status.value)
        // Um envio agendado sem o que enviar terminaria "bem" e apagaria o erro: sem tentativa por tempo, o erro fica.
        advanceTimeBy(30 * MINUTE)
        runCurrent()
        assertEquals(CloudStatus.Failed(newerMessage), a.sync.status.value)
    }

    @Test
    fun aScheduledPushWithNothingToSendDoesNotClearTheGoneSignal() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.vaults.clear()
        a.sync.onUnlocked()
        runCurrent()
        assertTrue(a.sync.vaultGone.value)

        // Muda e volta ao conteúdo enviado dentro dos 2 s: o envio agendado não tem o que enviar e termina sem falar com o servidor.
        val sent = a.repo.vault.value
        a.repo.updateSettings { it.copy(blockScreenshots = !it.blockScreenshots) }
        runCurrent()
        a.repo.applyMerged { it.copy(settings = sent.settings, settingsUpdatedAt = sent.settingsUpdatedAt) }
        val calls = server.calls
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(calls, server.calls)
        assertTrue(a.sync.vaultGone.value)
        assertEquals(CloudStatus.Failed("O cofre não existe mais na nuvem."), a.sync.status.value)
        assertEquals("O cofre não existe mais na nuvem.", a.cloud.lastError)
    }

    @Test
    fun aNotFoundWhenDeletingAnOldVaultIsNotTheActiveVaultGone() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.failDeleteWith = CloudException(404)
        a.sync.regenerate()
        runCurrent()
        assertTrue(a.cloud.pendingDeletes.isEmpty())
        assertFalse(a.sync.vaultGone.value)
        assertIs<CloudStatus.Saved>(a.sync.status.value)
    }

    @Test
    fun afterAPermanentErrorTheNextUnlockRetries() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        server.failWith = CloudException(413)
        a.repo.add(parsed("AWS"))
        advanceTimeBy(2_100)
        runCurrent()
        assertIs<CloudStatus.Failed>(a.sync.status.value)

        server.failWith = null
        a.sync.onUnlocked()
        runCurrent()
        assertIs<CloudStatus.Saved>(a.sync.status.value)
        assertEquals(listOf("AWS", "GitHub"), latest(server, a).issuers())
    }

    /** Envia o que estiver pendente em cada aparelho e depois busca a nuvem em cada um, na ordem dada. */
    private fun TestScope.cycle(vararg phones: Phone) {
        advanceTimeBy(3_000)
        runCurrent()
        phones.forEach {
            it.sync.onUnlocked()
            advanceTimeBy(3_000)
            runCurrent()
        }
    }

    private val Phone.nickname get() = repo.vault.value.accounts.single().nickname

    private suspend fun Phone.rename(nickname: String) = repo.updateAccount(repo.vault.value.accounts.single().id) { it.copy(nickname = nickname) }

    @Test
    fun anEditMadeAfterSeeingAFastClocksStampWinsOnEveryPhone() = runTest {
        val server = server()
        val fast = phone(server, "GitHub", skew = 365 * DAY / 1_000)
        val words = fast.sync.activate()
        val a = phone(server)
        a.sync.restore(words)
        runCurrent()

        a.rename("trabalho")
        cycle(fast, a)

        assertEquals("trabalho", fast.nickname)
        assertEquals("trabalho", a.nickname)
    }

    @Test
    fun restoringAVersionBeatsAFastClocksDeletionOnEveryPhone() = runTest {
        val server = server()
        val fast = phone(server, "GitHub", skew = 365 * DAY / 1_000)
        val words = fast.sync.activate()
        val a = phone(server)
        a.sync.restore(words)
        runCurrent()
        fast.repo.delete(fast.repo.vault.value.accounts.single().id)
        cycle(a)
        assertEquals(emptyList(), a.issuers)

        a.sync.restoreVersion(1)
        cycle(fast, a)

        assertEquals(listOf("GitHub"), fast.issuers)
        assertEquals(listOf("GitHub"), a.issuers)
    }

    @Test
    fun aSlowClocksEditAfterSeeingANewerStampIsNotLost() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        val words = a.sync.activate()
        val slow = phone(server, skew = -3_600)
        slow.sync.restore(words)
        advanceTimeBy(MINUTE)
        a.rename("de A")
        cycle(slow)
        assertEquals("de A", slow.nickname)

        slow.rename("do lento")
        cycle(a, slow)

        assertEquals("do lento", a.nickname)
        assertEquals("do lento", slow.nickname)
    }

    @Test
    fun collapsingAGroupOrRecordingABackupSendsNothing() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.repo.upsertGroup(dev.sid.klefki.model.Group("g", "Trabalho"), a.repo.vault.value.accounts.map { it.id })
        a.sync.activate()
        runCurrent()
        val calls = server.calls

        a.repo.setGroupExpanded("g", false)
        a.repo.updateSettings { it.copy(lastBackupAt = now(), lastBackupAccounts = 1, cloudAskDismissed = true) }
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(calls, server.calls)
        assertNull(a.cloud.dirtySince)
    }

    @Test
    fun aPendingMarkWithNothingNewIsClearedWithoutSendingAfterARestart() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        // Como um aparelho v0.3.1 depois de fechar um grupo: a marca de pendente fica gravada, o conteúdo é o da nuvem.
        a.repo.setCloud { it!!.copy(dirtySince = now()) }
        val restarted = CloudSync(a.repo, server, scope = backgroundScope, clockSeconds = { now() })
        runCurrent()

        restarted.onUnlocked()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(1, server.versionCount())
        assertNull(a.cloud.dirtySince)
    }

    @Test
    fun aSchema1CopyWithTheSameContentIsNotRewrittenAsSchema2() = runTest {
        val server = server()
        val a = phone(server, "GitHub")
        a.sync.activate()
        // A nuvem como a v0.4.0 a deixou: o mesmo conteúdo no esquema 1. Só uma mudança de verdade a leva ao esquema 2,
        // que tira os aparelhos v0.4.0 da sincronização.
        val keys = CloudCrypto.keys(b64u.decode(a.cloud.rootB64))
        val stored = server.vaults.getValue(keys.vaultId)
        val v1 = VaultCodec.encode(a.repo.vault.value.syncable()).decodeToString()
            .replace("\"version\":2", "\"version\":1")
            .replace(",\"pinned\":false,\"pinnedUpdatedAt\":0,\"trashUpdatedAt\":0", "")
            .replace(",\"trash\":[]", "")
        stored.versions[0] = Remote(1, CloudCrypto.seal(keys, 1, v1.encodeToByteArray()), now())
        a.repo.setCloud { it!!.copy(dirtySince = now()) }
        val restarted = CloudSync(a.repo, server, scope = backgroundScope, clockSeconds = { now() })
        runCurrent()

        restarted.onUnlocked()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(1, server.versionCount())
        assertEquals(v1, CloudCrypto.open(keys, 1, stored.versions.single().blob).decodeToString())
    }

    private fun FakeCloudClient.allVersions() = vaults.values.sumOf { it.versions.size }

    @Test
    fun aFastClockAndACorrectClockStopUploadingWhenNothingChanges() = runTest {
        val server = server()
        val a = phone(server, "GitHub", "Banco")
        a.repo.delete(a.repo.vault.value.accounts.first { it.issuer == "Banco" }.id)
        val words = a.sync.activate()
        val fast = phone(server, skew = 365 * DAY / 1_000)
        fast.sync.restore(words)
        runCurrent()
        fast.rename("x")
        cycle(fast, a)
        a.repo.updateSettings { it.copy(blockScreenshots = !it.blockScreenshots) }
        cycle(a, fast)

        val before = server.allVersions()
        repeat(5) { cycle(a, fast) }
        assertEquals(before, server.allVersions())
    }

    @Test
    fun aSlowClockAndACorrectClockStopUploadingWhenNothingChanges() = runTest {
        val server = server()
        val a = phone(server, "GitHub", "Banco", "X")
        a.repo.delete(a.repo.vault.value.accounts.first { it.issuer == "Banco" }.id)
        val words = a.sync.activate()
        val slow = phone(server, skew = -100 * DAY / 1_000)
        slow.sync.restore(words)
        runCurrent()
        advanceTimeBy(91 * DAY)
        runCurrent()
        a.repo.delete(a.repo.vault.value.accounts.first { it.issuer == "X" }.id)
        cycle(a, slow)

        val before = server.allVersions()
        repeat(5) { cycle(a, slow) }
        assertEquals(before, server.allVersions())
    }

    @Test
    fun twoEditsWithTheSameStampEndTheSameOnEveryPhone() = runTest {
        val server = server()
        val fast = phone(server, "GitHub", skew = 365 * DAY / 1_000)
        val words = fast.sync.activate()
        val a = phone(server).also { it.sync.restore(words) }
        val b = phone(server).also { it.sync.restore(words) }
        cycle(a, b)
        server.failWith = IOException("sem rede")
        a.rename("de A")
        advanceTimeBy(MINUTE)
        b.rename("de B")
        advanceTimeBy(10 * MINUTE)
        server.failWith = null
        assertEquals(a.repo.vault.value.accounts.single().updatedAt, b.repo.vault.value.accounts.single().updatedAt)
        cycle(a, b, fast)

        val before = server.allVersions()
        repeat(5) { cycle(a, b, fast) }
        assertEquals(before, server.allVersions())
        assertEquals(1, setOf(a.nickname, b.nickname, fast.nickname).size)
    }
}
