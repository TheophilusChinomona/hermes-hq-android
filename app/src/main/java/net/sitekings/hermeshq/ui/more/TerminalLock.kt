package net.sitekings.hermeshq.ui.more

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The Terminal's lock (upstream `TerminalUnlock`, docs/spec/terminal.md "Opening" and "Away"): the phone's biometrics or
 * its screen lock before a shell opens, and again when HQ comes back after being away. A phone with no screen lock set
 * counts as unlocked, as an iPhone without a passcode does. The platform's own prompt (no extra library).
 */
object TerminalUnlock {
    enum class Answer { UNLOCKED, REFUSED, UNAVAILABLE }

    /** ⋯'s switch. An iPhone says "Require Face ID"; a phone here may use a fingerprint, a face or its screen lock. */
    const val NAME = "Require Unlock"
    /** What unlocks it, inside a sentence ("Unlock with … to open the shell"). */
    const val MEANS = "your fingerprint, face or screen lock"
    const val CANT_CHECK = "This phone can’t check its fingerprint, face or screen lock right now. You can turn off Require Unlock in the ⋯ menu."

    /** A prompt's error as an answer: put away or locked out is a refusal; nothing to check with is unavailable. */
    fun answerFor(errorCode: Int): Answer = when (errorCode) {
        BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE, BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
        BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS, BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL,
        BiometricPrompt.BIOMETRIC_ERROR_UNABLE_TO_PROCESS, BiometricPrompt.BIOMETRIC_ERROR_NO_SPACE -> Answer.UNAVAILABLE
        else -> Answer.REFUSED
    }

    /** Asks with [reason] as the prompt's title. */
    suspend fun ask(context: Context, reason: String): Answer {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (keyguard != null && !keyguard.isDeviceSecure) return Answer.UNLOCKED
        return suspendCancellableCoroutine { done ->
            val cancel = CancellationSignal()
            done.invokeOnCancellation { cancel.cancel() }
            val prompt = try {
                BiometricPrompt.Builder(context).setTitle(reason).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    } else {
                        @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
                    }
                }.build()
            } catch (e: Exception) {
                Log.i(TAG, "unlock unavailable: ${e.javaClass.simpleName}")
                done.resume(Answer.UNAVAILABLE)
                return@suspendCancellableCoroutine
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (done.isActive) done.resume(Answer.UNLOCKED)
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Log.i(TAG, "unlock ended: $errorCode")
                    if (done.isActive) done.resume(answerFor(errorCode))
                }
            }
            try {
                prompt.authenticate(cancel, context.mainExecutor, callback)
            } catch (e: Exception) {
                Log.i(TAG, "unlock unavailable: ${e.javaClass.simpleName}")
                if (done.isActive) done.resume(Answer.UNAVAILABLE)
            }
        }
    }

    private const val TAG = "HQTerminal"
}
