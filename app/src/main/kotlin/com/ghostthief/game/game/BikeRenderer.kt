package com.ghostthief.game.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.ghostthief.game.R
import com.ghostthief.game.logic.BikeAnim
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class BikeKind { THIEF, POLICE }

/**
 * دراجة هوائية مرسومة برمجياً (منظر جانبي) مع راكبها: العجلات تدور بسرعة الحركة (ولها عاكس لامع يوضح الدوران)،
 * والدواسات تدور وتحرّك الساقين (ركبة بزاوية طبيعية)، والجذع مائل للأمام قليلاً.
 * الحرامي: إطار أسود بخط أبيض (يناسب قميصه المقلّم). الشرطي: إطار أزرق بخط أبيض وضوء طوارئ وامض.
 * كل الأبعاد بوحدة نصف قطر العجلة r، ومركز الرسم نقطة التماس مع الأرض بين العجلتين.
 */
object BikeRenderer {
    private class Skin(
        val frame: Int, val stripe: Int, val tire: Int, val rim: Int, val dot: Int,
        val pants: Int, val shoe: Int, val saddle: Int, val grip: Int
    )

    private val THIEF = Skin(
        frame = 0xFF2A2A33.toInt(), stripe = 0xFFFFFFFF.toInt(), tire = 0xFF16161B.toInt(), rim = 0xFFB8C0CC.toInt(), dot = 0xFFFFFFFF.toInt(),
        pants = 0xFF1B1B21.toInt(), shoe = 0xFFE6E6EA.toInt(), saddle = 0xFF111114.toInt(), grip = 0xFFF5F5F5.toInt()
    )
    private val POLICE = Skin(
        frame = 0xFF1565C0.toInt(), stripe = 0xFFFFFFFF.toInt(), tire = 0xFF16161B.toInt(), rim = 0xFFCFD8DC.toInt(), dot = 0xFFFFC107.toInt(),
        pants = 0xFF1B2A5C.toInt(), shoe = 0xFF101015.toInt(), saddle = 0xFF0D1B3A.toInt(), grip = 0xFF263238.toInt()
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val TWO_PI = (2.0 * PI).toFloat()

    // (تُعطى بوحدة r) نقاط الهيكل
    private const val RW_X = -1.6f; private const val FW_X = 1.6f
    private const val BB_X = -0.15f; private const val BB_Y = 0.12f
    private const val ST_X = -0.68f; private const val ST_Y = -1.12f      // أعلى أنبوب المقعد
    private const val TT0_X = -0.60f; private const val TT0_Y = -0.93f    // وصلة الأنبوب العلوي بأنبوب المقعد
    private const val HTT_X = 0.92f; private const val HTT_Y = -1.0f      // أعلى أنبوب الرأس
    private const val HTB_X = 1.02f; private const val HTB_Y = -0.78f     // أسفل أنبوب الرأس
    private const val HIP_X = -0.60f; private const val HIP_Y = -1.30f    // موضع ورك الراكب
    private const val CRANK_LEN = 0.38f
    private const val LEG = 0.95f                                          // طول الفخذ = طول الساق

    /**
     * يرسم الدراجة وراكبها. [groundY] خط الأرض، [gx] مركز الدراجة أفقياً، [r] نصف قطر العجلة بالبكسل.
     * [body] صورة الشخصية الواقفة (تُرسم من الورك للأعلى فقط) و[hipY]/[clipY] موضع ورك الصورة و[bodyScale] مقياسها.
     * [flip] تنظر الدراجة لليسار. [lean] ميل الجذع للأمام بالدرجات. [lightsClock] لوميض ضوء الشرطي.
     */
    fun draw(
        c: Canvas, kind: BikeKind, body: Bitmap, hipY: Float, clipY: Float, bodyScale: Float,
        gx: Float, groundY: Float, r: Float, flip: Boolean, anim: BikeAnim, lean: Float, lightsClock: Float
    ) {
        val sk = if (kind == BikeKind.THIEF) THIEF else POLICE
        c.save()
        c.translate(gx, groundY - r)
        c.scale(if (flip) -1f else 1f, 1f)

        // ظل على الأرض
        paint.style = Paint.Style.FILL; paint.color = Color.argb(55, 0, 0, 0)
        c.drawOval(RectF(-2.7f * r, 0.82f * r, 2.7f * r, 1.18f * r), paint)

        val bbx = BB_X * r; val bby = BB_Y * r
        val a = anim.crank
        val nearX = bbx + cos(a) * CRANK_LEN * r; val nearY = bby + sin(a) * CRANK_LEN * r
        val farX = bbx - cos(a) * CRANK_LEN * r; val farY = bby - sin(a) * CRANK_LEN * r
        val hx = HIP_X * r; val hy = HIP_Y * r

        // الساق البعيدة (خلف الهيكل) أغمق قليلاً
        leg(c, hx, hy, farX, farY, r, darken(sk.pants, 0.7f), darken(sk.shoe, 0.75f))

        wheel(c, RW_X * r, 0f, r, anim, sk)
        wheel(c, FW_X * r, 0f, r, anim, sk)
        chain(c, r, sk)
        frame(c, r, sk)

        // ذراع الدواسة القريبة والبعيدة
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = 0.07f * r; paint.color = Color.rgb(60, 64, 72)
        c.drawLine(bbx, bby, farX, farY, paint)
        c.drawLine(bbx, bby, nearX, nearY, paint)

        // الساق القريبة فوق الهيكل
        leg(c, hx, hy, nearX, nearY, r, sk.pants, sk.shoe)

        // الجذع من الورك للأعلى، مائل للأمام
        c.save()
        c.translate(hx, hy); c.rotate(lean); c.scale(bodyScale, bodyScale)
        c.clipRect(-body.width.toFloat(), -hipY - 700f, body.width.toFloat(), clipY - hipY)
        c.drawBitmap(body, -body.width / 2f, -hipY, bmpPaint)
        c.restore()

        // ضوء الشرطي الوامض على المقود
        if (kind == BikeKind.POLICE) policeLight(c, r, lightsClock)

        c.restore()
        paint.style = Paint.Style.FILL; paint.strokeCap = Paint.Cap.BUTT; paint.strokeWidth = 0f
    }

    private fun wheel(c: Canvas, cx: Float, cy: Float, r: Float, anim: BikeAnim, sk: Skin) {
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = 0.14f * r; paint.color = sk.tire
        c.drawCircle(cx, cy, 0.93f * r, paint)
        paint.strokeWidth = 0.045f * r; paint.color = sk.rim
        c.drawCircle(cx, cy, 0.76f * r, paint)
        paint.strokeWidth = 0.025f * r
        val n = 10
        for (k in 0 until n) {
            val ang = anim.wheel + k * TWO_PI / n
            c.drawLine(cx, cy, cx + cos(ang) * 0.76f * r, cy + sin(ang) * 0.76f * r, paint)
        }
        // عاكس لامع على الإطار: يوضّح الدوران حتى على الشاشات الصغيرة
        paint.style = Paint.Style.FILL; paint.color = sk.dot
        c.drawCircle(cx + cos(anim.wheel) * 0.62f * r, cy + sin(anim.wheel) * 0.62f * r, 0.07f * r, paint)
        paint.color = sk.frame
        c.drawCircle(cx, cy, 0.09f * r, paint)
    }

    private fun chain(c: Canvas, r: Float, sk: Skin) {
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 0.035f * r; paint.color = sk.rim
        c.drawCircle(BB_X * r, BB_Y * r, 0.26f * r, paint)       // ترس الدواسة
        c.drawCircle(RW_X * r, 0f, 0.10f * r, paint)             // ترس العجلة الخلفية
        paint.strokeWidth = 0.022f * r; paint.color = Color.rgb(70, 74, 82)
        c.drawLine(BB_X * r, BB_Y * r - 0.26f * r, RW_X * r, -0.10f * r, paint)
        c.drawLine(BB_X * r, BB_Y * r + 0.26f * r, RW_X * r, 0.10f * r, paint)
    }

    private fun frame(c: Canvas, r: Float, sk: Skin) {
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 0.11f * r; paint.color = sk.frame
        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(x1 * r, y1 * r, x2 * r, y2 * r, paint)
        ln(RW_X, 0f, BB_X, BB_Y)                  // الشوكة الخلفية السفلية
        ln(BB_X, BB_Y, ST_X, ST_Y)                // أنبوب المقعد
        ln(RW_X, 0f, TT0_X, TT0_Y)                // الشوكة الخلفية العلوية
        ln(TT0_X, TT0_Y, HTT_X, HTT_Y)            // الأنبوب العلوي
        ln(BB_X, BB_Y, HTB_X, HTB_Y)              // الأنبوب السفلي
        ln(HTT_X, HTT_Y, HTB_X, HTB_Y)            // أنبوب الرأس
        ln(HTB_X, HTB_Y, FW_X, 0f)                // الشوكة الأمامية
        // خط أبيض على الأنبوب العلوي
        paint.strokeWidth = 0.035f * r; paint.color = sk.stripe
        ln(TT0_X + 0.1f, TT0_Y, HTT_X - 0.1f, HTT_Y)
        // المقود
        paint.strokeWidth = 0.08f * r; paint.color = sk.frame
        ln(HTT_X, HTT_Y, 0.88f, -1.32f)
        paint.strokeWidth = 0.09f * r; paint.color = sk.grip
        ln(0.86f, -1.34f, 1.2f, -1.36f)
        // المقعد وعموده
        paint.strokeWidth = 0.06f * r; paint.color = sk.frame
        ln(ST_X, ST_Y, ST_X, -1.2f)
        paint.strokeWidth = 0.15f * r; paint.color = sk.saddle
        ln(-0.92f, -1.22f, -0.42f, -1.22f)
    }

    private fun policeLight(c: Canvas, r: Float, clock: Float) {
        val redOn = ((clock * 5f).toInt() % 2) == 0
        val col = if (redOn) Color.rgb(255, 70, 70) else Color.rgb(70, 120, 255)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 0.05f * r; paint.color = Color.rgb(60, 64, 72); paint.strokeCap = Paint.Cap.ROUND
        c.drawLine(1.17f * r, -1.36f * r, 1.17f * r, -1.52f * r, paint)
        paint.style = Paint.Style.FILL
        for ((rf, al) in listOf(0.34f to 45, 0.22f to 90, 0.12f to 220)) {
            paint.color = col; paint.alpha = al
            c.drawCircle(1.17f * r, -1.58f * r, rf * r, paint)
        }
        paint.alpha = 255
    }

    /** ساقان بمفصل ركبة (IK بسيط): الورك ثابت والقدم على الدواسة، والركبة تنحني للأمام. */
    private fun leg(c: Canvas, hx: Float, hy: Float, fx: Float, fy: Float, r: Float, pants: Int, shoe: Int) {
        val l = LEG * r
        val dx = fx - hx; val dy = fy - hy
        val dist = max(hypot(dx, dy), 0.001f)
        val d = min(dist, 2f * l * 0.998f)
        val a = d / 2f                                            // الفخذ = الساق فالركبة في منتصف المسافة
        val h = sqrt(max(0f, l * l - a * a))
        val ux = dx / dist; val uy = dy / dist
        val kx = hx + ux * a + uy * h                             // العمودي الذي يتجه للأمام (+x) عندما تكون القدم أسفل الورك
        val ky = hy + uy * a - ux * h
        val ex = hx + ux * d; val ey = hy + uy * d                // القدم (تُقصّ إن بعدت)
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = 0.34f * r; paint.color = pants
        c.drawLine(hx, hy, kx, ky, paint)
        c.drawLine(kx, ky, ex, ey, paint)
        paint.style = Paint.Style.FILL; paint.color = shoe
        c.drawOval(RectF(ex - 0.20f * r, ey - 0.10f * r, ex + 0.36f * r, ey + 0.15f * r), paint)
    }

    private fun darken(col: Int, f: Float) = Color.rgb((Color.red(col) * f).toInt(), (Color.green(col) * f).toInt(), (Color.blue(col) * f).toInt())

    /** صورة معاينة للمرآب: الدراجة بوضع ثابت مع راكبها. */
    fun preview(context: Context, kind: BikeKind, w: Int = 480, h: Int = 288): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val body = BitmapFactory.decodeResource(
            context.applicationContext.resources,
            if (kind == BikeKind.THIEF) R.drawable.thief_stand else R.drawable.police_stand, opts
        )
        val hip = if (kind == BikeKind.THIEF) THIEF_HIP else POLICE_HIP
        val clip = if (kind == BikeKind.THIEF) THIEF_CLIP else POLICE_CLIP
        val r = min(w / 5.6f, h * 0.92f / 5.9f)
        val anim = BikeAnim().also { it.pose(0.35f, 0.9f) }
        draw(Canvas(out), kind, body, hip, clip, 3.6f * r / hip, w / 2f, h * 0.96f, r, false, anim, 8f, 0f)
        body.recycle()
        return out
    }

    // موضع ورك صورتي الواقف (بكسل) وحدّ القصّ تحته
    const val THIEF_HIP = 197f; const val THIEF_CLIP = 205f
    const val POLICE_HIP = 232f; const val POLICE_CLIP = 246f
}
