package top.niunaijun.blackboxa.view.list

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import top.niunaijun.blackboxa.R

/** Small vertical A–Z / א–ת index on the side of the list, like a contacts sidebar. */
class LetterIndexView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var letters: List<String> = emptyList()
        set(value) { field = value; selected = -1; requestLayout(); invalidate() }

    /** Called with the letter under the finger while touching; null when the finger is lifted. */
    var onLetter: ((letter: String?, centerY: Float) -> Unit)? = null

    private var selected = -1
    private var touching = false

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private val maxStep = dp(18f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10.5f, resources.displayMetrics)
        isFakeBoldText = true
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textColor = ContextCompat.getColor(context, R.color.secondary_text)
    private val accent = ContextCompat.getColor(context, R.color.primary)
    private val bgRect = RectF()

    /** Highlights [letter] without a touch (used while the list scrolls). */
    fun highlight(letter: String?) {
        if (touching) return
        val i = if (letter == null) -1 else letters.indexOf(letter)
        if (i != selected) { selected = i; invalidate() }
    }

    private fun step(): Float {
        if (letters.isEmpty()) return 0f
        val usable = height - paddingTop - paddingBottom
        return minOf(maxStep, usable.toFloat() / letters.size)
    }

    private fun top(): Float {
        val usable = height - paddingTop - paddingBottom
        return paddingTop + (usable - step() * letters.size) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        if (letters.isEmpty()) return
        val step = step()
        val top = top()
        val cx = width / 2f
        if (touching) {
            bgPaint.color = (accent and 0x00FFFFFF) or 0x22000000
            bgRect.set(dp(3f), top - dp(4f), width - dp(3f), top + step * letters.size + dp(4f))
            canvas.drawRoundRect(bgRect, width / 2f, width / 2f, bgPaint)
        }
        val fm = paint.fontMetrics
        letters.forEachIndexed { i, l ->
            val cy = top + step * i + step / 2f
            if (i == selected) {
                dotPaint.color = accent
                canvas.drawCircle(cx, cy, minOf(step, dp(18f)) / 2f, dotPaint)
                paint.color = ContextCompat.getColor(context, R.color.white)
            } else {
                paint.color = textColor
            }
            canvas.drawText(l, cx, cy - (fm.ascent + fm.descent) / 2f, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touching = true
                val step = step()
                val i = ((event.y - top()) / step).toInt().coerceIn(0, letters.size - 1)
                if (i != selected || event.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (i != selected) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    selected = i
                    onLetter?.invoke(letters[i], top() + step * i + step / 2f)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                onLetter?.invoke(null, 0f)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
