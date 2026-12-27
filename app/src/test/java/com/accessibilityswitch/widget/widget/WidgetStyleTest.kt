package com.accessibilityswitch.widget.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStyleTest {

    @Test
    fun fromKeyResolvesAllThreeDesignsAndDefaultsSafely() {
        assertEquals(WidgetStyle.SYSTEM_DEFAULT, WidgetStyle.fromKey("system_default"))
        assertEquals(WidgetStyle.SAMSUNG_FROSTED, WidgetStyle.fromKey("samsung_frosted"))
        assertEquals(WidgetStyle.LIQUID_GLASS, WidgetStyle.fromKey("liquid_glass"))
        assertEquals(WidgetStyle.SYSTEM_DEFAULT, WidgetStyle.fromKey(null))
        assertEquals(WidgetStyle.SYSTEM_DEFAULT, WidgetStyle.fromKey("unknown_theme"))
    }

    @Test
    fun allThreeWidgetStylesUseDistinctCardAndTrackDrawables() {
        val system = WidgetUpdater.styleResourcesFor(WidgetStyle.SYSTEM_DEFAULT)
        val frosted = WidgetUpdater.styleResourcesFor(WidgetStyle.SAMSUNG_FROSTED)
        val liquid = WidgetUpdater.styleResourcesFor(WidgetStyle.LIQUID_GLASS)

        assertNotEquals(system.cardBgOn, frosted.cardBgOn)
        assertNotEquals(frosted.cardBgOn, liquid.cardBgOn)
        assertNotEquals(system.cardBgOn, liquid.cardBgOn)

        assertNotEquals(system.trackOn, frosted.trackOn)
        assertNotEquals(frosted.trackOn, liquid.trackOn)
        assertNotEquals(system.thumbDrawable, liquid.thumbDrawable)
    }

    @Test
    fun liquidGlassConfigClampsOutOfRangeValuesAndMapsTransparencyInverseToAlpha() {
        val clampedLow = LiquidGlassConfig(transparencyPercent = -20, reflectivePercent = -5).normalized()
        assertEquals(0, clampedLow.transparencyPercent)
        assertEquals(0, clampedLow.reflectivePercent)

        val clampedHigh = LiquidGlassConfig(transparencyPercent = 150, reflectivePercent = 200).normalized()
        assertEquals(100, clampedHigh.transparencyPercent)
        assertEquals(100, clampedHigh.reflectivePercent)

        // Higher transparency percentage must produce lower fill alpha (clearer glass)
        assertTrue(clampedHigh.bodyAlphaFactor() < clampedLow.bodyAlphaFactor())
        assertEquals(0f, clampedLow.reflectionFactor(), 0.001f)
        assertEquals(1f, clampedHigh.reflectionFactor(), 0.001f)
    }

    @Test
    fun liquidGlassDefaultsMatchIos27MidpointTintAndBrightSpeculars() {
        val defaults = LiquidGlassConfig()
        assertEquals(50, defaults.transparencyPercent)
        assertEquals(85, defaults.reflectivePercent)
        assertTrue(defaults.squishyOnPress)
        assertTrue(defaults.droppedLiquidOnPress)
        // Midpoint tint sits comfortably in the legible translucent glass zone (~0.53)
        assertTrue(defaults.bodyAlphaFactor() in 0.45f..0.60f)
    }
}
