package com.whitedns.vpn

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs

/** Theme-aware canvas for the connection workbench; its content and actions stay host-owned. */
internal class ConnectionTestingPage(context: Context) : FrameLayout(context) {
    private val palette = WhiteDnsDesignTokens.palette(
        when (AppThemePreferenceStore(context).read()) {
            AppThemeMode.Dark -> true
            AppThemeMode.Light -> false
            AppThemeMode.System -> WhiteDnsDesignTokens.forContext(context).isDark
        },
    )

    init {
        background = createBackdrop()
        clipToPadding = false
        isFocusable = false
    }

    /** Keep the tonal, theme-aware canvas when the activity initializes its page host. */
    override fun setBackgroundColor(color: Int) {
        background = createBackdrop()
    }

    /** The activity attaches its existing workbench as one bounded, elevated surface. */
    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        if (child !is MaxWidthLinearLayout) return

        child.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(palette.surface, palette.surfaceElevated1),
        ).apply {
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), palette.outline)
        }
        child.clipToOutline = true
        child.elevation = dp(4).toFloat()

        (child.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val sideInset = dp(14)
            params.marginStart = sideInset
            params.marginEnd = sideInset
            params.topMargin = dp(10)
            params.bottomMargin = dp(10)
            params.gravity = Gravity.CENTER_HORIZONTAL
            child.layoutParams = params
        }
        child.invalidate()
    }

    private fun createBackdrop() = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(palette.background, palette.surface),
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    var onSwipeBack: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }

            MotionEvent.ACTION_UP -> if (
                ConnectionTestingSwipePolicy.shouldClose(
                    distanceX = event.x - downX,
                    distanceY = event.y - downY,
                    pageWidth = width.toFloat(),
                    density = resources.displayMetrics.density,
                    isRtl = layoutDirection == LAYOUT_DIRECTION_RTL,
                )
            ) {
                MotionEvent.obtain(event).also { cancel ->
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
                post { onSwipeBack?.invoke() }
                return true
            }
        }
        return super.dispatchTouchEvent(event)
    }
}

internal object ConnectionTestingSwipePolicy {
    fun shouldClose(
        distanceX: Float,
        distanceY: Float,
        pageWidth: Float,
        density: Float,
        isRtl: Boolean = false,
    ): Boolean {
        val backDistance = if (isRtl) -distanceX else distanceX
        return backDistance >= maxOf(72f * density, pageWidth * 0.18f) &&
            backDistance >= abs(distanceY) * 1.25f
    }
}
