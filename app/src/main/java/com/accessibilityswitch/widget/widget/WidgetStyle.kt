package com.accessibilityswitch.widget.widget

import android.content.Context

enum class WidgetStyle(val key: String) {
    SYSTEM_DEFAULT("system_default"),
    SAMSUNG_FROSTED("samsung_frosted"),
    LIQUID_GLASS("liquid_glass"),
    ;

    companion object {
        fun fromKey(key: String?): WidgetStyle {
            return entries.firstOrNull { it.key == key } ?: SYSTEM_DEFAULT
        }
    }
}

/**
 * Customization settings for the Liquid Glass widget design.
 *
 * @property transparencyPercent 0 (solid/dense glass) to 100 (ultra-clear transparent glass).
 * @property reflectivePercent 0 (matte) to 100 (high-gloss specular rim & caustic reflection).
 * @property squishyOnPress Enables elastic squish compression & rebound animation on press.
 * @property droppedLiquidOnPress Enables glossy liquid droplet splash & ripple animation on press.
 */
data class LiquidGlassConfig(
    val transparencyPercent: Int = DEFAULT_TRANSPARENCY,
    val reflectivePercent: Int = DEFAULT_REFLECTIVE,
    val squishyOnPress: Boolean = true,
    val droppedLiquidOnPress: Boolean = true,
) {
    fun normalized(): LiquidGlassConfig = copy(
        transparencyPercent = transparencyPercent.coerceIn(0, 100),
        reflectivePercent = reflectivePercent.coerceIn(0, 100),
    )

    /**
     * Body fill alpha in [0.16f .. 0.90f] where higher transparencyPercent = clearer glass.
     * At iOS 27's midpoint default (50%), produces a richer diffused tint (~0.53) for sharper legibility.
     */
    fun bodyAlphaFactor(): Float {
        val t = transparencyPercent.coerceIn(0, 100) / 100f
        return (0.90f - t * 0.74f).coerceIn(0.16f, 0.90f)
    }

    /** Specular sheen & rim reflection intensity in [0.0f .. 1.0f]. */
    fun reflectionFactor(): Float {
        return reflectivePercent.coerceIn(0, 100) / 100f
    }

    companion object {
        const val DEFAULT_TRANSPARENCY = 50
        const val DEFAULT_REFLECTIVE = 85
    }
}

interface WidgetStyleStore {
    fun getWidgetStyle(): WidgetStyle
    fun setWidgetStyle(style: WidgetStyle)
    fun getLiquidGlassConfig(): LiquidGlassConfig
    fun setLiquidGlassConfig(config: LiquidGlassConfig)
}

class SharedPrefsWidgetStyleStore(
    context: Context,
) : WidgetStyleStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getWidgetStyle(): WidgetStyle {
        return WidgetStyle.fromKey(prefs.getString(KEY_WIDGET_STYLE, WidgetStyle.SYSTEM_DEFAULT.key))
    }

    override fun setWidgetStyle(style: WidgetStyle) {
        prefs.edit().putString(KEY_WIDGET_STYLE, style.key).apply()
    }

    override fun getLiquidGlassConfig(): LiquidGlassConfig {
        return LiquidGlassConfig(
            transparencyPercent = prefs.getInt(
                KEY_LIQUID_TRANSPARENCY,
                LiquidGlassConfig.DEFAULT_TRANSPARENCY,
            ),
            reflectivePercent = prefs.getInt(
                KEY_LIQUID_REFLECTIVE,
                LiquidGlassConfig.DEFAULT_REFLECTIVE,
            ),
            squishyOnPress = prefs.getBoolean(KEY_LIQUID_SQUISHY, true),
            droppedLiquidOnPress = prefs.getBoolean(KEY_LIQUID_DROP, true),
        ).normalized()
    }

    override fun setLiquidGlassConfig(config: LiquidGlassConfig) {
        val safe = config.normalized()
        prefs.edit()
            .putInt(KEY_LIQUID_TRANSPARENCY, safe.transparencyPercent)
            .putInt(KEY_LIQUID_REFLECTIVE, safe.reflectivePercent)
            .putBoolean(KEY_LIQUID_SQUISHY, safe.squishyOnPress)
            .putBoolean(KEY_LIQUID_DROP, safe.droppedLiquidOnPress)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "accessibility_switch_prefs"
        private const val KEY_WIDGET_STYLE = "widget_design_style"
        private const val KEY_LIQUID_TRANSPARENCY = "liquid_glass_transparency"
        private const val KEY_LIQUID_REFLECTIVE = "liquid_glass_reflective"
        private const val KEY_LIQUID_SQUISHY = "liquid_glass_squishy_on_press"
        private const val KEY_LIQUID_DROP = "liquid_glass_dropped_liquid_on_press"
    }
}
