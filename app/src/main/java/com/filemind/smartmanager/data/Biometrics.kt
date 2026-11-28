package com.filemind.smartmanager.data

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/** Fingerprint / face / device PIN prompt using the framework API (no extra library). Android 9+; on Android 11+ the device PIN is accepted as a fallback. */
object Biometrics {
    fun authenticate(activity: Activity, title: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 29) { onError("الخزنة تتطلب أندرويد 10 أو أحدث"); return }
        val km = activity.getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isDeviceSecure) { onError("فعّل قفل الشاشة (بصمة أو رمز) من إعدادات الجهاز أولاً"); return }
        val ex = activity.mainExecutor
        val b = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle("للدخول إلى ملفاتك المشفّرة")
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else b.setNegativeButton("إلغاء", ex) { _, _ -> onError("أُلغي التحقق") }
        b.build().authenticate(CancellationSignal(), ex, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onSuccess() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { onError(errString?.toString() ?: "تعذر التحقق") }
        })
    }
}
