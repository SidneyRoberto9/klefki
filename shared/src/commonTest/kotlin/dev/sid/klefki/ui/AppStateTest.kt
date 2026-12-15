package dev.sid.klefki.ui

import dev.sid.klefki.testing.FakePlatform
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppStateTest {
    @Test
    fun startsLocked() {
        assertEquals(Route.Lock, AppState(FakePlatform(), { 0L }, TestScope()).route.value)
    }

    @Test
    fun navigationIsAStackAndPopFailsAtTheRoot() {
        val app = AppState(FakePlatform(), { 0L }, TestScope(), start = Route.Codes)
        assertEquals(Route.Codes, app.route.value)
        assertFalse(app.pop())

        app.push(Route.AddChoice)
        app.push(Route.EditAccount("a"))
        assertEquals(Route.EditAccount("a"), app.route.value)
        assertTrue(app.pop())
        assertEquals(Route.AddChoice, app.route.value)
        assertTrue(app.pop())
        assertFalse(app.pop())
        assertEquals(Route.Codes, app.route.value)
    }

    @Test
    fun pushingTheRouteAlreadyOnTopIsIgnored() {
        val app = AppState(FakePlatform(), { 0L }, TestScope(), start = Route.Codes)
        app.push(Route.Settings)
        app.push(Route.Settings)
        assertEquals(2, app.stack.value.size)
        assertTrue(app.pop())
        assertEquals(Route.Codes, app.route.value)
        assertFalse(app.pop())
    }

    @Test
    fun aLateNavigationAfterLockingCannotBypassTheLockScreen() {
        val app = AppState(FakePlatform(), { 0L }, TestScope(), start = Route.Codes)
        app.push(Route.Settings)
        app.lockNow()

        app.push(Route.AddChoice)
        app.replace(Route.Codes)
        app.push(Route.ShowSecret("a"))
        assertEquals(listOf<Route>(Route.Lock), app.stack.value)
    }

    @Test
    fun theScannerIsRefusedAboveTheLockScreen() {
        val app = AppState(FakePlatform(), { 0L }, TestScope())
        app.push(Route.ScanQr)
        app.replace(Route.ScanQr)
        assertEquals(listOf<Route>(Route.Lock), app.stack.value)
    }

    @Test
    fun theLockScreenStillReachesImportFromACorruptVault() {
        val app = AppState(FakePlatform(), { 0L }, TestScope())
        app.lock.importBackup()
        assertEquals(listOf(Route.Lock, Route.Import), app.stack.value)

        app.replace(Route.ScanQr)
        assertEquals(listOf(Route.Lock, Route.ScanQr), app.stack.value)
        app.push(Route.Import)
        assertEquals(listOf(Route.Lock, Route.ScanQr, Route.Import), app.stack.value)
    }
}
