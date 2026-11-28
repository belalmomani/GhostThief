package com.ghostthief.game.ui

import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** يعرف الوضع العائم إن كانت اللعبة نفسها ظاهرة على الشاشة (فيخفي نافذتيه حتى لا تغطيا واجهة اللعبة). */
object AppVisibility {
    @Volatile var started = 0
}

abstract class BaseActivity : AppCompatActivity() {
    // targetSdk 35+ يفرض العرض من حافة لحافة: نترك مساحة لشريط الحالة وشريط التنقل وحافة الشاشة (notch) حتى لا يغطيها المحتوى.
    override fun setContentView(layoutResID: Int) { super.setContentView(layoutResID); applySystemBarInsets() }
    override fun setContentView(view: View?) { super.setContentView(view); applySystemBarInsets() }
    override fun setContentView(view: View?, params: ViewGroup.LayoutParams?) { super.setContentView(view, params); applySystemBarInsets() }

    private fun applySystemBarInsets() {
        val content = findViewById<View>(android.R.id.content) ?: return
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.started = AppVisibility.started + 1
    }

    override fun onStop() {
        AppVisibility.started = (AppVisibility.started - 1).coerceAtLeast(0)
        super.onStop()
    }
}
