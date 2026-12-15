package dev.sid.klefki.platform

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class AndroidBiometric(private val activity: FragmentActivity) : Biometric {
    // BIOMETRIC_STRONG | DEVICE_CREDENTIAL is rejected by androidx.biometric on API 28-29 (only WEAK | DEVICE_CREDENTIAL works there).
    private val authenticators =
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.P..Build.VERSION_CODES.Q) BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        else BIOMETRIC_STRONG or DEVICE_CREDENTIAL

    override suspend fun authenticate(title: String, subtitle: String): AuthResult = withContext(Dispatchers.Main.immediate) {
        // BiometricPrompt silently does nothing in these states, which would leave the caller waiting forever.
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || activity.supportFragmentManager.isStateSaved) {
            return@withContext AuthResult.Canceled
        }
        when (BiometricManager.from(activity).canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> prompt(title, subtitle, authenticators)
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> AuthResult.NoDeviceCredential
            // Biometric sensor busy or locked out: the screen lock still works (DEVICE_CREDENTIAL alone needs API 30+).
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isDeviceSecure()) prompt(title, subtitle, DEVICE_CREDENTIAL)
                else UNAVAILABLE
            else -> UNAVAILABLE
        }
    }

    override fun openSecuritySettings() {
        try {
            activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            // No settings app to open; nothing else to do.
        }
    }

    private fun isDeviceSecure() =
        (activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    private suspend fun prompt(title: String, subtitle: String, allowed: Int): AuthResult = suspendCancellableCoroutine { cont ->
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (cont.isActive) cont.resume(AuthResult.Success)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val result = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED -> AuthResult.Canceled
                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                    BiometricPrompt.ERROR_NO_BIOMETRICS -> AuthResult.NoDeviceCredential
                    else -> AuthResult.Error(errString.toString())
                }
                if (cont.isActive) cont.resume(result)
            }
        }
        try {
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(allowed)
                .build()
            cont.invokeOnCancellation { prompt.cancelAuthentication() }
            prompt.authenticate(info)
        } catch (e: RuntimeException) {
            if (cont.isActive) cont.resume(UNAVAILABLE)
        }
    }

    private companion object {
        val UNAVAILABLE = AuthResult.Error("Não foi possível usar o desbloqueio do aparelho.")
    }
}
