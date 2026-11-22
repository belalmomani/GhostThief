package com.ghostthief.game

import com.ghostthief.game.ads.AdPolicy
import org.junit.Assert.*
import org.junit.Test

class AdLimitTest {
    private val min = AdPolicy.MIN_GAP_MS
    private fun policy(env: Env) = AdPolicy(env.clock, min, env.settings, AdPolicy.MAX_PER_DAY)

    @Test fun constants_threePerDay_spacedAcrossTheDay() {
        assertEquals(3, AdPolicy.MAX_PER_DAY)
        assertTrue(AdPolicy.MIN_GAP_MS >= 30 * 60_000L)
    }

    @Test fun stopsAfterThreePerDay_andResetsNextDay() {
        val env = Env(); val p = policy(env)
        repeat(3) {
            assertTrue("ad #${it + 1}", p.canShowInterstitial(true, true, false))
            p.markShown()
            env.clock.now += min                       // مرّ الفاصل المطلوب
        }
        assertEquals(3, p.shownToday())
        assertFalse(p.canShowInterstitial(true, true, false))   // الرابع في نفس اليوم ممنوع
        env.clock.now += 86_400_000L                            // يوم جديد
        assertEquals(0, p.shownToday())
        assertTrue(p.canShowInterstitial(true, true, false))
    }

    @Test fun enforcesMinimumGapBetweenAds() {
        val env = Env(); val p = policy(env)
        p.markShown()
        env.clock.now += min - 1
        assertFalse(p.canShowInterstitial(true, true, false))
        env.clock.now += 1
        assertTrue(p.canShowInterstitial(true, true, false))
    }

    @Test fun limitSurvivesAppRestart() {
        val env = Env()
        repeat(3) { policy(env).markShown(); env.clock.now += min }   // كل مرة "تشغيل جديد" للتطبيق
        assertFalse(policy(env).canShowInterstitial(true, true, false))
        assertEquals(3, policy(env).shownToday())
    }

    @Test fun neverDuringBusyGameOrWhenAdNotReady() {
        val env = Env(); val p = policy(env)
        assertFalse(p.canShowInterstitial(true, true, true))
        assertFalse(p.canShowInterstitial(true, false, false))
        assertFalse(p.canShowInterstitial(false, true, false))
    }

    @Test fun clockMovedBackwardsDoesNotBlockForever() {
        val env = Env(); val p = policy(env)
        p.markShown()
        env.clock.now -= 5 * 86_400_000L
        assertTrue(p.canShowInterstitial(true, true, false))
    }

    @Test fun oldConstructorStillWorks() {
        val clock = FakeClock(); val p = AdPolicy(clock, 180_000L)
        assertTrue(p.canShowInterstitial(true, true, false)); p.markShown()
        assertFalse(p.canShowInterstitial(true, true, false))
        clock.now += 180_000L
        assertTrue(p.canShowInterstitial(true, true, false))
    }
}
