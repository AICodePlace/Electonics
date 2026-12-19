package com.aicodeplace.imagegen

import android.os.SystemClock
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/** Fingerprint (or the phone's PIN) on opening the app and after a minute away. While it is on, the app's
 *  preview in the recent-apps screen is hidden, which also blocks screenshots inside the app. */
class AppLock(private val activity: FragmentActivity) {
    private val prefs = activity.getSharedPreferences("imagegen", 0)
    private var leftAt = 0L
    private var prompting = false

    var enabled by mutableStateOf(prefs.getBoolean("lock_on", false))
        private set
    var locked by mutableStateOf(false)
        private set

    /** The phone has a fingerprint, face or screen lock set up. */
    val available get() = BiometricManager.from(activity).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS

    fun setOn(on: Boolean) {
        enabled = on
        prefs.edit().putBoolean("lock_on", on).apply()
        secure()
        if (!on) locked = false
    }

    fun onCreate() { secure(); if (enabled && available) locked = true }

    fun onStart() {
        if (enabled && available && leftAt != 0L && SystemClock.elapsedRealtime() - leftAt > TIMEOUT_MS) locked = true
        if (locked) unlock()
    }

    fun onStop() { if (!locked) leftAt = SystemClock.elapsedRealtime() }

    fun unlock() {
        if (!enabled || !available) { locked = false; return }
        if (prompting) return
        prompting = true
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false; locked = false; leftAt = 0L
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
        }).authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock ImageGen")
            .setAllowedAuthenticators(AUTH)
            .build())
    }

    private fun secure() {
        if (enabled) activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    companion object {
        private const val AUTH = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        private const val TIMEOUT_MS = 60_000L
    }
}
