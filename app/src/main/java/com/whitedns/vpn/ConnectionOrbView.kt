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
    private val panelBounds = RectF()
    private val iconBounds = RectF()
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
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
        contentDescription = actionLabel()
        minimumHeight = dp(64f).toInt()
        minimumWidth = dp(240f).toInt()
    }

    fun setVpnState(newState: VpnState) {
        if (state == newState) return
        state = newState
        contentDescription = actionLabel()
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
        val desiredWidth = dp(320f).toInt()
        val desiredHeight = dp(88f).toInt()
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val inset = dp(2f)
        panelBounds.set(inset, inset, width - inset, height - inset)
        val radius = min(dp(24f), panelBounds.height() / 2f)
        val accent = stateAccent()
        val pressedScale = if (isPressed) 0.985f else 1f
        val cx = panelBounds.centerX()
        val cy = panelBounds.centerY()

        canvas.save()
        canvas.scale(pressedScale, pressedScale, cx, cy)

        backgroundPaint.color = palette.surface
        canvas.drawRoundRect(panelBounds, radius, radius, backgroundPaint)
        if (state == VpnState.Started || state is VpnState.Error || state == VpnState.DailyLimitReached) {
            backgroundPaint.color = withAlpha(accent, 24)
            canvas.drawRoundRect(panelBounds, radius, radius, backgroundPaint)
        }

        // A restrained accent rail keeps connection state visible without turning the whole
        // control into a large alarm-colored button.
        val railInset = dp(2f)
        val railWidth = dp(4f)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val railLeft = if (rtl) panelBounds.right - railInset - railWidth else panelBounds.left + railInset
        val railRight = railLeft + railWidth
        val railBounds = RectF(railLeft, panelBounds.top + dp(12f), railRight, panelBounds.bottom - dp(12f))
        backgroundPaint.color = accent
        canvas.drawRoundRect(railBounds, railWidth / 2f, railWidth / 2f, backgroundPaint)

        outlinePaint.color = when {
            isFocused || isHovered -> accent
            else -> withAlpha(accent, 110)
        }
        outlinePaint.strokeWidth = dp(if (isFocused && isTelevision) 2f else 1f)
        val outlineInset = outlinePaint.strokeWidth / 2f
        val outlineBounds = RectF(panelBounds).apply { inset(outlineInset, outlineInset) }
        canvas.drawRoundRect(outlineBounds, radius, radius, outlinePaint)

        if (isPendingState(state) && pulseProgress > 0f) {
            pulsePaint.color = accent
            pulsePaint.alpha = (125f * (1f - pulseProgress)).toInt().coerceIn(0, 125)
            val expansion = dp(2f + 5f * pulseProgress)
            val pulseBounds = RectF(panelBounds).apply { inset(-expansion, -expansion) }
            canvas.drawRoundRect(pulseBounds, radius + expansion, radius + expansion, pulsePaint)
        }

        val badgeSize = min(dp(44f), panelBounds.height() - dp(16f))
        val badgeCenterX = if (rtl) panelBounds.right - dp(18f) - badgeSize / 2f
            else panelBounds.left + dp(18f) + badgeSize / 2f
        iconBounds.set(
            badgeCenterX - badgeSize / 2f,
            cy - badgeSize / 2f,
            badgeCenterX + badgeSize / 2f,
            cy + badgeSize / 2f,
        )
        backgroundPaint.color = withAlpha(accent, if (isPressed) 42 else 28)
        canvas.drawRoundRect(iconBounds, badgeSize / 2f, badgeSize / 2f, backgroundPaint)

        iconPaint.color = accent
        drawStateIcon(canvas, badgeCenterX, cy)

        val textInset = dp(12f)
        val textStart = if (rtl) panelBounds.left + dp(18f) else iconBounds.right + dp(14f)
        val textEnd = if (rtl) iconBounds.left - dp(14f) else panelBounds.right - textInset
        val textCenterX = (textStart + textEnd) / 2f
        val maxTextWidth = (textEnd - textStart).coerceAtLeast(dp(24f))
        val label = actionLabel()
        labelPaint.textSize = sp(16f)
        val measuredWidth = labelPaint.measureText(label)
        if (measuredWidth > maxTextWidth && measuredWidth > 0f) {
            labelPaint.textSize = (labelPaint.textSize * maxTextWidth / measuredWidth).coerceAtLeast(sp(11f))
        }
        labelPaint.color = if (isPressed) accent else palette.textPrimary
        val metrics = labelPaint.fontMetrics
        canvas.drawText(label, textCenterX, cy - (metrics.ascent + metrics.descent) / 2f, labelPaint)
        canvas.restore()

        if (isTelevision && isFocused) {
            focusPaint.color = accent
            val focusBounds = RectF(panelBounds).apply { inset(-dp(4f), -dp(4f)) }
            canvas.drawRoundRect(focusBounds, radius + dp(4f), radius + dp(4f), focusPaint)
        }
    }

    private fun drawStateIcon(canvas: Canvas, cx: Float, cy: Float) {
        val iconRadius = dp(10f)
        val bounds = RectF(cx - iconRadius, cy - iconRadius, cx + iconRadius, cy + iconRadius)
        when (state) {
            VpnState.Started -> {
                canvas.drawArc(bounds, -45f, 270f, false, iconPaint)
                canvas.drawLine(cx, cy - dp(13f), cx, cy + dp(1f), iconPaint)
            }
            VpnState.Starting, VpnState.Stopping -> {
                canvas.drawArc(bounds, -90f, 235f, false, iconPaint)
            }
            is VpnState.Error, VpnState.DailyLimitReached -> {
                canvas.drawLine(cx, cy - dp(7f), cx, cy + dp(2f), iconPaint)
                backgroundPaint.color = iconPaint.color
                canvas.drawCircle(cx, cy + dp(6.5f), dp(1.4f), backgroundPaint)
            }
            VpnState.Stopped -> {
                canvas.drawArc(bounds, -45f, 270f, false, iconPaint)
                canvas.drawLine(cx, cy - dp(13f), cx, cy + dp(1f), iconPaint)
            }
        }
    }

    private fun actionLabel(): String = when (state) {
        VpnState.Started -> resources.getString(R.string.connect_action_disconnect)
        VpnState.Starting -> resources.getString(R.string.connect_action_connecting)
        VpnState.Stopping -> resources.getString(R.string.connect_action_disconnecting)
        is VpnState.Error -> resources.getString(R.string.connect_action_retry)
        VpnState.DailyLimitReached -> resources.getString(R.string.connect_action_usage_limit)
        VpnState.Stopped -> resources.getString(R.string.connect_action_connect)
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

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00ffffff) or (alpha.coerceIn(0, 255) shl 24)

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
}
