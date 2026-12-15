package top.niunaijun.blackboxa.view.main

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import top.niunaijun.blackboxa.R

/**
 * A draggable scroll thumb on the left edge of a list (like a gallery's fast scroll), with a
 * bubble that shows where you are. Touches away from the left edge go through to the list.
 */
class FastScrollerView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var rv: RecyclerView? = null
    private var labelFor: (Int) -> String? = { null }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private val touchWidth = dp(36f)
    private val thumbW = dp(6f)
    private val thumbWDrag = dp(10f)
    private val thumbH = dp(52f)
    private val accent = ContextCompat.getColor(context, R.color.primary)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.white)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    private var dragging = false
    private var alphaNow = 0f
    private var thumbTop = 0f
    private val hide = Runnable { animateAlpha(0f) }

    fun attach(recyclerView: RecyclerView, label: (Int) -> String?) {
        rv = recyclerView
        labelFor = label
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) {
                if (!scrollable()) return
                syncThumb()
                if (dy != 0 && !dragging) show()
            }
        })
    }

    private fun scrollable(): Boolean {
        val r = rv ?: return false
        return r.computeVerticalScrollRange() > r.computeVerticalScrollExtent() + dp(40f)
    }

    private fun syncThumb() {
        val r = rv ?: return
        val range = (r.computeVerticalScrollRange() - r.computeVerticalScrollExtent()).coerceAtLeast(1)
        val frac = r.computeVerticalScrollOffset().toFloat() / range
        thumbTop = paddingTop + frac.coerceIn(0f, 1f) * (usable() - thumbH)
        invalidate()
    }

    private fun usable() = (height - paddingTop - paddingBottom).toFloat()

    private fun show() {
        removeCallbacks(hide)
        animateAlpha(1f)
        postDelayed(hide, 1400)
    }

    private var anim: android.animation.ValueAnimator? = null
    private fun animateAlpha(to: Float) {
        anim?.cancel()
        anim = android.animation.ValueAnimator.ofFloat(alphaNow, to).apply {
            duration = 200
            addUpdateListener { alphaNow = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (alphaNow <= 0f) return
        val a = (alphaNow * 255).toInt()
        val w = if (dragging) thumbWDrag else thumbW
        val x = dp(4f)
        trackPaint.color = accent
        trackPaint.alpha = (a * 0.15f).toInt()
        rect.set(x, paddingTop.toFloat(), x + w, paddingTop + usable())
        canvas.drawRoundRect(rect, w / 2, w / 2, trackPaint)
        thumbPaint.color = accent
        thumbPaint.alpha = a
        rect.set(x, thumbTop, x + w, thumbTop + thumbH)
        canvas.drawRoundRect(rect, w / 2, w / 2, thumbPaint)

        if (dragging) {
            val label = currentLabel() ?: return
            val size = dp(56f)
            val cy = (thumbTop + thumbH / 2).coerceIn(size / 2, height - size / 2)
            val left = x + w + dp(14f)
            val bw = maxOf(size, textPaint.measureText(label) + dp(28f))
            rect.set(left, cy - size / 2, left + bw, cy + size / 2)
            bubblePaint.alpha = a
            canvas.drawRoundRect(rect, size / 2, size / 2, bubblePaint)
            val fm = textPaint.fontMetrics
            canvas.drawText(label, rect.centerX(), cy - (fm.ascent + fm.descent) / 2, textPaint)
        }
    }

    private fun currentLabel(): String? {
        val lm = rv?.layoutManager as? LinearLayoutManager ?: return null
        val pos = lm.findFirstVisibleItemPosition()
        return if (pos >= 0) labelFor(pos) else null
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = rv ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (e.x > touchWidth || !scrollable()) return false
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(hide)
                animateAlpha(1f)
                scrollTo(e.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) { scrollTo(e.y); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                invalidate()
                postDelayed(hide, 900)
                return true
            }
        }
        return dragging
    }

    private fun scrollTo(y: Float) {
        val r = rv ?: return
        val lm = r.layoutManager as? LinearLayoutManager ?: return
        val count = r.adapter?.itemCount ?: 0
        if (count == 0) return
        val frac = ((y - paddingTop - thumbH / 2) / (usable() - thumbH)).coerceIn(0f, 1f)
        thumbTop = paddingTop + frac * (usable() - thumbH)
        val pos = (frac * (count - 1)).toInt()
        r.stopScroll()
        lm.scrollToPositionWithOffset(pos, 0)
        invalidate()
    }
}
