package com.foodtracker.android.recipe.cast

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleCastGateTest {

    private fun state(id: String, sdk: Int, play: Boolean = true, granted: Boolean = false) =
        googleCastState(id, sdk, { play }, { granted })

    @Test
    fun offWithoutAnIdOrPlayServices() {
        assertEquals(GoogleCastState.OFF, state("", 36))
        assertEquals(GoogleCastState.OFF, state("  ", 37, granted = true))
        assertEquals(GoogleCastState.OFF, state("1A2B3C4D", 36, play = false))
        assertEquals(GoogleCastState.OFF, state("1A2B3C4D", 37, play = false, granted = true))
    }

    @Test
    fun onUpToAndroid16WithoutAnyPermission() {
        assertEquals(GoogleCastState.ON, state("1A2B3C4D", 24))
        assertEquals(GoogleCastState.ON, state("1A2B3C4D", 36))
    }

    @Test
    fun android17NeedsTheLocalNetworkPermission() {
        assertEquals(GoogleCastState.NEEDS_PERMISSION, state("1A2B3C4D", 37))
        assertEquals(GoogleCastState.NEEDS_PERMISSION, state("1A2B3C4D", 38))
        assertEquals(GoogleCastState.ON, state("1A2B3C4D", 37, granted = true))
        assertEquals(GoogleCastState.ON, state("1A2B3C4D", 38, granted = true))
    }

    @Test
    fun asksPlayServicesOnlyWithAnIdAndThePermissionOnlyOn17() {
        var play = 0
        var permission = 0
        val ask = { id: String, sdk: Int -> googleCastState(id, sdk, { play++; true }, { permission++; true }) }
        ask("", 37)
        assertEquals(0 to 0, play to permission)
        ask("1A2B3C4D", 36)
        assertEquals(1 to 0, play to permission)
        ask("1A2B3C4D", 37)
        assertEquals(2 to 1, play to permission)
        googleCastState("1A2B3C4D", 37, { false }, { permission++; true })
        assertEquals(1, permission)
    }
}
