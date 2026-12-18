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

/** What to do for a `canAuthenticate` status. */
internal enum class BiometricPlan { Prompt, DeviceCredentialOnly, NoDeviceCredential, Unavailable }

internal fun biometricPlan(status: Int, sdk: Int, deviceSecure: () -> Boolean): BiometricPlan {
    val hasCredentialOnly = sdk >= Build.VERSION_CODES.R // DEVICE_CREDENTIAL alone needs API 30+
    return when (status) {
        BiometricManager.BIOMETRIC_SUCCESS,
        // Status could not be determined: let the system prompt decide, rather than lock the user out for good.
        BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> BiometricPlan.Prompt
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        // "Sem bloqueio" só vale com o aparelho sem tela de bloqueio; com PIN/padrão o sistema decide.
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> when {
            !deviceSecure() -> BiometricPlan.NoDeviceCredential
            hasCredentialOnly -> BiometricPlan.DeviceCredentialOnly
            else -> BiometricPlan.Prompt
        }
        // A pending security update disables the biometric sensor only; the screen lock still works.
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
            if (hasCredentialOnly) BiometricPlan.DeviceCredentialOnly else BiometricPlan.Prompt
        // Biometric sensor busy or locked out: the screen lock still works.
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
            if (hasCredentialOnly && deviceSecure()) BiometricPlan.DeviceCredentialOnly else BiometricPlan.Unavailable
        else -> BiometricPlan.Unavailable
    }
}

internal fun promptError(errorCode: Int, message: String, deviceSecure: () -> Boolean): AuthResult = when (errorCode) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    BiometricPrompt.ERROR_CANCELED -> AuthResult.Canceled
    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
    BiometricPrompt.ERROR_NO_BIOMETRICS -> if (deviceSecure()) AuthResult.Error(message) else AuthResult.NoDeviceCredential
    else -> AuthResult.Error(message)
}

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
        when (biometricPlan(BiometricManager.from(activity).canAuthenticate(authenticators), Build.VERSION.SDK_INT, ::isDeviceSecure)) {
            BiometricPlan.Prompt -> prompt(title, subtitle, authenticators)
            BiometricPlan.DeviceCredentialOnly -> prompt(title, subtitle, DEVICE_CREDENTIAL)
            BiometricPlan.NoDeviceCredential -> AuthResult.NoDeviceCredential
            BiometricPlan.Unavailable -> UNAVAILABLE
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
                val result = promptError(errorCode, errString.toString(), ::isDeviceSecure)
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
