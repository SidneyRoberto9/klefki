package dev.sid.klefki.ui.screens.computers

import dev.sid.klefki.model.Computer
import dev.sid.klefki.pairing.PairingCrypto
import dev.sid.klefki.pairing.RelayException
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.pairing.Slot
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CHANNEL = "pAAAAAAAAAAAAAAAAAAAAA"
private const val NOW = 1_702_564_800_000L // 14 dez 2023, 14:40 UTC
private const val MINUTE = 60_000L
private const val DAY = 86_400_000L

class ComputersStateTest {
    private class Env(val platform: FakePlatform, val repo: VaultRepository, val state: ComputersState, val paired: IntArray)

    private suspend fun env(now: () -> Long = { NOW }): Env {
        val platform = FakePlatform()
        val repo = VaultRepository(platform.secureStore) { NOW / 1_000 }
        repo.load()
        val handler = RequestHandler(repo, platform.relay, now)
        val paired = IntArray(1)
        return Env(platform, repo, ComputersState(repo, platform, handler, now) { paired[0]++ }, paired)
    }

    private suspend fun qr(name: String = "Notebook · Chrome", channel: String = CHANNEL): String {
        val pub = PairingCrypto.generateKeyPair().publicB64
        val n = name.replace(" ", "+").replace("·", "%C2%B7")
        return "klefki://pair?v=1&r=http%3A%2F%2Flocalhost%3A8787&c=$channel&k=$pub&n=$n"
    }

    @Test
    fun aQrThatIsNotKlefkiPairingIsRejectedWithoutTouchingTheRelay() = runTest {
        val e = env()
        listOf("https://example.com", "otpauth://totp/a?secret=JBSWY3DPEHPK3PXP", "klefki://pair?v=1&r=x").forEach {
            e.state.onScan(it)
            assertEquals(PairStatus.Failed("Este QR não é de uma extensão Klefki"), e.state.status.value, it)
            e.state.reset()
        }
        assertTrue(e.platform.relay.slots.isEmpty())
    }

    @Test
    fun scanningPairsTheComputerAndLeavesTheNotice() = runTest {
        val e = env()
        e.platform.relay.extensionConsumesPair = true
        assertEquals(PairStatus.Scanning, e.state.status.value)

        e.state.onScan(qr())

        assertEquals(PairStatus.Paired, e.state.status.value)
        assertEquals("Notebook · Chrome", e.repo.vault.value.computers.single().name)
        assertEquals("Notebook · Chrome pareado", e.state.notice.value)
        assertEquals(1, e.paired[0])
    }

    @Test
    fun theScreenShowsPairingWhileTheExtensionHasNotAnswered() = runTest {
        val e = env()
        val job = launch { e.state.onScan(qr()) }
        runCurrent()
        assertEquals(PairStatus.Pairing, e.state.status.value)

        e.state.onScan(qr("Outro", "qAAAAAAAAAAAAAAAAAAAAA")) // outro QR na câmera enquanto pareia: ignorado
        job.join()

        assertEquals(PairStatus.Failed("QR expirado. Abra o popup da extensão de novo."), e.state.status.value)
        assertTrue(e.repo.vault.value.computers.isEmpty())
        assertNull(e.platform.relay.slots[CHANNEL to Slot.PAIR])
        assertNull(e.platform.relay.slots["qAAAAAAAAAAAAAAAAAAAAA" to Slot.PAIR])
    }

    @Test
    fun aRelayThatIsDownIsAConnectionErrorThatTheRetryRecovers() = runTest {
        val e = env()
        val text = qr()
        e.platform.relay.failWith = RelayException(503)

        e.state.onScan(text)
        assertEquals(PairStatus.Failed("Sem conexão com o repasse.", retry = true), e.state.status.value)
        e.state.onScan(text) // a câmera continua vendo o mesmo QR: nada de novo até o botão
        assertEquals(PairStatus.Failed("Sem conexão com o repasse.", retry = true), e.state.status.value)

        e.platform.relay.failWith = null
        e.platform.relay.extensionConsumesPair = true
        e.state.retry()
        assertEquals(PairStatus.Paired, e.state.status.value)
        assertEquals(1, e.repo.vault.value.computers.size)
    }

    @Test
    fun aNetworkExceptionIsAlsoAConnectionError() = runTest {
        val e = env()
        e.platform.relay.failWith = RuntimeException("unreachable")
        e.state.onScan(qr())
        assertEquals(PairStatus.Failed("Sem conexão com o repasse.", retry = true), e.state.status.value)
    }

    @Test
    fun aNewQrAfterAFailureIsProcessed() = runTest {
        val e = env()
        e.state.onScan("https://example.com")
        e.platform.relay.extensionConsumesPair = true
        e.state.onScan(qr())
        assertEquals(PairStatus.Paired, e.state.status.value)
    }

    @Test
    fun removingDeletesTheComputer() = runTest {
        val e = env()
        e.repo.addComputer(Computer(CHANNEL, "Notebook · Chrome", "http://relay", "k", NOW))
        e.state.remove(CHANNEL)
        assertTrue(e.repo.vault.value.computers.isEmpty())
    }

    @Test
    fun theRowTellsWhenItWasPairedAndWhenItLastAsked() = runTest {
        val e = env()
        val c = Computer(CHANNEL, "Notebook", "r", "k", NOW - 2 * DAY)
        assertEquals("Pareado em 12 dez · nenhum pedido ainda", e.state.details(c))
        assertEquals("Pareado em 12 dez · último pedido há 2 min", e.state.details(c.copy(lastRequestAt = NOW - 2 * MINUTE)))
        assertEquals("Pareado em 12 dez · último pedido há 3 h", e.state.details(c.copy(lastRequestAt = NOW - 3 * 60 * MINUTE)))
        assertEquals("Pareado em 12 dez · último pedido há 1 dia", e.state.details(c.copy(lastRequestAt = NOW - DAY)))
        assertEquals("Pareado em 12 dez · último pedido há 6 dias", e.state.details(c.copy(lastRequestAt = NOW - 6 * DAY)))
        assertEquals("Pareado em 12 dez · último pedido agora há pouco", e.state.details(c.copy(lastRequestAt = NOW - 10_000)))
    }

    @Test
    fun theDateFollowsTheDeviceTimeZone() = runTest {
        val e = env()
        e.platform.clockSettings.utcOffsetSeconds = -3 * 3_600
        // 14 dez 00:30 UTC é 13 dez 21:30 em UTC-3.
        val c = Computer(CHANNEL, "Notebook", "r", "k", 1_702_513_800_000L)
        assertEquals("Pareado em 13 dez · nenhum pedido ainda", e.state.details(c))
    }

    @Test
    fun settingsSummarisesHowManyComputersArePaired() = runTest {
        val e = env()
        val a = Computer(CHANNEL, "Notebook · Chrome", "r", "k", NOW)
        assertEquals("Nenhum pareado", e.state.summary(emptyList()))
        assertEquals("1 computador · Notebook · Chrome", e.state.summary(listOf(a)))
        assertEquals("2 computadores", e.state.summary(listOf(a, a.copy(channel = "x"))))
    }

    @Test
    fun aV2QrShowsTheCodeAndCancellingStoresNothing() = runTest {
        val e = env()
        val job = launch { e.state.onScan(qr() + "&p=2") }
        runCurrent()
        val confirm = e.state.status.value
        assertTrue(confirm is PairStatus.Confirm && Regex("[0-9]{3} [0-9]{3}").matches(confirm.code), "$confirm")
        e.state.onScan(qr("Outro", "qAAAAAAAAAAAAAAAAAAAAA")) // outro QR enquanto o código está na tela: ignorado
        e.state.confirmCode(false)
        job.join()
        assertEquals(PairStatus.Failed("Pareamento cancelado."), e.state.status.value)
        assertTrue(e.repo.vault.value.computers.isEmpty())
        assertNull(e.platform.relay.slots[CHANNEL to Slot.PAIR])
    }

    @Test
    fun aV2ComputerRemovedHereLeavesTheListButWaitsToTellTheExtension() = runTest {
        val e = env()
        e.repo.addComputer(Computer(CHANNEL, "Notebook · Chrome", "http://relay", "k", NOW, routeKeyB64 = "r"))
        e.state.remove(CHANNEL)
        assertEquals(NOW, e.repo.vault.value.computers.single().revokedAt)
        assertEquals("Nenhum pareado", e.state.summary(e.repo.vault.value.computers))
        assertTrue(e.state.listed(e.repo.vault.value.computers).isEmpty())
    }
}
