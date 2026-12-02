package com.ghostthief.game.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.ghostthief.game.BuildConfig
import com.ghostthief.game.data.Settings
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback

/**
 * نكهة ads: Google AdMob وهي من شبكات برنامج Families المعتمدة في Google Play. اللعبة موجهة للأطفال فنضبط:
 * معاملة child-directed (COPPA) وأعلى تصنيف محتوى G. المعرّفات الافتراضية معرّفات اختبار Google الرسمية
 * (تُستبدل بمعرّفاتك من gradle.properties). بلا إذن AD_ID (يُحذف في manifest هذه النكهة).
 */
/** وحدات الاختبار الرسمية من Google: تُستخدم في نسخ debug حتى لا نعرض/ننقر إعلانات حقيقية أثناء التجربة. */
private object AdUnits {
    private const val TEST_BANNER = "ca-app-pub-3940256099942544/9214589741"
    private const val TEST_INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"
    private const val TEST_REWARDED = "ca-app-pub-3940256099942544/5224354917"
    private val useTest = BuildConfig.DEBUG && !BuildConfig.ADMOB_REAL_IN_DEBUG
    val banner: String get() = if (useTest) TEST_BANNER else BuildConfig.ADMOB_BANNER_ID
    val interstitial: String get() = if (useTest) TEST_INTERSTITIAL else BuildConfig.ADMOB_INTERSTITIAL_ID
    val rewarded: String get() = if (useTest) TEST_REWARDED else BuildConfig.ADMOB_REWARDED_ID
}

object AdsFactory {
    fun create(context: Context, settings: Settings): AdsController =
        SafeAdsController(
            AdMobAds(
                context.applicationContext, settings,
                AdPolicy(minIntervalMs = AdPolicy.MIN_GAP_MS, settings = settings, maxPerDay = AdPolicy.MAX_PER_DAY)
            )
        )
}

private class AdMobAds(
    private val appContext: Context,
    private val settings: Settings,
    private val policy: AdPolicy
) : AdsController {

    override val available = true
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var started = false
    @Volatile private var sdkReady = false
    private var interstitial: InterstitialAd? = null
    private var loadingInterstitial = false
    private var banner: AdView? = null

    private fun request() = AdRequest.Builder().build()

    override fun init(activity: Activity) {
        if (!settings.adsEnabled || started) return
        started = true
        // الإعدادات تُضبط قبل التهيئة وقبل أي طلب إعلان: معاملة موجهة للأطفال + محتوى مناسب للجميع فقط
        MobileAds.setRequestConfiguration(
            RequestConfiguration.Builder()
                .setTagForChildDirectedTreatment(RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE)
                .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                .build()
        )
        Thread {
            try {
                MobileAds.initialize(appContext) { main.post { sdkReady = true; loadInterstitial() } }
            } catch (_: Throwable) { started = false }
        }.start()
    }

    // ---- البانر: صغير أسفل شاشة اللعب ----
    override fun attachBanner(container: ViewGroup) {
        if (!settings.adsEnabled) { container.visibility = View.GONE; return }
        container.visibility = View.VISIBLE
        if (banner != null) return
        val view = AdView(container.context)
        view.setAdSize(AdSize.BANNER)
        view.adUnitId = AdUnits.banner
        container.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        banner = view
        view.loadAd(request())
    }

    override fun detachBanner() {
        banner?.let { b ->
            try { b.destroy() } catch (_: Throwable) {}
            (b.parent as? ViewGroup)?.removeView(b)
        }
        banner = null
    }

    // ---- البيني: عند الخروج من اللعبة فقط، وفق AdPolicy (3 يومياً وبفاصل) ----
    private fun loadInterstitial() {
        if (!settings.adsEnabled || !sdkReady || loadingInterstitial || interstitial != null) return
        loadingInterstitial = true
        InterstitialAd.load(appContext, AdUnits.interstitial, request(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad; loadingInterstitial = false }
            override fun onAdFailedToLoad(error: LoadAdError) { interstitial = null; loadingInterstitial = false }
        })
    }

    override fun maybeShowInterstitial(activity: Activity, gameBusy: Boolean, onDone: () -> Unit) {
        val ad = interstitial
        if (ad == null || !policy.canShowInterstitial(settings.adsEnabled, true, gameBusy)) {
            loadInterstitial()
            onDone()
            return
        }
        interstitial = null
        var done = false
        fun finish() { if (done) return; done = true; loadInterstitial(); onDone() }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            // يُحتسب الإعلان فقط إذا ظهر فعلاً (إعلان يفشل عرضه لا يستهلك حصة اليوم)
            override fun onAdShowedFullScreenContent() { policy.markShown() }
            override fun onAdDismissedFullScreenContent() { finish() }
            override fun onAdFailedToShowFullScreenContent(error: AdError) { finish() }
        }
        try { ad.show(activity) } catch (_: Throwable) { finish() }
    }

    // ---- المكافأة (اختيارية، في المرآب): لا مكافأة إلا إذا نال الطفل المكافأة فعلاً ----
    override val rewardedSupported = true

    override fun showRewarded(activity: Activity, onReward: () -> Unit, onFail: () -> Unit) {
        if (!settings.adsEnabled || !sdkReady) { onFail(); return }
        var earned = false
        var finished = false
        fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            main.removeCallbacksAndMessages(null)
            if (ok) onReward() else onFail()
        }
        main.postDelayed({ finish(false) }, 12_000L) // مهلة التحميل
        RewardedAd.load(activity, AdUnits.rewarded, request(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) {
                if (finished) return
                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdShowedFullScreenContent() { main.removeCallbacksAndMessages(null) }
                    override fun onAdDismissedFullScreenContent() { finish(earned) }
                    override fun onAdFailedToShowFullScreenContent(error: AdError) { finish(false) }
                }
                try { ad.show(activity) { earned = true } } catch (_: Throwable) { finish(false) }
            }
            override fun onAdFailedToLoad(error: LoadAdError) { finish(false) }
        })
    }
}
