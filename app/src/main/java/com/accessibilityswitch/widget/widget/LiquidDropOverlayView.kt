package com.accessibilityswitch.widget.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * 60fps overlay view used in MainActivity's live Liquid Glass preview to render expanding
 * refractive ripples and falling glossy droplets whenever the preview is pressed.
 */
class LiquidDropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var animator: ValueAnimator? = null
    private var progress: Float = 0f
    private var impactX: Float = 0f
    private var impactY: Float = 0f
    private var isOnState: Boolean = true
    private var reflectionFactor: Float = 0.8f
    private var active: Boolean = false

    fun triggerDrop(
        x: Float,
        y: Float,
        isOn: Boolean,
        reflection: Float,
    ) {
        animator?.cancel()
        impactX = if (x > 0f) x else width * 0.78f
        impactY = if (y > 0f) y else height * 0.50f
        isOnState = isOn
        reflectionFactor = reflection.coerceIn(0f, 1f)
        active = true

        animator = ValueAnimator.ofFloat(0.05f, 1f).apply {
            duration = 520L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                progress = anim.animatedValue as Float
                if (progress >= 0.99f) {
                    active = false
                }
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active || width <= 0 || height <= 0) return

        LiquidGlassRenderer.drawLiquidSplash(
            canvas = canvas,
            centerX = impactX,
            centerY = impactY,
            maxRadius = height * 0.68f,
            progress = progress,
            isOn = isOnState,
            reflection = reflectionFactor,
        )
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
