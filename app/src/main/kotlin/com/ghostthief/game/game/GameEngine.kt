package com.ghostthief.game.game

import com.ghostthief.game.data.ProgressRepository
import com.ghostthief.game.data.Settings
import com.ghostthief.game.logic.*
import com.ghostthief.game.net.NetProtocol
import com.ghostthief.game.net.Packet
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.min
import kotlin.random.Random

enum class GameMessage { CAUGHT, CAUGHT_BONUS, ACHIEVEMENT, CIRCLE_FAILED, ESCAPED, TRY_AGAIN, SEEK_START, FOUND, NOT_HERE, OUCH, POLICE_ARREST, STOLEN, RECOVERED, GUARD_START, GUARD_OK, ROUND_POLICE, HEIST_START, RESCUED, ESCAPED_LOOT, STASHED, DROPPED_LOOT }

interface GameListener {
    fun onMessage(msg: GameMessage, points: Int = 0)
    fun onSound(effect: SoundEffect)
    /** رسائل السرقة التي تحتوي اسم الغنيمة. */
    fun onLootMessage(msg: GameMessage, name: String, points: Int = 0) {}
    /** تشغيل/إيقاف صوت متكرر (يُستدعى عند تغيّر الحالة فقط، وليس كل إطار). rate = سرعة التشغيل (طبقة المحرك). */
    fun onLoop(sound: LoopSound, on: Boolean, rate: Float = 1f) {}
}

enum class SoundEffect { POP, CATCH, FAIL, ESCAPE, OUCH, CLANG, DING }

/** أصوات متكررة (حلقات): الصفارة ومحرك السيارة. */
enum class LoopSound { SIREN, ENGINE }

/** أيقونة «غنيمة» داخل مشهد اللعبة (تمثيلية فقط؛ لا علاقة لها بأيقونات شاشة الهاتف الحقيقية). */
class SceneIcon(val loot: Loot) {
    var x = 0f
    var y = 0f
    /** true = داخل كيس الحرامي (تختفي من المشهد حتى يُقبض عليه). */
    var stolen = false
    /** وميض عند عودتها بعد استعادتها (1 → 0). */
    var pop = 0f
}

/** مكان اختباء في وضع البحث. الاسم يأتي من مجلد اختاره المستخدم (يبقى في الذاكرة فقط). */
class SeekSpot(val x: Float, val y: Float, val name: String) { var wrong = false }

/**
 * محرك اللعبة (بلا اعتماد على Android View): الحرامي، اللمس، القبض، السجن (قابل للسحب)، النقاط، وضع البحث.
 * كل أبعاد الساحة بالبكسل.
 */
class GameEngine(
    val settings: Settings,
    val progress: ProgressRepository,
    private val clock: Clock = Clock.System,
    private val rnd: Random = Random.Default
) {
    val brain = ThiefBrain(rnd, MotionConfig())
    val capture = CaptureController()
    val jail = JailTimer(clock)
    var listener: GameListener? = null

    var arenaW = 800f; private set
    var arenaH = 600f; private set
    var thiefRadius = 60f
    var jailW = 130f; var jailH = 160f
    var jailMargin = 16f
    var topInset = 0f
    var bottomInset = 0f

    /** الوضع العائم المدمج: الساحة = الشاشة كلها، ونوافذ صغيرة تتبع الحرامي. */
    var compact = false
    /** مقياس حجم الحرامي (للنافذة العائمة). */
    var sizeFactor = 1f

    // موضع السجن (يُحسب من الزاوية أو من الموضع المخصص الذي سحبه اللاعب)
    private var jailL = 0f
    private var jailT = 0f
    private var draggingJail = false
    private var dragDX = 0f
    private var dragDY = 0f
    private var jailDownX = 0f
    private var jailDownY = 0f
    private var jailDragMoved = false

    // لمس
    private val path = ArrayList<PathPoint>()
    private var pointerDown = false
    private var downOnThief = false
    private var downTime = 0f
    private var moved = false
    private var pathLength = 0f
    var threadProgress = 0f; private set
    val fingerPath: List<PathPoint> get() = path

    // وضع البحث
    /** أسماء عناصر المجلد الذي اختاره المستخدم (تُحمَّل في الذاكرة فقط). */
    var seekNames: List<String> = emptyList()
    var seekSpots: List<SeekSpot> = emptyList(); private set
    var seekActive = false; private set
    var seekRealIndex = -1; private set
    private var seekTime = 0f
    private var prevState = ThiefState.RUN

    // السرقة التمثيلية (اختيارية)
    /** الغنائم المتاحة (أسماء وأحجام فقط، في الذاكرة). */
    var loots: List<Loot> = emptyList()
        set(v) { field = v; rebuildSceneIcons() }
    /** أيقونات الغنائم الظاهرة في المشهد (حتى 8). المسروقة منها لا تُرسم حتى يُقبض على الحرامي. */
    var sceneIcons: List<SceneIcon> = emptyList(); private set
    var targetIcon: SceneIcon? = null; private set
    val stolenCount: Int get() = sceneIcons.count { it.stolen }
    private var heistTimer = 8f + rnd.nextFloat() * 8f

    // وضع الشرطي: الطفل يحرّك الشرطي بإصبعه للقبض على الحرامي ثم تأخذهما سيارة الشرطة إلى السجن
    val squad = PoliceSquad(rnd)
    var policeMode = false; private set
    /** مركبة الشرطة الحالية (المختارة من المرآب إن كانت مفتوحة). */
    var vehicle: VehicleSpec = Vehicles.byId("default"); private set
    val policeActive: Boolean get() = policeMode
    /** هل يركب الحرامي/الشرطي دراجة (مشتراة ومفعّلة)؟ على هاتف الضيف تأتي من لقطة المضيف. */
    var thiefBike = false; private set
    var policeBike = false; private set
    private var policeDown = false
    private var policePlaced = false

    var lastTickMs = 0L
    var paused = false
    private var playAcc = 0f

    // ---- لعب عبر الشبكة (هاتفان) ----
    /** true على هاتف الضيف: لا محاكاة هنا، فقط عرض ما يصل من المضيف. */
    var remoteClient = false
    /** يرسل إدخال الضيف إلى المضيف: (هل هو الحرامي؟، dx، dy). */
    var inputSink: ((Boolean, Float, Float) -> Unit)? = null
    var hideSink: (() -> Unit)? = null
    private var remoteHideReady = false
    private var remoteHideCooldown = 0f
    private var remoteJailMs = 0
    private var remoteJailActive = false

    fun thiefHideReady(): Boolean = if (remoteClient) remoteHideReady else brain.hideReady
    fun thiefHideCooldown(): Float = if (remoteClient) remoteHideCooldown else brain.hideCooldownSeconds
    fun jailRemainingMillis(): Long = if (remoteClient) remoteJailMs.toLong() else jail.remainingMillis()
    fun jailTimerActive(): Boolean = if (remoteClient) remoteJailActive else jail.isJailed

    /** لقطة حالة اللعبة لإرسالها للهاتف الآخر. */
    fun toSnapshot(): Packet.Snapshot {
        val f = FloatArray(NetIdx.F_COUNT); val i = IntArray(NetIdx.I_COUNT)
        brain.writeSnapshot(f, i); squad.writeSnapshot(f, i)
        f[NetIdx.F_JAIL_FX] = jailL / arenaW; f[NetIdx.F_JAIL_FY] = jailT / arenaH
        f[NetIdx.F_JAIL_PICK_TIME] = jailPickTime; f[NetIdx.F_JAIL_CLOCK] = jailClock
        i[NetIdx.I_JAIL_VISIBLE] = if (settings.jailVisible) 1 else 0
        i[NetIdx.I_JAIL_PICK] = if (jailPickActive) 1 else 0
        i[NetIdx.I_SCORE_POLICE] = scorePolice; i[NetIdx.I_SCORE_THIEF] = scoreThief
        i[NetIdx.I_POLICE_ACTIVE] = if (policeActive) 1 else 0; i[NetIdx.I_TWO_PLAYER] = if (twoPlayer) 1 else 0
        i[NetIdx.I_JAIL_REMAINING_MS] = jail.remainingMillis().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        i[NetIdx.I_JAIL_ACTIVE] = if (jail.isJailed) 1 else 0
        i[NetIdx.I_THIEF_BIKE] = if (thiefBike) 1 else 0; i[NetIdx.I_POLICE_BIKE] = if (policeBike) 1 else 0
        return Packet.Snapshot(f, i, vehicle.id)
    }

    /** يطبّق لقطة قادمة من المضيف (على هاتف الضيف). الأحجام تُحسب محلياً، والمواضع كنسب من الساحة. */
    fun applyRemoteSnapshot(s: Packet.Snapshot) {
        if (s.f.size < NetIdx.F_COUNT || s.i.size < NetIdx.I_REQUIRED) return
        brain.applyRemote(s.f, s.i); squad.applyRemote(s.f, s.i)
        jailL = s.f[NetIdx.F_JAIL_FX] * arenaW; jailT = s.f[NetIdx.F_JAIL_FY] * arenaH
        jailPickTime = s.f[NetIdx.F_JAIL_PICK_TIME]; jailClock = s.f[NetIdx.F_JAIL_CLOCK]
        jailPickActive = s.i[NetIdx.I_JAIL_PICK] == 1
        scorePolice = s.i[NetIdx.I_SCORE_POLICE]; scoreThief = s.i[NetIdx.I_SCORE_THIEF]
        policeMode = s.i[NetIdx.I_POLICE_ACTIVE] == 1; twoPlayer = s.i[NetIdx.I_TWO_PLAYER] == 1
        remoteHideReady = s.i[NetIdx.I_HIDE_READY] == 1; remoteHideCooldown = s.f[NetIdx.F_HIDE_COOLDOWN]
        remoteJailMs = s.i[NetIdx.I_JAIL_REMAINING_MS]; remoteJailActive = s.i[NetIdx.I_JAIL_ACTIVE] == 1
        // مضيف أقدم لا يرسل خانتي الدراجتين: نفترضهما false
        thiefBike = s.i.getOrElse(NetIdx.I_THIEF_BIKE) { 0 } == 1
        policeBike = s.i.getOrElse(NetIdx.I_POLICE_BIKE) { 0 } == 1
        if (vehicle.id != s.vehicle) { vehicle = Vehicles.byId(s.vehicle); applyVehicleSize() }
    }

    /** حدث (رسالة/صوت) من المضيف يُعرض عند الضيف. */
    fun deliverRemoteEvent(ev: Packet.Event) {
        val l = listener ?: return
        when (ev.kind) {
            NetProtocol.EV_MESSAGE -> GameMessage.values().getOrNull(ev.a)?.let { l.onMessage(it, ev.b) }
            NetProtocol.EV_LOOT_MESSAGE -> GameMessage.values().getOrNull(ev.a)?.let { l.onLootMessage(it, ev.text, ev.b) }
            NetProtocol.EV_SOUND -> SoundEffect.values().getOrNull(ev.a)?.let { l.onSound(it) }
            NetProtocol.EV_LOOP -> LoopSound.values().getOrNull(ev.a)?.let { l.onLoop(it, ev.b == 1, ev.c) }
        }
    }

    // ---- وضع لاعبين على الشاشة نفسها: لاعب يحرّك الشرطي بالأسهم، وآخر يدير الحرامي ----
    var twoPlayer = false; private set
    var scorePolice = 0; private set
    var scoreThief = 0; private set
    private var thiefAlive = 0f

    /** يشغّل/يطفئ وضع لاعبين. يشغّل الشرطي تلقائياً، ويسلّم الحرامي للاعب الثاني. */
    fun setTwoPlayer(on: Boolean) {
        twoPlayer = on
        if (on) {
            if (!policeMode) setPoliceMode(true)
            if (brain.state == ThiefState.JAILED) { // لا ننتظر سجن الـ15 دقيقة في اللعب الثنائي
                jail.clear(); progress.jailEndAt = 0L
                brain.escape(arenaW / 2f, arenaH / 2f)
            }
            brain.setManual(true)
            scorePolice = 0; scoreThief = 0; thiefAlive = 0f
        } else {
            brain.setInput(0f, 0f); brain.setManual(false)
        }
    }

    /** اتجاه لوحة أسهم اللاعب الثاني (الحرامي). */
    fun thiefDirection(dx: Float, dy: Float) {
        if (remoteClient) { inputSink?.invoke(true, dx, dy); return }
        if (twoPlayer) brain.setInput(dx, dy) else brain.setInput(0f, 0f)
    }

    /** زر «اختباء» للاعب الثاني. */
    fun thiefHide(): Boolean {
        if (remoteClient) { hideSink?.invoke(); return true }
        if (!twoPlayer || !brain.requestHide()) return false
        listener?.onSound(SoundEffect.ESCAPE)
        return true
    }
    private var activeViews = 0

    /** نافذة (عرض) بدأت العمل. عند أول نافذة يُستأنف المحرك. */
    fun viewStarted() {
        if (activeViews == 0) { lastTickMs = 0L; paused = false }
        activeViews++
    }

    /** نافذة توقفت. عند توقف كل النوافذ يتوقف المحرك وتُوقف الصفارة والمحرك الصوتي. */
    fun viewStopped() {
        activeViews = (activeViews - 1).coerceAtLeast(0)
        if (activeViews == 0) { paused = true; stopAudio() }
    }

    // مسلّية السجن «حرّاس السجن»: يحاول الحرامي فتح القفل أحياناً، والطفل ينقر السجن ليمنعه (نقطة صغيرة، بلا عقوبة)
    /** هل يحاول الحرامي فتح القفل الآن؟ */
    var jailPickActive = false; private set
    /** مدة المحاولة الجارية (للاهتزاز والتوهج). */
    var jailPickTime = 0f; private set
    /** ساعة تحريك السجين (حروف Z وغيرها). */
    var jailClock = 0f; private set
    private var jailNextPick = 5f
    private var jailPickCount = 0
    private var guardPointsGiven = 0

    init {
        val saved = progress.jailEndAt
        if (saved > 0L) {
            if (saved > clock.nowMillis()) {
                jail.restore(saved)
                relayoutJail()
                brain.restoreJailed(jailCenterX(), jailCenterY())
            } else {
                progress.jailEndAt = 0L
            }
        }
        applySettings()
    }

    fun applySettings() {
        val prog = progress.load()
        thiefBike = settings.thiefBikeOn && VehicleRules.isUnlocked(VehicleRules.BIKE_THIEF, prog)
        policeBike = settings.policeBikeOn && VehicleRules.isUnlocked(VehicleRules.BIKE_POLICE, prog)
        brain.config.speedScale = settings.speedPercent / 100f * (if (thiefBike) BikeTuning.THIEF_SPEED else 1f)
        squad.speedPx = BikeTuning.FOOT_OFFICER_SPEED * (if (policeBike) BikeTuning.POLICE_SPEED else 1f)
        policeMode = settings.policeMode
        vehicle = Vehicles.effective(settings.vehicleId, prog)
        applyVehicleSize()
        brain.hideChance = if (policeActive) 0.2f else 0.45f
        relayoutJail()
    }

    private fun applyVehicleSize() {
        squad.carWidth = thiefRadius * 4.1f * vehicle.widthFactor
        squad.officerBoards = vehicle.carry == Carry.HIDDEN // الدراجة والمروحية لها سائقها الخاص
    }

    /** أقصى عرض لأي مركبة (لتحديد حجم نافذة السيارة العائمة). */
    fun maxCarWidth() = thiefRadius * 4.1f * 1.15f

    /** يشغّل/يطفئ وضع الشرطي (ويحفظه في الإعدادات). */
    fun setPoliceMode(on: Boolean) {
        settings.policeMode = on
        policeMode = on
        brain.hideChance = if (policeActive) 0.2f else 0.45f
        if (!on) { squad.reset(); brain.clearThreat(); brain.cancelArrest(); stopAudio() }
    }

    /** اتجاه الأسهم للتحكم بالشرطي (0,0 = وقوف). */
    fun policeDirection(dx: Float, dy: Float) {
        if (remoteClient) { inputSink?.invoke(false, dx, dy); return }
        if (policeActive) squad.setDirection(dx, dy) else squad.setDirection(0f, 0f)
    }

    fun setArena(w: Float, h: Float, density: Float) {
        arenaW = w; arenaH = h
        // الأحجام تتناسب مع مساحة الساحة (مهم للنافذة العائمة الصغيرة)
        val baseRadius = minOf(48f * density, h * 0.17f).coerceAtLeast(20f * density)
        thiefRadius = baseRadius * sizeFactor
        jailH = minOf(72f * density, h * 0.36f) * maxOf(sizeFactor, 0.8f)
        jailW = jailH * 0.78f
        brain.ropeLength = thiefRadius * 1.3f
        jailMargin = (if (compact) 14f else 8f) * density // في الوضع العائم: هامش يتسع لأزرار النافذة
        brain.minY = topInset
        brain.setArena(w, h - bottomInset)
        applyVehicleSize()
        squad.setArena(w, h - bottomInset, topInset)
        if (!policePlaced) { squad.place(w * 0.2f, h * 0.7f); policePlaced = true }
        relayoutJail()
        layoutSceneIcons()
        if (brain.state == ThiefState.JAILED) brain.restoreJailed(jailCenterX(), jailCenterY())
    }

    private fun rangeW() = (arenaW - jailW).coerceAtLeast(0f)
    private fun rangeH() = (arenaH - bottomInset - topInset - jailH).coerceAtLeast(0f)

    private fun relayoutJail() {
        val px = settings.jailPosX; val py = settings.jailPosY
        if (px >= 0 && py >= 0) {
            jailL = (px / 1000f) * rangeW()
            jailT = topInset + (py / 1000f) * rangeH()
        } else {
            jailL = if (settings.jailCorner % 2 == 0) arenaW - jailW - jailMargin else jailMargin
            jailT = if (settings.jailCorner < 2) jailMargin + topInset else arenaH - bottomInset - jailH - jailMargin
        }
    }

    fun jailLeft(): Float = jailL
    fun jailTop(): Float = jailT
    fun jailCenterX() = jailL + jailW / 2f
    fun jailCenterY() = jailT + jailH / 2f

    fun isJailed() = brain.state == ThiefState.JAILED || brain.state == ThiefState.CAUGHT
    /** مشغول: لا نعرض إعلانات أثناء القبض أو فتح السجن. */
    fun isBusy() = squad.isBusy() || capture.inProgress || brain.state == ThiefState.CAUGHT || brain.state == ThiefState.ESCAPING || brain.state == ThiefState.HELD || draggingJail

    /** يُستدعى من كل إطار. يتجاهل الاستدعاءات المكررة ضمن نفس اللحظة. */
    fun tick(nowMs: Long) {
        if (paused) { lastTickMs = nowMs; return }
        if (lastTickMs == 0L) { lastTickMs = nowMs; return }
        val dt = (nowMs - lastTickMs) / 1000f
        if (dt < 0.004f) return
        lastTickMs = nowMs
        update(dt)
    }

    /** نقطة لكل 30 ثانية لعب فعلي، بحد يومي. */
    private fun accruePlayPoints(dt: Float) {
        playAcc += dt
        if (playAcc < PlayPoints.SECONDS_PER_POINT) return
        playAcc -= PlayPoints.SECONDS_PER_POINT
        val now = clock.nowMillis()
        val day = RewardPolicy.dayOf(now)
        val count = if (settings.playPointsDay == day) settings.playPointsToday else 0
        if (count >= PlayPoints.MAX_PER_DAY) return
        settings.playPointsDay = day
        settings.playPointsToday = count + 1
        progress.awardPoints(1)
    }

    private fun updateJailGuard(dt: Float) {
        if (brain.state != ThiefState.JAILED) { jailPickActive = false; jailClock = 0f; return }
        jailClock += dt
        if (jailPickActive) {
            jailPickTime += dt
            if (jailPickTime >= GUARD_PICK_SECONDS) { // لم يُنقر: يستسلم الحرامي هذه المرة (بلا عقوبة)
                jailPickActive = false; jailNextPick = 6f + rnd.nextFloat() * 6f
            }
        } else {
            jailNextPick -= dt
            if (jailNextPick <= 0f) {
                jailPickActive = true; jailPickTime = 0f; jailPickCount++
                listener?.onSound(SoundEffect.POP)
                if (jailPickCount <= 2) listener?.onMessage(GameMessage.GUARD_START) // التنبيه النصي أول مرتين فقط
            }
        }
    }

    /** نقرة على السجن: إن كان الحرامي يحاول فتح القفل فقد منعتَه. */
    fun onJailTapped() {
        if (brain.state != ThiefState.JAILED || !jailPickActive) return
        jailPickActive = false
        jailNextPick = 5f + rnd.nextFloat() * 5f
        if (guardPointsGiven < GUARD_POINTS_MAX) { guardPointsGiven++; progress.awardPoints(1) }
        listener?.onSound(SoundEffect.DING)
        listener?.onMessage(GameMessage.GUARD_OK, guardPointsGiven)
    }

    fun update(dt: Float) {
        if (remoteClient) { brain.remoteStep(dt); squad.remoteStep(dt); return } // الضيف لا يحاكي: يعرض ما يصله
        accruePlayPoints(dt)
        if (twoPlayer && brain.state != ThiefState.JAILED && brain.state != ThiefState.CAUGHT && brain.state != ThiefState.ARRESTED) {
            thiefAlive += dt // نقطة للحرامي لكل 10 ثوانٍ يبقى فيها حراً
            if (thiefAlive >= 10f) { thiefAlive -= 10f; scoreThief++ }
        }
        updateJailGuard(dt)
        if (pointerDown && downOnThief && !moved && downTime >= 0f) {
            downTime += dt
            if (downTime >= LONG_PRESS_SEC && brain.hold()) listener?.onSound(SoundEffect.POP)
        }
        brain.update(dt)

        // وضع البحث: عند الاختفاء الكامل تظهر مجلدات للبحث فيها
        if (brain.state == ThiefState.HIDDEN && prevState != ThiefState.HIDDEN) maybeStartSeek()
        prevState = brain.state
        if (seekActive) {
            seekTime += dt
            if (brain.state != ThiefState.HIDDEN) seekActive = false
            else if (seekTime >= SEEK_TIMEOUT_SEC) revealReal(found = false)
        }

        updateHeist(dt)
        if (policeActive) updatePolice(dt)

        if (brain.state == ThiefState.JAILED) { brain.x = jailCenterX(); brain.y = jailCenterY() }
        if (brain.arrivedInJail) {
            capture.finish()
            listener?.onSound(SoundEffect.CLANG) // صوت إغلاق السجن
        }
        if (brain.state == ThiefState.JAILED && jail.isExpired()) {
            jail.clear()
            progress.jailEndAt = 0L
            brain.escape(arenaW / 2f, arenaH / 2f)
            listener?.onMessage(GameMessage.ESCAPED)
            listener?.onSound(SoundEffect.ESCAPE)
        }
    }

    // ---------- وضع الشرطي ----------
    private fun carDestination(): Pair<Float, Float> {
        val side = if (jailCenterX() < arenaW / 2f) 1 else -1
        val dx = (jailCenterX() + side * (jailW / 2f + squad.carWidth * 0.55f)).coerceIn(squad.carWidth / 2f, (arenaW - squad.carWidth / 2f).coerceAtLeast(squad.carWidth / 2f))
        val dy = (jailT + jailH - squad.carWidth * 0.12f).coerceIn(topInset + squad.carWidth * 0.3f, (arenaH - bottomInset - squad.carWidth * 0.2f).coerceAtLeast(topInset + squad.carWidth * 0.3f))
        return dx to dy
    }

    // حالة الأصوات المتكررة (لمنع إعادة التشغيل في كل إطار)
    private var sirenOn = false
    private var engineOn = false
    private var engineRate = 0f

    /** يوقف الصفارة والمحرك (عند الإيقاف المؤقت أو إطفاء الوضع). */
    fun stopAudio() {
        if (sirenOn) { sirenOn = false; listener?.onLoop(LoopSound.SIREN, false) }
        if (engineOn) { engineOn = false; engineRate = 0f; listener?.onLoop(LoopSound.ENGINE, false) }
    }

    private fun updatePoliceAudio() {
        val st = squad.stage
        // الصفارة أثناء المطاردة فقط: وصول السيارة والصعود والقيادة إلى السجن
        val chase = st == PoliceStage.CAR_COMING || st == PoliceStage.BOARDING || st == PoliceStage.DRIVING
        if (chase != sirenOn) { sirenOn = chase; listener?.onLoop(LoopSound.SIREN, chase) }
        val car = squad.carVisible
        if (car != engineOn) {
            engineOn = car; engineRate = 0f
            if (!car) listener?.onLoop(LoopSound.ENGINE, false)
        }
        if (engineOn) { // طبقة المحرك تتبع السرعة: تسارع ثم تباطؤ ثم توقف
            val rate = 0.75f + 0.85f * minOf(1f, squad.carSpeed / 520f)
            if (kotlin.math.abs(rate - engineRate) > 0.05f) { engineRate = rate; listener?.onLoop(LoopSound.ENGINE, true, rate) }
        }
    }

    private fun updatePolice(dt: Float) {
        squad.update(dt)
        if (settings.jailVisible) { // لا يتداخل الشرطي مع السجن
            val m = thiefRadius * 0.5f
            squad.setObstacle(jailL - m, jailT - m, jailL + jailW + m, jailT + jailH + m)
        } else squad.clearObstacle()
        updatePoliceAudio()
        val patrol = squad.stage == PoliceStage.PATROL
        val near = hypot(squad.ox - brain.x, squad.oy - brain.y)
        // الحرامي يهرب من الشرطي إذا اقترب
        // الحرامي يهرب من الشرطي ويتجنب الظهور بقربه
        if (patrol && near < thiefRadius * 6f && brain.alpha > 0.5f) brain.setThreat(squad.ox, squad.oy) else brain.clearThreat()
        if (patrol) brain.setAvoid(squad.ox, squad.oy, thiefRadius * 6f) else brain.clearAvoid()
        // القبض يحتاج شرطياً يتحرك (يطارد). الحرامي الذي يمرّ بجانب شرطي واقف لا يُقبض عليه.
        if (patrol && squad.moving && brain.alpha > 0.5f && brain.isCatchable() && brain.state != ThiefState.HELD &&
            near < thiefRadius * 1.2f && !isJailed()) startArrest()
        if (brain.state == ThiefState.ARRESTED) brain.setArrestPose(squad.thiefX, squad.thiefY, squad.thiefScale)
        if (squad.takeDropped()) beginCapture(CaptureSource.POLICE)
    }

    private fun startArrest() {
        if (!brain.arrest()) return
        recoverStolen()
        val (dx, dy) = carDestination()
        squad.arrest(brain.x, brain.y, dx, dy)
        listener?.onMessage(GameMessage.POLICE_ARREST)
    }

    // ---------- الغنائم التمثيلية: أيقونات في المشهد يسرقها الحرامي ----------
    private fun rebuildSceneIcons() {
        targetIcon = null
        if (compact || loots.isEmpty()) { sceneIcons = emptyList(); return }
        sceneIcons = loots.shuffled(rnd).take(MAX_SCENE_ICONS).map { SceneIcon(it) }
        layoutSceneIcons()
    }

    /** يوزّع الأيقونات على شبكة بعيداً عن السجن. */
    private fun layoutSceneIcons() {
        if (sceneIcons.isEmpty()) return
        val m = thiefRadius * 1.1f
        val cols = floatArrayOf(0.15f, 0.38f, 0.62f, 0.85f)
        val rows = floatArrayOf(0.20f, 0.33f, 0.46f, 0.59f)
        val h = arenaH - topInset - bottomInset
        val slots = ArrayList<Pair<Float, Float>>()
        for (ry in rows) for (cx in cols) {
            val x = arenaW * cx; val y = topInset + h * ry
            val overlapsJail = settings.jailVisible && x + m > jailL && x - m < jailL + jailW && y + m > jailT && y - m < jailT + jailH
            if (!overlapsJail) slots.add(x to y)
        }
        sceneIcons.forEachIndexed { i, ic ->
            val sl = slots.getOrNull(i) ?: (arenaW * 0.5f to topInset + h * 0.4f)
            ic.x = sl.first; ic.y = sl.second
        }
    }

    /** استعادة كل المسروقات عند القبض على الحرامي (بالإمساك اليدوي أو بالشرطي). */
    private fun recoverStolen() {
        val taken = sceneIcons.filter { it.stolen }
        if (taken.isEmpty()) return
        var total = 0; var large = false
        for (ic in taken) {
            ic.stolen = false; ic.pop = 1f
            total += LootRules.rescueBonus(ic.loot.kind)
            if (ic.loot.kind == LootKind.LARGE) large = true
        }
        progress.awardPoints(total)
        listener?.onMessage(GameMessage.RECOVERED, total)
        listener?.onSound(SoundEffect.DING)
        unlock(Achievement.FIRST_RESCUE)
        if (large) unlock(Achievement.LARGE_RESCUE)
    }

    private fun updateHeist(dt: Float) {
        for (ic in sceneIcons) if (ic.pop > 0f) ic.pop = maxOf(0f, ic.pop - dt * 1.5f)
        if (settings.heistEnabled && !compact && !twoPlayer && targetIcon == null && sceneIcons.any { !it.stolen } &&
            brain.state == ThiefState.RUN && !seekActive && !isJailed()) {
            heistTimer -= dt
            if (heistTimer <= 0f) startHeist()
        }
        val ev = brain.takeLootEvent()
        val ic = targetIcon ?: return
        when (ev) {
            LootEvent.STOLEN -> { // اختفت الأيقونة: صارت في الكيس
                ic.stolen = true; targetIcon = null
                heistTimer = 12f + rnd.nextFloat() * 14f
                listener?.onLootMessage(GameMessage.STOLEN, ic.loot.name)
            }
            LootEvent.ABORTED -> { targetIcon = null; heistTimer = 8f + rnd.nextFloat() * 8f }
            LootEvent.NONE -> {}
        }
    }

    /** للاختبار/التشغيل اليدوي: يبدأ سرقة أيقونة الآن. */
    fun triggerHeist() = startHeist()

    private fun startHeist() {
        val free = sceneIcons.filter { !it.stolen }
        if (free.isEmpty()) { heistTimer = 5f; return }
        val ic = free.random(rnd)
        if (brain.beginHeist(ic.x, ic.y, ic.loot.kind)) {
            targetIcon = ic
            listener?.onLootMessage(GameMessage.HEIST_START, ic.loot.name)
        } else heistTimer = 3f
    }

    // ---------- وضع البحث ----------
    private fun unlock(a: Achievement) {
        if (progress.unlock(a.id)) listener?.onMessage(GameMessage.ACHIEVEMENT, 1)
    }

    private fun seekAvailable() = settings.seekEnabled && seekNames.isNotEmpty() && !compact && !twoPlayer

    private fun maybeStartSeek() {
        if (!seekAvailable()) return
        val n = min(seekNames.size, 5)
        val names = seekNames.shuffled(rnd).take(n)
        val spots = ArrayList<SeekSpot>()
        for (i in 0 until n) {
            val col = i % 3; val row = i / 3
            val x = arenaW * (col + 1) / 4f + (rnd.nextFloat() - 0.5f) * 20f
            val y = arenaH * (0.38f + 0.28f * row) + (rnd.nextFloat() - 0.5f) * 20f
            spots.add(SeekSpot(x, y, names[i]))
        }
        seekSpots = spots
        seekRealIndex = rnd.nextInt(n)
        seekActive = true
        seekTime = 0f
        brain.holdHidden = true
        listener?.onMessage(GameMessage.SEEK_START)
    }

    private fun spotRadius() = thiefRadius * 0.95f

    /** يعالج لمسة على أماكن الاختباء. يرجع true إذا استهلكها. */
    private fun handleSeekTap(x: Float, y: Float): Boolean {
        if (!seekActive || brain.state != ThiefState.HIDDEN) return false
        val idx = seekSpots.indexOfFirst { !it.wrong && hypot(x - it.x, y - it.y) <= spotRadius() }
        if (idx < 0) return false
        if (idx == seekRealIndex) {
            revealReal(found = true)
        } else {
            seekSpots[idx].wrong = true
            listener?.onMessage(GameMessage.NOT_HERE)
            listener?.onSound(SoundEffect.FAIL)
        }
        return true
    }

    private fun revealReal(found: Boolean) {
        val s = seekSpots.getOrNull(seekRealIndex) ?: run { seekActive = false; brain.holdHidden = false; return }
        seekActive = false
        brain.revealAt(s.x, s.y)
        if (found) {
            // كلما وجدته أسرع زادت النقاط
            val total = ScoreRules.SEEK_BASE + ScoreRules.seekSpeedBonus(seekTime)
            progress.awardPoints(total)
            listener?.onMessage(GameMessage.FOUND, total)
            listener?.onSound(SoundEffect.DING)
            if (seekTime <= ScoreRules.SHARP_EYES_SECONDS) unlock(Achievement.SHARP_EYES)
        }
    }

    // ---------- اللمس ----------
    fun hitsThief(x: Float, y: Float): Boolean =
        brain.alpha > 0.2f && !isJailed() && hypot(x - brain.x, y - brain.y) <= thiefRadius * 1.4f * brain.scale.coerceAtLeast(0.6f)

    fun hitsJail(x: Float, y: Float): Boolean =
        settings.jailVisible && x in jailL..(jailL + jailW) && y in jailT..(jailT + jailH)

    private fun moveJailTo(l: Float, t: Float) {
        jailL = l.coerceIn(0f, rangeW())
        jailT = t.coerceIn(topInset, topInset + rangeH())
        if (brain.state == ThiefState.JAILED) { brain.x = jailCenterX(); brain.y = jailCenterY() }
    }

    /** تحريك السجن من نافذة السجن العائمة (إحداثيات الشاشة). */
    fun dragJailTo(l: Float, t: Float) = moveJailTo(l, t)
    fun commitJailPosition() { saveJailPosition(); layoutSceneIcons() }

    private fun saveJailPosition() {
        val rw = rangeW(); val rh = rangeH()
        if (rw <= 0f || rh <= 0f) return
        settings.jailPosX = ((jailL / rw) * 1000f).toInt().coerceIn(0, 1000)
        settings.jailPosY = (((jailT - topInset) / rh) * 1000f).toInt().coerceIn(0, 1000)
    }

    fun touchDown(x: Float, y: Float) {
        if (remoteClient) return
        if (handleSeekTap(x, y)) return
        // سحب السجن إلى أي مكان يريده اللاعب (لا يبدأ إن كان اللمس على الحرامي نفسه)
        if (brain.state != ThiefState.HELD && !hitsThief(x, y) && hitsJail(x, y)) {
            draggingJail = true; pointerDown = true
            dragDX = x - jailL; dragDY = y - jailT
            jailDownX = x; jailDownY = y; jailDragMoved = false
            return
        }
        if (policeActive) return // في وضع الشرطي: التحكم بالأسهم فقط، ولمس ساحة اللعب لا يفعل شيئاً
        if (isJailed()) return
        pointerDown = true
        path.clear(); path.add(PathPoint(x, y))
        pathLength = 0f; moved = false; threadProgress = 0f
        downOnThief = hitsThief(x, y)
        downTime = 0f
    }

    fun touchMove(x: Float, y: Float) {
        if (!pointerDown) return
        if (draggingJail) {
            if (hypot(x - jailDownX, y - jailDownY) > 14f) jailDragMoved = true
            moveJailTo(x - dragDX, y - dragDY); return
        }
        if (policeDown) { squad.moveTo(x, y); return }
        val last = path.lastOrNull()
        if (last != null) {
            val seg = hypot(x - last.x, y - last.y)
            if (seg < 2f) return
            pathLength += seg
            if (pathLength > MOVE_SLOP_PX) moved = true
        }
        path.add(PathPoint(x, y))
        if (path.size > 400) path.removeAt(0)

        if (brain.state == ThiefState.HELD) { brain.moveHeld(x, y); return }
        if (!moved || !brain.isCatchable()) return

        // أبطئ الحرامي قليلاً أثناء اللف ليسهل الإمساك به
        val res = CircleGesture.evaluate(path, brain.x, brain.y, thiefRadius)
        threadProgress = res.progress
        brain.slowFactor = if (res.progress > 0.1f) 0.35f else 1f
        if (res.success) beginCapture(CaptureSource.CIRCLE)
    }

    fun touchUp(x: Float, y: Float) {
        if (!pointerDown) return
        pointerDown = false
        if (draggingJail) {
            draggingJail = false; saveJailPosition()
            if (!jailDragMoved) onJailTapped() // نقرة (بلا سحب) على السجن
            return
        }
        if (policeDown) { policeDown = false; return }
        brain.slowFactor = 1f
        when {
            brain.state == ThiefState.HELD -> {
                val inJail = x in (jailL - jailW * 0.4f)..(jailL + jailW * 1.4f) &&
                    y in (jailT - jailH * 0.4f)..(jailT + jailH * 1.4f)
                if (inJail) beginCapture(CaptureSource.LONG_PRESS_DRAG) else { brain.releaseHeld(); listener?.onMessage(GameMessage.TRY_AGAIN) }
            }
            !moved && downOnThief && downTime < LONG_PRESS_SEC -> {
                if (brain.poke()) { // ضربة خفيفة: يصرخ «آي!» ثم يهرب ويختبئ
                    listener?.onSound(SoundEffect.OUCH)
                    listener?.onMessage(GameMessage.OUCH)
                }
            }
            moved && threadProgress > 0.3f && brain.isCatchable() -> {
                listener?.onMessage(GameMessage.CIRCLE_FAILED)
                listener?.onSound(SoundEffect.FAIL)
                brain.poke()
            }
        }
        threadProgress = 0f
        path.clear()
    }

    fun touchCancel() {
        if (draggingJail) { draggingJail = false; saveJailPosition() }
        policeDown = false
        pointerDown = false; brain.slowFactor = 1f
        if (brain.state == ThiefState.HELD) brain.releaseHeld()
        path.clear(); threadProgress = 0f
    }

    /** يبدأ القبض مرة واحدة فقط ويسجّل النقاط فوراً. */
    fun beginCapture(source: CaptureSource): Boolean {
        if (!capture.tryBegin(source)) return false
        val ok = if (source == CaptureSource.POLICE) brain.deliverToJail(jailCenterX(), jailCenterY())
                 else brain.capture(jailCenterX(), jailCenterY())
        if (!ok) { capture.finish(); return false }
        if (twoPlayer) { // جولة قصيرة: 10 ثوانٍ في السجن ثم يهرب، ولا يُحفظ وقت السجن
            jail.start(TWO_PLAYER_JAIL_MS)
            scorePolice++
            listener?.onMessage(GameMessage.ROUND_POLICE)
        } else {
            jail.start(settings.jailMinutes * 60_000L)
            progress.jailEndAt = jail.endAtMillis
        }
        guardPointsGiven = 0; jailPickCount = 0; jailNextPick = 5f; jailPickActive = false
        if (source != CaptureSource.POLICE) recoverStolen()
        val reward = progress.recordCapture(source == CaptureSource.CIRCLE)
        pointerDown = false; threadProgress = 0f; path.clear()
        listener?.onSound(SoundEffect.CATCH)
        listener?.onMessage(if (reward.bonusTier) GameMessage.CAUGHT_BONUS else GameMessage.CAUGHT, reward.pointsGained)
        if (reward.newAchievements.isNotEmpty()) listener?.onMessage(GameMessage.ACHIEVEMENT, reward.newAchievements.size)
        return true
    }

    companion object {
        const val LONG_PRESS_SEC = 0.5f
        const val MOVE_SLOP_PX = 24f
        const val SEEK_TIMEOUT_SEC = 45f
        const val SEEK_BONUS = 5
        const val MAX_SCENE_ICONS = 8
        const val GUARD_PICK_SECONDS = 2.6f
        const val TWO_PLAYER_JAIL_MS = 10_000L
        const val GUARD_POINTS_MAX = 20
    }
}
