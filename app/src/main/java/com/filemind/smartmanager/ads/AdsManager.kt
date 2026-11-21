package com.filemind.smartmanager.ads

import android.content.Context
import android.app.Activity
import com.filemind.smartmanager.BuildConfig
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.StartAppSDK

/**
 * Single integration point for Start.io. App ID: local.properties (startio.appId) > env STARTIO_APP_ID > project default.
 * Put `startio.appId=` (empty) in local.properties to disable ads entirely.
 * Debug builds always use Start.io TEST ads. No banners: at most 3 full-screen ads per day, spread over the day (core/AdSchedule),
 * shown only when the user comes back to the home screen, never during move/replace/delete/organize operations (see [canShowAds]).
 */
object AdsManager {
    val isConfigured: Boolean get() = BuildConfig.STARTIO_APP_ID.isNotBlank()

    @Volatile var fileOperationInProgress: Boolean = false
    @Volatile var appStartMs: Long = System.currentTimeMillis()

    fun canShowAds(): Boolean = isConfigured && !fileOperationInProgress

    fun init(context: Context) {
        if (!isConfigured) return
        // Per official Start.io docs (initParams). Return ads are disabled. Start.io's own consent dialog stays at its default (enabled).
        StartAppSDK.setTestAdsEnabled(BuildConfig.DEBUG)
        StartAppSDK.initParams(context.applicationContext, BuildConfig.STARTIO_APP_ID)
            .setReturnAdsEnabled(false)
            .init()
    }

    /** Full-screen ad. Called only by AppViewModel.maybeShowAd, which enforces the daily schedule (core/AdSchedule). */
    fun showInterstitial(activity: Activity) {
        try { StartAppAd.showAd(activity) } catch (e: Throwable) { /* ads must never crash the app */ }
    }
}
