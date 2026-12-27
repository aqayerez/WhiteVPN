package com.whitedns.vpn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import kotlin.math.min

/** A quiet, state-aware connection action for the dashboard. */
class ConnectionOrbView(context: Context) : View(context) {
    private val palette = WhiteDnsDesignTokens.forContext(context)
    private val isTelevision =
        (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    private val actionSize = dp(152f)
    private val actionBounds = RectF()
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = WhiteDnsBodyBoldTypeface
        textAlign = Paint.Align.CENTER
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = palette.teal
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }

    private var state: VpnState = VpnState.Stopped
    private var pulseAnimator: ValueAnimator? = null
    private var pulseProgress = 0f
    private var animationPaused = false

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setVpnState(newState: VpnState) {
        if (state == newState) return
        state = newState
        if (isPendingState(newState)) startPendingPulse() else stopPendingPulse()
        invalidate()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onHoverChanged(hovered: Boolean) {
        super.onHoverChanged(hovered)
        invalidate()
    }

    fun pauseAnimation() {
        animationPaused = true
        stopPendingPulse()
    }

    fun resumeAnimation() {
        animationPaused = false
        if (isAttachedToWindow && isPendingState(state)) startPendingPulse()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animationPaused && isPendingState(state)) startPendingPulse()
    }

    override fun onDetachedFromWindow() {
        stopPendingPulse()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = dp(184f).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(actionSize, min(width.toFloat(), height.toFloat()) - dp(8f)) / 2f
        if (radius <= 0f) return
        actionBounds.set(cx - radius, cy - radius, cx + radius, cy + radius)
        val pressedScale = if (isPressed) 0.97f else 1f
        canvas.save()
        canvas.scale(pressedScale, pressedScale, cx, cy)

        val accent = stateAccent()
        val filled = state == VpnState.Started || state is VpnState.Error || state == VpnState.DailyLimitReached
        circlePaint.color = when {
            filled -> accent
            isPressed -> palette.surfaceElevated2
            else -> palette.surface
        }
        canvas.drawCircle(cx, cy, radius, circlePaint)
        outlinePaint.color = when {
            filled -> accent
            isFocused || isHovered -> accent
            else -> palette.outline
        }
        outlinePaint.strokeWidth = dp(if (isFocused && isTelevision) 2f else 1f)
        canvas.drawCircle(cx, cy, radius - dp(0.5f), outlinePaint)

        if (isPendingState(state) && pulseProgress > 0f) {
            pulsePaint.color = accent
            pulsePaint.alpha = (150f * (1f - pulseProgress)).toInt().coerceIn(0, 150)
            val pulseRadius = radius + dp(3f + 11f * pulseProgress)
            canvas.drawCircle(cx, cy, pulseRadius, pulsePaint)
        }

        val foreground = if (filled) palette.onAccent else accent
        iconPaint.color = foreground
        drawStateIcon(canvas, cx, cy - dp(13f))
        drawActionLabel(canvas, cx, cy + dp(34f), radius * 1.54f, foreground)
        canvas.restore()

        if (isTelevision && isFocused) {
            focusPaint.color = accent
            canvas.drawCircle(cx, cy, radius + dp(7f), focusPaint)
        }
    }

    private fun drawStateIcon(canvas: Canvas, cx: Float, cy: Float) {
        val bounds = RectF(cx - dp(12f), cy - dp(12f), cx + dp(12f), cy + dp(12f))
        when (state) {
            VpnState.Started -> {
                canvas.drawArc(bounds, -45f, 270f, false, iconPaint)
                canvas.drawLine(cx, cy - dp(15f), cx, cy + dp(1f), iconPaint)
            }
            VpnState.Starting, VpnState.Stopping -> {
                canvas.drawArc(bounds, -90f, 235f, false, iconPaint)
            }
            is VpnState.Error, VpnState.DailyLimitReached -> {
                canvas.drawLine(cx, cy - dp(9f), cx, cy + dp(3f), iconPaint)
                circlePaint.color = iconPaint.color
                canvas.drawCircle(cx, cy + dp(8f), dp(1.6f), circlePaint)
            }
            VpnState.Stopped -> {
                canvas.drawArc(bounds, -45f, 270f, false, iconPaint)
                canvas.drawLine(cx, cy - dp(15f), cx, cy + dp(1f), iconPaint)
            }
        }
    }

    private fun drawActionLabel(canvas: Canvas, cx: Float, cy: Float, maxWidth: Float, color: Int) {
        val label = when (state) {
            VpnState.Started -> resources.getString(R.string.connect_action_disconnect)
            VpnState.Starting -> resources.getString(R.string.connect_action_connecting)
            VpnState.Stopping -> resources.getString(R.string.connect_action_disconnecting)
            is VpnState.Error -> resources.getString(R.string.connect_action_retry)
            VpnState.DailyLimitReached -> resources.getString(R.string.connect_action_usage_limit)
            VpnState.Stopped -> resources.getString(R.string.connect_action_connect)
        }
        labelPaint.textSize = sp(14f)
        val measuredWidth = labelPaint.measureText(label)
        if (measuredWidth > maxWidth) labelPaint.textSize *= maxWidth / measuredWidth
        labelPaint.color = color
        val metrics = labelPaint.fontMetrics
        canvas.drawText(label, cx, cy - (metrics.ascent + metrics.descent) / 2f, labelPaint)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (isTelevision) invalidate()
    }

    override fun performClick(): Boolean {
        super.performClick()
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.Button::class.java.name
        info.isClickable = isClickable
        info.isEnabled = isEnabled
    }

    private fun stateAccent(): Int = when (state) {
        VpnState.Started -> palette.teal
        VpnState.Starting, VpnState.Stopping -> palette.amber
        is VpnState.Error, VpnState.DailyLimitReached -> palette.red
        VpnState.Stopped -> palette.teal
    }

    private fun startPendingPulse() {
        stopPendingPulse()
        if (animationPaused || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            invalidate()
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 850L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                pulseProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (pulseAnimator === animation) {
                        pulseAnimator = null
                        pulseProgress = 0f
                        invalidate()
                    }
                }
            })
        }
        pulseAnimator = animator
        animator.start()
    }

    private fun stopPendingPulse() {
        val animator = pulseAnimator
        pulseAnimator = null
        animator?.cancel()
        pulseProgress = 0f
        invalidate()
    }

    private fun isPendingState(candidate: VpnState): Boolean =
        candidate == VpnState.Starting || candidate == VpnState.Stopping

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

}
