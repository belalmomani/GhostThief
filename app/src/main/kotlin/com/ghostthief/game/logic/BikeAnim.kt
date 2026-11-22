package com.ghostthief.game.logic

import kotlin.math.hypot

/**
 * حركة دراجة واحدة: زاويتا العجلات والدواسات تتبعان المسافة التي قطعتها الدراجة فعلاً على الشاشة
 * (فتدور العجلات أسرع كلما أسرعت وتتوقف عند الوقوف). إن تحركت عكس اتجاه نظرها (رجوع) تدور للخلف.
 * منطق نقي بلا Android: يُحدَّث عند كل رسم، فيعمل نفسه عند الضيف في اللعب بين هاتفين.
 */
class BikeAnim {
    var wheel = 0f
        private set
    var crank = 0.5f
        private set
    /** هل تحركت في آخر تحديث؟ */
    var moving = false
        private set
    private var lx = 0f
    private var ly = 0f
    private var seen = false

    /** [r] نصف قطر العجلة بالبكسل، [maxJump] أكبر انتقال يُعدّ حركة (ما فوقه قفزة/إعادة تموضع فلا تدور العجلات). */
    fun update(x: Float, y: Float, facing: Int, r: Float, maxJump: Float) {
        if (!seen) { lx = x; ly = y; seen = true; moving = false; return }
        val dx = x - lx; val dy = y - ly
        lx = x; ly = y
        val dist = hypot(dx, dy)
        if (dist < MIN_MOVE || dist > maxJump || r <= 0f) { moving = false; return }
        moving = true
        val back = dx * facing < -0.2f * dist
        val a = dist / r * (if (back) -1f else 1f)
        wheel = wrap(wheel + a)
        crank = wrap(crank + a * CRANK_RATIO)
    }

    /** وضع ثابت (لمعاينة المرآب). */
    fun pose(wheel: Float, crank: Float) { this.wheel = wheel; this.crank = crank }

    private fun wrap(a: Float): Float {
        val t = (2.0 * Math.PI).toFloat()
        val m = a % t
        return if (m < 0f) m + t else m
    }

    companion object {
        const val MIN_MOVE = 0.05f
        /** الدواسة تدور أبطأ من العجلة (نسبة نقل الحركة). */
        const val CRANK_RATIO = 0.6f
    }
}
