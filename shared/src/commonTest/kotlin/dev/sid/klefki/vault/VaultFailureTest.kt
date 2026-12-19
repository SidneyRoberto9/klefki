package dev.sid.klefki.vault

import dev.sid.klefki.cloud.CloudException
import dev.sid.klefki.cloud.CloudFormatTooNew
import dev.sid.klefki.cloud.CloudSyncError
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VaultFailureTest {
    @Test
    fun eachKnownExceptionMapsToItsKind() {
        assertEquals(VaultFailure.Io, VaultFailure.of(IOException("disco cheio")))
        assertEquals(VaultFailure.Corrupt, VaultFailure.of(UnreadableVault()))
        assertEquals(VaultFailure.Corrupt, VaultFailure.of(VaultError.Corrupt()))
        assertEquals(VaultFailure.TooNew, VaultFailure.of(VaultError.UnsupportedVersion(9)))
        assertEquals(VaultFailure.TooNew, VaultFailure.of(CloudFormatTooNew()))
        assertEquals(VaultFailure.Locked, VaultFailure.of(IllegalStateException("fechado")))
        assertEquals(VaultFailure.Invalid, VaultFailure.of(IllegalArgumentException("segredo")))
        assertEquals(VaultFailure.Invalid, VaultFailure.of(NoSuchElementException("sumiu")))
        assertEquals(VaultFailure.Server, VaultFailure.of(CloudException(500)))
        assertEquals(VaultFailure.Server, VaultFailure.of(CloudSyncError("x")))
        assertEquals(VaultFailure.Unexpected, VaultFailure.of(RuntimeException("?")))
    }

    @Test
    fun diagnosticsKeepTheLastFailuresNewestFirstWithoutTheirMessages() {
        var now = 0L
        val d = Diagnostics({ now }, keep = 2)
        listOf("a", "b", "c").forEach { now += 1; d.record(it, IOException("segredo JBSWY3DP")) }
        d.record("cancelada", CancellationException("não conta"))

        assertEquals(listOf("c", "b"), d.recent.value.map { it.where })
        assertEquals(listOf(3L, 2L), d.recent.value.map { it.at })
        assertTrue(d.recent.value.none { "JBSWY3DP" in it.toString() })
    }
}
