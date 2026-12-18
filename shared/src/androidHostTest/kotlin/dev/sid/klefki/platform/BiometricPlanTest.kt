package dev.sid.klefki.platform

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import kotlin.test.Test
import kotlin.test.assertEquals

class BiometricPlanTest {
    private val pre30 = Build.VERSION_CODES.Q
    private val r = Build.VERSION_CODES.R

    @Test
    fun unknownStatusStillAsksTheSystemToAuthenticate() {
        assertEquals(BiometricPlan.Prompt, biometricPlan(BiometricManager.BIOMETRIC_STATUS_UNKNOWN, pre30) { false })
        assertEquals(BiometricPlan.Prompt, biometricPlan(BiometricManager.BIOMETRIC_STATUS_UNKNOWN, r) { false })
    }

    @Test
    fun securityUpdateRequiredFallsBackToTheScreenLockOnApi30AndAsksAnywayBefore() {
        assertEquals(BiometricPlan.DeviceCredentialOnly, biometricPlan(BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED, r) { false })
        assertEquals(BiometricPlan.Prompt, biometricPlan(BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED, pre30) { false })
    }

    @Test
    fun theOtherStatusesKeepTheirMeaning() {
        assertEquals(BiometricPlan.Prompt, biometricPlan(BiometricManager.BIOMETRIC_SUCCESS, pre30) { false })
        assertEquals(BiometricPlan.NoDeviceCredential, biometricPlan(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, r) { false })
        assertEquals(BiometricPlan.NoDeviceCredential, biometricPlan(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, r) { false })
        assertEquals(BiometricPlan.DeviceCredentialOnly, biometricPlan(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE, r) { true })
        assertEquals(BiometricPlan.Unavailable, biometricPlan(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE, r) { false })
        assertEquals(BiometricPlan.Unavailable, biometricPlan(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE, pre30) { true })
        assertEquals(BiometricPlan.Unavailable, biometricPlan(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED, r) { true })
    }

    @Test
    fun aSecuredDeviceNeverFallsIntoNoDeviceCredential() {
        assertEquals(BiometricPlan.DeviceCredentialOnly, biometricPlan(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, r) { true })
        assertEquals(BiometricPlan.Prompt, biometricPlan(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, pre30) { true })
    }

    @Test
    fun noCredentialPromptErrorsOnlyMeanNoLockWhenTheDeviceIsNotSecure() {
        listOf(BiometricPrompt.ERROR_NO_BIOMETRICS, BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL).forEach {
            assertEquals(AuthResult.NoDeviceCredential, promptError(it, "x") { false })
            assertEquals(AuthResult.Error("x"), promptError(it, "x") { true })
        }
        assertEquals(AuthResult.Canceled, promptError(BiometricPrompt.ERROR_USER_CANCELED, "x") { true })
    }
}
