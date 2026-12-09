package com.foodtracker.android.recipe.cast

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** With no receiver app id (whatever GoogleCast.xcconfig holds): OFF, no backend, nothing made, so
 *  nothing asks for CastContext. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GoogleCastOffTest {

    @After
    fun tearDown() = GoogleCast.resetForTests()

    @Test
    fun noAppIdMeansNoGoogleCast() {
        var made = 0
        GoogleCast.appIdOverride = ""
        GoogleCast.factory = { made++; error("no backend without an id") }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(GoogleCastState.OFF, GoogleCast.state(context))
        assertNull(GoogleCast.backend(context))
        assertEquals(0, made)
    }
}
