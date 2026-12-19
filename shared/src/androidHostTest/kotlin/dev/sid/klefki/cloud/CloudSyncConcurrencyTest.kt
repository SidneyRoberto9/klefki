package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.testing.FakeCloudClient
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// O trabalho da nuvem mexe em estado simples (`synced`, `seen`, `failures`): nunca pode rodar em duas threads ao mesmo tempo,
// seja qual for o dispatcher do escopo que o app entrega.
class CloudSyncConcurrencyTest {
    private class Counting(private val pool: CoroutineDispatcher) : CoroutineDispatcher() {
        private val active = AtomicInteger()
        val peak = AtomicInteger()

        override fun dispatch(context: CoroutineContext, block: Runnable) = pool.dispatch(context) {
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                block.run()
            } finally {
                active.decrementAndGet()
            }
        }
    }

    @Test
    fun cloudWorkNeverRunsOnTwoThreadsAtOnce() {
        val pool = Executors.newFixedThreadPool(4)
        val dispatcher = Counting(pool.asCoroutineDispatcher())
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val fake = FakeCloudClient()
        val slow = object : CloudClient by fake {
            override suspend fun get(server: String, id: String, token: String): Remote? {
                Thread.sleep(2)
                return fake.get(server, id, token)
            }
        }
        runBlocking(Dispatchers.Default) {
            val repo = VaultRepository(FakeSecureStore()) { 1_700_000_000L }
            repo.load()
            val sync = CloudSync(repo, slow, outer = scope, clockSeconds = { 1_700_000_000L })
            sync.activate()
            repeat(40) { sync.onUnlocked() }
            repeat(40) { sync.onReturned() }
            Thread.sleep(300)
        }
        scope.cancel()
        pool.shutdown()
        assertEquals(1, dispatcher.peak.get())
    }

    // O observador do cofre e o rastreador de status também são trabalho da nuvem: vão para o despachante de um só fio.
    @OptIn(ExperimentalCoroutinesApi::class)
    private class Splitting : CoroutineDispatcher() {
        val outer = AtomicInteger()
        val single = AtomicInteger()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            outer.incrementAndGet()
            Dispatchers.Default.dispatch(context, block)
        }

        override fun limitedParallelism(parallelism: Int, name: String?): CoroutineDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                single.incrementAndGet()
                Dispatchers.Default.dispatch(context, block)
            }
        }
    }

    @Test
    fun theVaultObserverAndTheTrackerRunOnTheSingleThreadDispatcher() {
        val dispatcher = Splitting()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        runBlocking(Dispatchers.Default) {
            val repo = VaultRepository(FakeSecureStore()) { 1_700_000_000L }
            repo.load()
            CloudSync(repo, FakeCloudClient(), outer = scope, clockSeconds = { 1_700_000_000L })
            repo.updateSettings { it.copy(lockAfterSeconds = 300) }
            Thread.sleep(200)
        }
        scope.cancel()
        assertEquals(0, dispatcher.outer.get())
        assertTrue(dispatcher.single.get() > 0)
    }
}
