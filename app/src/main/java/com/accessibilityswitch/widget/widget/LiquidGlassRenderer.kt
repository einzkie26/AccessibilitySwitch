package com.accessibilityswitch.widget.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class LiquidPressPhase {
    IDLE,
    SQUISH_DOWN,
    REBOUND,
}

/**
 * Renders iOS 27-inspired Liquid Glass bitmaps (card background, pill switch track, and
 * dropped-liquid splash effects) honoring Transparency (Tinted ↔ Clear), Reflective,
 * Squishy, and Dropped Liquid settings.
 *
 * Key iOS 27 Liquid Glass characteristics rendered here:
 * - Uniform diffused glass body with richer midpoint tint for sharper contrast & legibility
 * - Fixed vertical overhead lighting with crisp top and bottom specular edge highlights
 * - Darkened outer edge outline paired with a bright luminous inner specular rim for depth
 * - Built-in LRU bitmap cache so state flips and animations never hitch the UI thread
 */
object LiquidGlassRenderer {

    private const val CARD_WIDTH = 340
    private const val CARD_HEIGHT = 112
    private const val TRACK_WIDTH = 136
    private const val TRACK_HEIGHT = 72

    private data class CacheKey(
        val isCard: Boolean,
        val isOn: Boolean,
        val isDarkMode: Boolean,
        val transparencyPercent: Int,
        val reflectivePercent: Int,
        val phase: LiquidPressPhase,
    )

    private val bitmapCache = object : LruCache<CacheKey, Bitmap>(24) {}

    /**
     * Pre-renders both ON and OFF bitmaps into the cache so tapping the widget or in-app
     * preview swaps states instantly with zero synchronous Canvas allocation during animation.
     */
    fun prewarm(isDarkMode: Boolean, config: LiquidGlassConfig) {
        val safe = config.normalized()
        renderCardBackground(isOn = true, isDarkMode = isDarkMode, config = safe)
        renderCardBackground(isOn = false, isDarkMode = isDarkMode, config = safe)
        renderSwitchTrack(isOn = true, isDarkMode = isDarkMode, config = safe)
        renderSwitchTrack(isOn = false, isDarkMode = isDarkMode, config = safe)
    }

    fun renderCardBackground(
        isOn: Boolean,
        isDarkMode: Boolean,
        config: LiquidGlassConfig,
        phase: LiquidPressPhase = LiquidPressPhase.IDLE,
    ): Bitmap {
        val safe = config.normalized()
        val effectivePhase = if (safe.squishyOnPress) phase else LiquidPressPhase.IDLE
        val key = CacheKey(
            isCard = true,
            isOn = isOn,
            isDarkMode = isDarkMode,
            transparencyPercent = safe.transparencyPercent,
            reflectivePercent = safe.reflectivePercent,
            phase = effectivePhase,
        )
        bitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val bitmap = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val (insetX, insetY) = squishInsets(
            enabled = safe.squishyOnPress,
            phase = effectivePhase,
            baseInset = 4f,
            squishX = 11f,
            squishY = 8f,
            reboundX = 2f,
            reboundY = 10f,
        )

        val rect = RectF(
            insetX,
            insetY,
            CARD_WIDTH - insetX,
            CARD_HEIGHT - insetY,
        )
        val cornerRadius = (rect.height() * 0.44f).coerceAtMost(48f)

        drawIos27GlassBody(
            canvas = canvas,
            rect = rect,
            cornerRadius = cornerRadius,
            isOn = isOn,
            isDarkMode = isDarkMode,
            bodyAlpha = safe.bodyAlphaFactor(),
            reflection = safe.reflectionFactor(),
            isTrack = false,
            phase = effectivePhase,
        )

        bitmapCache.put(key, bitmap)
        return bitmap
    }

    fun renderSwitchTrack(
        isOn: Boolean,
        isDarkMode: Boolean,
        config: LiquidGlassConfig,
        phase: LiquidPressPhase = LiquidPressPhase.IDLE,
    ): Bitmap {
        val safe = config.normalized()
        val effectivePhase = if (safe.squishyOnPress) phase else LiquidPressPhase.IDLE
        val key = CacheKey(
            isCard = false,
            isOn = isOn,
            isDarkMode = isDarkMode,
            transparencyPercent = safe.transparencyPercent,
            reflectivePercent = safe.reflectivePercent,
            phase = effectivePhase,
        )
        bitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val bitmap = Bitmap.createBitmap(TRACK_WIDTH, TRACK_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val (insetX, insetY) = squishInsets(
            enabled = safe.squishyOnPress,
            phase = effectivePhase,
            baseInset = 2.5f,
            squishX = 7f,
            squishY = 5.5f,
            reboundX = 1.5f,
            reboundY = 7f,
        )

        val rect = RectF(
            insetX,
            insetY,
            TRACK_WIDTH - insetX,
            TRACK_HEIGHT - insetY,
        )
        val cornerRadius = rect.height() / 2f

        drawIos27GlassBody(
            canvas = canvas,
            rect = rect,
            cornerRadius = cornerRadius,
            isOn = isOn,
            isDarkMode = isDarkMode,
            bodyAlpha = (safe.bodyAlphaFactor() + if (isOn) 0.28f else 0.14f).coerceIn(0.24f, 0.95f),
            reflection = safe.reflectionFactor(),
            isTrack = true,
            phase = effectivePhase,
        )

        bitmapCache.put(key, bitmap)
        return bitmap
    }

    fun renderDroppedLiquidOverlay(
        isCard: Boolean,
        isOn: Boolean,
        config: LiquidGlassConfig,
        phase: LiquidPressPhase,
    ): Bitmap? {
        val safe = config.normalized()
        if (!safe.droppedLiquidOnPress || phase == LiquidPressPhase.IDLE) return null

        val width = if (isCard) CARD_WIDTH else TRACK_WIDTH
        val height = if (isCard) CARD_HEIGHT else TRACK_HEIGHT
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val progress = when (phase) {
            LiquidPressPhase.SQUISH_DOWN -> 0.36f
            LiquidPressPhase.REBOUND -> 0.78f
            LiquidPressPhase.IDLE -> 0f
        }
        val impactX = if (isCard) width * 0.78f else width * 0.50f
        val impactY = height * 0.50f

        drawLiquidSplash(
            canvas = canvas,
            centerX = impactX,
            centerY = impactY,
            maxRadius = height * 0.62f,
            progress = progress,
            isOn = isOn,
            reflection = safe.reflectionFactor(),
        )
        return bitmap
    }

    fun drawLiquidSplash(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        maxRadius: Float,
        progress: Float,
        isOn: Boolean,
        reflection: Float,
    ) {
        val clamped = progress.coerceIn(0f, 1f)
        val fade = (1f - clamped).coerceIn(0f, 1f)
        val accentRgb = if (isOn) Color.rgb(52, 211, 153) else Color.rgb(226, 232, 240)
        val rimBoost = 0.60f + 0.40f * reflection.coerceIn(0f, 1f)

        // 1. Expanding crisp refractive liquid ripple rings with subtle dark contour
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        for (i in 0..1) {
            val ringProgress = (clamped - i * 0.15f).coerceIn(0f, 1f)
            if (ringProgress <= 0f) continue
            val radius = maxRadius * (0.26f + ringProgress * 0.96f)
            val alpha = (225 * (1f - ringProgress) * rimBoost).roundToInt().coerceIn(0, 255)

            // Subtle outer dark edge on ripple for iOS 27 contrast
            ringPaint.strokeWidth = 1.4f
            ringPaint.color = Color.argb((alpha * 0.32f).roundToInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawCircle(centerX, centerY, radius + 1.8f, ringPaint)

            // Bright specular white ripple ring
            ringPaint.strokeWidth = (3.2f - ringProgress * 1.8f).coerceAtLeast(1.2f)
            ringPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(centerX, centerY, radius, ringPaint)

            // Tinted inner refraction ring
            ringPaint.strokeWidth = 1.5f
            ringPaint.color = Color.argb(
                (alpha * 0.60f).roundToInt().coerceIn(0, 255),
                Color.red(accentRgb),
                Color.green(accentRgb),
                Color.blue(accentRgb),
            )
            canvas.drawCircle(centerX, centerY, (radius - 1.8f).coerceAtLeast(1f), ringPaint)
        }

        // 2. Glossy splashing & dripping optical glass beads
        val dropletAngles = floatArrayOf(-152f, -108f, -42f, 18f, 70f, 134f)
        val dropletSizes = floatArrayOf(7.2f, 5.2f, 8.2f, 6.2f, 8.6f, 5.8f)
        val dropletSpeeds = floatArrayOf(0.95f, 0.72f, 1.04f, 0.84f, 1.10f, 0.78f)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val outerDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
        }
        val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        for (idx in dropletAngles.indices) {
            val rad = Math.toRadians(dropletAngles[idx].toDouble())
            val dist = maxRadius * (0.20f + clamped * 0.90f * dropletSpeeds[idx])
            val gravityDrop = clamped * clamped * (maxRadius * 0.36f)
            val dx = centerX + (cos(rad) * dist).toFloat()
            val dy = centerY + (sin(rad) * dist).toFloat() + gravityDrop
            val radius = dropletSizes[idx] * (0.85f + 0.28f * (1f - clamped))

            val bodyAlpha = (210 * fade * rimBoost).roundToInt().coerceIn(0, 255)
            fillPaint.shader = RadialGradient(
                dx,
                dy - radius * 0.32f,
                radius * 1.45f,
                intArrayOf(
                    Color.argb((248 * fade).roundToInt().coerceIn(0, 255), 255, 255, 255),
                    Color.argb(bodyAlpha, Color.red(accentRgb), Color.green(accentRgb), Color.blue(accentRgb)),
                    Color.argb((bodyAlpha * 0.55f).roundToInt(), 255, 255, 255),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            val dropRect = RectF(
                dx - radius * 0.90f,
                dy - radius * (1.0f + clamped * 0.24f),
                dx + radius * 0.90f,
                dy + radius * (1.08f + clamped * 0.28f),
            )
            canvas.drawOval(dropRect, fillPaint)

            // Darkened outer edge + crisp white specular rim matching iOS 27 droplets
            outerDarkPaint.color = Color.argb((95 * fade).roundToInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawOval(
                RectF(dropRect.left - 0.8f, dropRect.top - 0.8f, dropRect.right + 0.8f, dropRect.bottom + 0.8f),
                outerDarkPaint,
            )
            rimPaint.color = Color.argb((235 * fade * rimBoost).roundToInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawOval(dropRect, rimPaint)

            // Vertical overhead specular glint dot
            glintPaint.color = Color.argb((255 * fade).roundToInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(dx, dy - radius * 0.36f, (radius * 0.26f).coerceAtLeast(1.4f), glintPaint)
        }
    }

    /**
     * Draws an iOS 27 Liquid Glass surface:
     * 1. Soft outer drop shadow for layered elevation
     * 2. Uniform vertically-diffused translucent glass fill (richer frosted clarity)
     * 3. Subtle optical lens inner-edge frost ring
     * 4. Bright overhead vertical top specular crown + bottom counter-reflection glow
     * 5. Signature iOS 27 double border: darkened outer contour + bright top/bottom inner specular rim
     */
    private fun drawIos27GlassBody(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        isOn: Boolean,
        isDarkMode: Boolean,
        bodyAlpha: Float,
        reflection: Float,
        isTrack: Boolean,
        phase: LiquidPressPhase,
    ) {
        val clipPath = Path().apply {
            addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        }

        // 0. Subtle ambient separation shadow beneath the glass layer
        if (!isTrack) {
            val shadowRect = RectF(rect.left, rect.top + 1.5f, rect.right, rect.bottom + 2.5f)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3.2f
                color = Color.argb(if (isDarkMode) 95 else 46, 0, 0, 0)
            }
            canvas.drawRoundRect(shadowRect, cornerRadius, cornerRadius, shadowPaint)
        }

        // 1. Uniform vertically diffused translucent glass fill (iOS 27 stronger diffusion & cleaner tint)
        val aTop = (255 * (bodyAlpha * 1.06f).coerceAtMost(0.95f)).roundToInt().coerceIn(34, 244)
        val aMid = (255 * (bodyAlpha * 0.92f).coerceAtMost(0.92f)).roundToInt().coerceIn(28, 236)
        val aBot = (255 * (bodyAlpha * 0.98f).coerceAtMost(0.94f)).roundToInt().coerceIn(32, 240)

        val colors = when {
            isTrack && isOn -> intArrayOf(
                Color.argb(aTop, 52, 211, 153),
                Color.argb(aMid, 16, 185, 129),
                Color.argb(aBot, 4, 145, 100),
            )

            isTrack && !isOn -> if (isDarkMode) {
                intArrayOf(
                    Color.argb(aTop, 71, 85, 105),
                    Color.argb(aMid, 30, 41, 59),
                    Color.argb(aBot, 15, 23, 42),
                )
            } else {
                intArrayOf(
                    Color.argb(aTop, 226, 232, 240),
                    Color.argb(aMid, 176, 190, 206),
                    Color.argb(aBot, 148, 163, 184),
                )
            }

            isDarkMode && isOn -> intArrayOf(
                Color.argb(aTop, 18, 78, 63),
                Color.argb(aMid, 11, 48, 43),
                Color.argb(aBot, 10, 24, 34),
            )

            isDarkMode && !isOn -> intArrayOf(
                Color.argb(aTop, 42, 52, 68),
                Color.argb(aMid, 22, 30, 44),
                Color.argb(aBot, 14, 20, 32),
            )

            !isDarkMode && isOn -> intArrayOf(
                Color.argb(aTop, 250, 255, 253),
                Color.argb(aMid, 224, 248, 237),
                Color.argb(aBot, 194, 240, 219),
            )

            else -> intArrayOf(
                Color.argb(aTop, 255, 255, 255),
                Color.argb(aMid, 238, 243, 249),
                Color.argb(aBot, 219, 228, 239),
            )
        }

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                colors,
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bodyPaint)

        // 2. Clipped internal optical diffusion & overhead vertical specular highlights (iOS 27)
        canvas.save()
        canvas.clipPath(clipPath)

        // 2a. Uniform misty optical frost diffusion across center (enhances wallpaper legibility)
        val diffusionAlpha = ((14 + 34 * bodyAlpha) * if (isDarkMode) 0.55f else 1.0f).roundToInt().coerceIn(8, 64)
        val diffusionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                rect.centerX(),
                rect.centerY(),
                rect.width() * 0.65f,
                intArrayOf(
                    Color.argb(diffusionAlpha, 255, 255, 255),
                    Color.argb((diffusionAlpha * 0.35f).roundToInt(), 255, 255, 255),
                    Color.argb(0, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, diffusionPaint)

        if (reflection > 0.01f) {
            val pressReflectBoost = if (phase == LiquidPressPhase.SQUISH_DOWN) 1.15f else 1.0f
            val r = (reflection * pressReflectBoost).coerceAtMost(1.0f)

            // 2b. Crisp overhead vertical top specular crown (iOS 27 fixed overhead light angle)
            val topCrownHeight = rect.height() * 0.38f
            val topCrownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.left,
                    rect.top + topCrownHeight,
                    intArrayOf(
                        Color.argb((235 * r).roundToInt().coerceIn(0, 255), 255, 255, 255),
                        Color.argb((95 * r).roundToInt().coerceIn(0, 255), 255, 255, 255),
                        Color.argb(0, 255, 255, 255),
                    ),
                    floatArrayOf(0f, 0.32f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(
                rect.left,
                rect.top,
                rect.right,
                rect.top + topCrownHeight,
                topCrownPaint,
            )

            // 2c. Concentrated top lens bright hairline arc (gives razor-sharp iOS 27 glass edge)
            val topArcHeight = (rect.height() * 0.14f).coerceAtLeast(8f)
            val topArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.left,
                    rect.top + topArcHeight,
                    intArrayOf(
                        Color.argb((250 * r).roundToInt().coerceIn(0, 255), 255, 255, 255),
                        Color.argb(0, 255, 255, 255),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            val topArcRect = RectF(
                rect.left + rect.width() * 0.04f,
                rect.top,
                rect.right - rect.width() * 0.04f,
                rect.top + topArcHeight,
            )
            canvas.drawRect(topArcRect, topArcPaint)

            // 2d. Brighter bottom edge counter-reflection (signature iOS 27 top & bottom edge light)
            val bottomGlowHeight = rect.height() * 0.24f
            val bottomTintR = if (isOn) 190 else 255
            val bottomTintG = 255
            val bottomTintB = if (isOn) 232 else 255
            val bottomGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left,
                    rect.bottom,
                    rect.left,
                    rect.bottom - bottomGlowHeight,
                    intArrayOf(
                        Color.argb((175 * r).roundToInt().coerceIn(0, 255), bottomTintR, bottomTintG, bottomTintB),
                        Color.argb((52 * r).roundToInt().coerceIn(0, 255), bottomTintR, bottomTintG, bottomTintB),
                        Color.argb(0, bottomTintR, bottomTintG, bottomTintB),
                    ),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(
                rect.left,
                rect.bottom - bottomGlowHeight,
                rect.right,
                rect.bottom,
                bottomGlowPaint,
            )
        }

        canvas.restore()

        // 3. Signature iOS 27 inner luminous specular rim (bright top & bottom, clean subtle sides)
        val innerInset = if (isTrack) 1.3f else 1.5f
        val innerRect = RectF(
            rect.left + innerInset,
            rect.top + innerInset,
            rect.right - innerInset,
            rect.bottom - innerInset,
        )
        val innerRadius = (cornerRadius - innerInset).coerceAtLeast(4f)
        val rimTopAlpha = (145 + 110 * reflection).roundToInt().coerceIn(130, 255)
        val rimMidAlpha = (38 + 52 * reflection).roundToInt().coerceIn(32, 110)
        val rimBotAlpha = (115 + 110 * reflection).roundToInt().coerceIn(95, 235)
        val rimBotColor = if (isOn) {
            Color.argb(rimBotAlpha, 185, 250, 224)
        } else {
            Color.argb(rimBotAlpha, 255, 255, 255)
        }

        val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = if (isTrack) 2.2f else 2.4f
            shader = LinearGradient(
                innerRect.left,
                innerRect.top,
                innerRect.left,
                innerRect.bottom,
                intArrayOf(
                    Color.argb(rimTopAlpha, 255, 255, 255),
                    Color.argb(rimMidAlpha, 255, 255, 255),
                    Color.argb(rimMidAlpha, 255, 255, 255),
                    rimBotColor,
                ),
                floatArrayOf(0f, 0.28f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(innerRect, innerRadius, innerRadius, innerRimPaint)

        // 4. Signature iOS 27 darkened outer edge outline for crisp depth & wallpaper separation
        val outerDarkAlpha = when {
            isDarkMode && isTrack -> 145
            isDarkMode -> 150
            isTrack && isOn -> 72
            isTrack -> 88
            else -> 82
        }
        val outerEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = if (isTrack) 1.5f else 1.7f
            color = Color.argb(outerDarkAlpha, 8, 12, 20)
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, outerEdgePaint)
    }

    private fun squishInsets(
        enabled: Boolean,
        phase: LiquidPressPhase,
        baseInset: Float,
        squishX: Float,
        squishY: Float,
        reboundX: Float,
        reboundY: Float,
    ): Pair<Float, Float> {
        if (!enabled) return baseInset to baseInset
        return when (phase) {
            LiquidPressPhase.IDLE -> baseInset to baseInset
            LiquidPressPhase.SQUISH_DOWN -> squishX to squishY
            LiquidPressPhase.REBOUND -> reboundX to reboundY
        }
    }
}
