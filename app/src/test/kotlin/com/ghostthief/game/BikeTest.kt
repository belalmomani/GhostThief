package com.ghostthief.game

import com.ghostthief.game.logic.BikeAnim
import com.ghostthief.game.logic.BikeTuning
import com.ghostthief.game.logic.BuyCheck
import com.ghostthief.game.logic.NetIdx
import com.ghostthief.game.logic.PoliceSquad
import com.ghostthief.game.logic.Progress
import com.ghostthief.game.logic.VehicleRules
import org.junit.Assert.*
import org.junit.Test

class BikeTest {
    // ---------- الشراء ----------
    @Test fun bikes_arePricedHighAndOutsideTheCarLadder() {
        for (id in listOf(VehicleRules.BIKE_POLICE, VehicleRules.BIKE_THIEF)) {
            assertTrue(VehicleRules.price(id) >= 3000)
            assertTrue(VehicleRules.price(id) > VehicleRules.price("sedan"))
            // لا يُشترط شراء المركبة السابقة في السلسلة
            assertEquals(BuyCheck.NOT_ENOUGH, VehicleRules.canBuy(id, Progress(points = VehicleRules.price(id) - 1)))
            assertEquals(BuyCheck.OK, VehicleRules.canBuy(id, Progress(points = VehicleRules.price(id))))
        }
    }

    @Test fun buyingBike_spendsPointsAndUnlocksOnlyThatBike() {
        val p = Progress(points = 5000)
        val after = VehicleRules.buy(VehicleRules.BIKE_THIEF, p)!!
        assertEquals(5000 - VehicleRules.price(VehicleRules.BIKE_THIEF), after.balance)
        assertTrue(VehicleRules.isUnlocked(VehicleRules.BIKE_THIEF, after))
        assertFalse(VehicleRules.isUnlocked(VehicleRules.BIKE_POLICE, after))
        assertEquals(BuyCheck.ALREADY_OWNED, VehicleRules.canBuy(VehicleRules.BIKE_THIEF, after))
        assertNull(VehicleRules.buy(VehicleRules.BIKE_THIEF, after))
        assertTrue(VehicleRules.isVehicleKey(VehicleRules.unlockKey(VehicleRules.BIKE_THIEF)))
    }

    @Test fun carLadderIsUnchanged() {
        assertEquals(BuyCheck.NEED_PREVIOUS, VehicleRules.canBuy("suv", Progress(points = 100_000)))
        assertEquals(BuyCheck.UNKNOWN, VehicleRules.canBuy("nope", Progress(points = 100_000)))
    }

    // ---------- حركة العجلات ----------
    @Test fun wheel_turnsWithDistanceAndStopsWhenStill() {
        val a = BikeAnim()
        a.update(100f, 100f, 1, 20f, 500f)               // أول تحديث: لا حركة
        val w0 = a.wheel
        a.update(100f, 100f, 1, 20f, 500f)
        assertEquals(w0, a.wheel, 0f); assertFalse(a.moving)
        a.update(140f, 100f, 1, 20f, 500f)               // 40px على عجلة نصف قطرها 20 = 2 راديان
        assertTrue(a.moving); assertEquals(2f, a.wheel - w0, 1e-3f)
        assertEquals(2f * BikeAnim.CRANK_RATIO, a.crank - 0.5f, 1e-3f)
    }

    @Test fun wheel_spinsBackwardWhenMovingAgainstFacing() {
        val a = BikeAnim()
        a.update(200f, 100f, 1, 20f, 500f)
        a.update(160f, 100f, 1, 20f, 500f)               // يتحرك يساراً وهو ينظر يميناً = رجوع
        // الزاوية ملفوفة في 0..2π: -2 راديان = 2π-2
        assertEquals((2.0 * Math.PI).toFloat() - 2f, a.wheel, 1e-3f)
    }

    @Test fun wheel_ignoresTeleportsAndStaysInRange() {
        val a = BikeAnim()
        a.update(0f, 0f, 1, 20f, 100f)
        a.update(900f, 0f, 1, 20f, 100f)                 // قفزة (إعادة تموضع) لا تُعدّ حركة
        assertFalse(a.moving); assertEquals(0f, a.wheel, 0f)
        var x = 0f
        repeat(500) { x += 7f; a.update(x % 80f, 0f, 1, 20f, 100f); assertTrue(a.wheel in 0f..(2.0 * Math.PI).toFloat()) }
    }

    @Test fun movingVerticallyKeepsWheelsTurningForward() {
        val a = BikeAnim()
        a.update(50f, 50f, -1, 20f, 500f)
        a.update(50f, 90f, -1, 20f, 500f)                // صعود/نزول بلا حركة أفقية
        assertEquals(2f, a.wheel, 1e-3f)
    }

    // ---------- السرعات ----------
    @Test fun speeds_policeBikeCatchesThiefBike_thiefBikeBeatsWalkingOfficer() {
        val thiefManual = 140f * 1.45f                          // سرعة الحرامي اليدوي العادية
        val thiefOnBike = thiefManual * BikeTuning.THIEF_SPEED
        val officerOnBike = BikeTuning.FOOT_OFFICER_SPEED * BikeTuning.POLICE_SPEED
        assertTrue(officerOnBike > thiefOnBike)                  // الشرطي الراكب يلحق بالحرامي الراكب
        assertTrue(thiefOnBike > BikeTuning.FOOT_OFFICER_SPEED)  // والحرامي الراكب يفلت من الشرطي الماشي
        assertEquals(PoliceSquad().speedPx, BikeTuning.FOOT_OFFICER_SPEED, 0f)
    }

    @Test fun engine_appliesBikeSpeedsOnlyWhenOwnedAndOn() {
        val env = Env()
        env.settings.thiefBikeOn = true; env.settings.policeBikeOn = true
        val noBikes = env.engine()
        assertFalse(noBikes.thiefBike); assertFalse(noBikes.policeBike)       // مفعّلة لكن غير مشتراة
        assertEquals(PoliceSquad().speedPx, noBikes.squad.speedPx, 0f)

        env.repo.save(Progress(points = 10_000))
        val owned = VehicleRules.buy(VehicleRules.BIKE_THIEF, env.repo.load())!!
        env.repo.save(VehicleRules.buy(VehicleRules.BIKE_POLICE, owned)!!)
        val e = env.engine()
        assertTrue(e.thiefBike); assertTrue(e.policeBike)
        assertEquals(BikeTuning.FOOT_OFFICER_SPEED * BikeTuning.POLICE_SPEED, e.squad.speedPx, 1e-3f)
        assertEquals(env.settings.speedPercent / 100f * BikeTuning.THIEF_SPEED, e.brain.config.speedScale, 1e-3f)

        env.settings.thiefBikeOn = false; e.applySettings()
        assertFalse(e.thiefBike)
        assertEquals(env.settings.speedPercent / 100f, e.brain.config.speedScale, 1e-3f)
    }

    @Test fun snapshot_carriesBikeFlags_andOlderHostsStillApply() {
        val env = Env()
        env.repo.save(Progress(points = 10_000))
        env.repo.save(VehicleRules.buy(VehicleRules.BIKE_POLICE, env.repo.load())!!)
        env.settings.policeBikeOn = true
        val host = env.engine()
        val snap = host.toSnapshot()
        assertEquals(NetIdx.I_COUNT, snap.i.size)
        assertEquals(1, snap.i[NetIdx.I_POLICE_BIKE]); assertEquals(0, snap.i[NetIdx.I_THIEF_BIKE])

        val guest = Env().engine().also { it.remoteClient = true }
        guest.applyRemoteSnapshot(snap)
        assertTrue(guest.policeBike); assertFalse(guest.thiefBike)

        // مضيف أقدم يرسل 20 عدداً فقط: تُقبل اللقطة وتُفترض الدراجتان false
        val old = com.ghostthief.game.net.Packet.Snapshot(snap.f, snap.i.copyOf(NetIdx.I_REQUIRED), snap.vehicle)
        guest.applyRemoteSnapshot(old)
        assertFalse(guest.policeBike)
    }

    @Test fun netIdx_bikeSlotsAreAfterTheRequiredOnes() {
        assertEquals(20, NetIdx.I_REQUIRED)
        assertTrue(NetIdx.I_THIEF_BIKE >= NetIdx.I_REQUIRED && NetIdx.I_POLICE_BIKE >= NetIdx.I_REQUIRED)
        assertTrue(NetIdx.I_THIEF_BIKE != NetIdx.I_POLICE_BIKE && maxOf(NetIdx.I_THIEF_BIKE, NetIdx.I_POLICE_BIKE) < NetIdx.I_COUNT)
    }
}
