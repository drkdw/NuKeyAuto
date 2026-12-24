package com.ddw.nukeyauto.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.ddw.nukeyauto.data.model.LockState
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ExpressiveCardAnimatorTest {

    private val view = ShapeMorphView(ApplicationProvider.getApplicationContext())
    private val animator = ExpressiveCardAnimator(view)

    @Test
    fun `loading that ends in an error shakes, and a cancelled shake leaves no offset`() {
        // Animation frames follow the test clock instead of running on their own
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))

        animator.setInitialState(LockState.Unknown)
        animator.transitionTo(LockState.Unknown, isError = true)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        assertNotEquals(0f, view.translationX)

        animator.pause()
        assertEquals(0f, view.translationX)
    }
}
