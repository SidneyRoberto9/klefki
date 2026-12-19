package dev.sid.klefki.ui.screens.add

import dev.sid.klefki.platform.QrImageResult
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ScanStateTest {
    @Test
    fun theImagePickerRunsInsideExternalSoLeavingTheAppDoesNotLockIt() = runTest {
        val platform = FakePlatform()
        val visible = MutableStateFlow(true)
        val time = TestTimeSource()
        val app = AppState(platform, { 52_367L }, backgroundScope, visible = visible, start = Route.ScanQr, timeSource = time)
        app.repo.load()
        app.repo.updateSettings { it.copy(lockAfterSeconds = 0) }
        val gate = CompletableDeferred<Unit>()
        platform.qrImage.gate = gate
        platform.qrImage.result = QrImageResult.Found("otpauth://totp/GitHub:sid?secret=JBSWY3DPEHPK3PXP&issuer=GitHub")
        val scan = ScanState(app, backgroundScope)

        scan.pickImage()
        platform.qrImage.waiting.await()
        visible.value = false
        time += 1.seconds
        visible.value = true
        assertEquals(Route.ScanQr, app.route.value)

        gate.complete(Unit)
        testScheduler.runCurrent()
        assertIs<ScanResult.Found>(scan.result)
    }
}
