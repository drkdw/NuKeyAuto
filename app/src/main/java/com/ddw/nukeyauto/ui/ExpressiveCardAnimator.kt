package com.ddw.nukeyauto.ui

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import com.ddw.nukeyauto.data.model.LockState
import com.ddw.nukeyauto.data.model.isTransition

/**
 * Manages M3 Expressive shape morphing and emphasis animations for the main
 * status card.
 *
 * Each lock state maps to a distinct [RoundedPolygon] shape (diamond, cookie,
 * clover, burst, etc.). State transitions trigger a smooth morph animation via
 * [ShapeMorphView.morphTo], with additional emphasis animations (shake, bounce,
 * pulse, settle) layered on top. While loading the shape holds still: the loading
 * indicator inside it does the moving.
 */
class ExpressiveCardAnimator(private val shapeView: ShapeMorphView) {

    private var currentAnimator: Animator? = null
    private var currentState: LockState? = null
    private var currentIsWelcome = false
    private var currentIsError = false
    private var ambientCycleRunnable: Runnable? = null

    /**
     * Animate the card to the shape and emphasis for the given lock state.
     * The first state is shown at once, without animation.
     *
     * @param state the new lock state
     * @param isWelcome true when showing the first-setup welcome screen
     * @param isError true when the state includes an error (Unknown + error)
     */
    fun transitionTo(state: LockState, isWelcome: Boolean = false, isError: Boolean = false) {
        // Skip if nothing changed (avoid redundant animations)
        if (state == currentState && isWelcome == currentIsWelcome && isError == currentIsError) return
        val isFirstState = currentState == null
        currentState = state
        currentIsWelcome = isWelcome
        currentIsError = isError

        // Cancel any running animations
        cancelEmphasis()
        stopAmbientCycle()

        // Not morphTo for the first state: a countdown that survived a rotation already set a shape
        if (isFirstState) shapeView.setShape(homeShape()) else shapeView.morphTo(homeShape())

        // Build emphasis animation based on state type
        val emphasisAnimator = when {
            isFirstState -> null
            isError || state in listOf(LockState.MotorBlocked, LockState.Uncalibrated, LockState.Undefined) -> buildShakeAnimator(shapeView)
            state == LockState.Unlatched -> scaleAnimator(shapeView, 600, OvershootInterpolator(2f), 1f, 1.06f, 0.96f, 1f)
            state == LockState.Locked -> scaleAnimator(shapeView, 400, DecelerateInterpolator(), 1f, 0.97f, 1f)
            state == LockState.Unlocked -> scaleAnimator(shapeView, 500, AccelerateDecelerateInterpolator(), 1f, 1.04f, 1f)
            else -> null
        }

        emphasisAnimator?.start()
        currentAnimator = emphasisAnimator

        startContinuousAnimations()
    }

    /** Cancel the running emphasis and undo whatever offset or scale it left behind. */
    private fun cancelEmphasis() {
        currentAnimator?.cancel()
        currentAnimator = null
        shapeView.translationX = 0f
        shapeView.scaleX = 1f
        shapeView.scaleY = 1f
    }

    private fun homeShape(): RoundedPolygon =
        if (currentIsWelcome) diamondShape() else shapeForState(currentState ?: LockState.Unknown, currentIsError)

    /** The loading indicator moves inside the shape then, so the shape itself holds still. */
    private fun isLoading(): Boolean = currentState?.isTransition == true ||
        (currentState == LockState.Unknown && !currentIsError && !currentIsWelcome)

    /** Idle rotation and ambient morphing, for the states that have them. */
    private fun startContinuousAnimations() {
        if (isLoading() || !ValueAnimator.areAnimatorsEnabled()) {
            shapeView.stopIdleAnimation()
        } else {
            shapeView.startIdleAnimation()
        }
        startAmbientCycle()
    }

    /**
     * Gently morph through a set of related shapes. Welcome uses a faster cycle,
     * every other state the same slower, more subtle cadence. Also called after the
     * countdown to resume cycling; no-op while already cycling or loading.
     */
    fun startAmbientCycle() {
        if (ambientCycleRunnable != null || isLoading()) return
        if (!ValueAnimator.areAnimatorsEnabled()) {
            // Nothing will morph away from the countdown shape, so return to the state's own shape
            shapeView.setShape(homeShape())
            return
        }

        val shapes = if (currentIsWelcome) WELCOME_SHAPES else AMBIENT_SHAPES
        val interval = if (currentIsWelcome) WELCOME_CYCLE_INTERVAL else AMBIENT_CYCLE_INTERVAL
        val morphDuration = if (currentIsWelcome) WELCOME_MORPH_DURATION else AMBIENT_MORPH_DURATION

        ambientCycleRunnable = object : Runnable {
            private var index = 0

            override fun run() {
                index = (index + 1) % shapes.size
                shapeView.morphTo(shapes[index](), morphDuration)
                shapeView.postDelayed(this, interval)
            }
        }.also { shapeView.postDelayed(it, interval) }
    }

    /** Stop the ambient shape cycle. */
    private fun stopAmbientCycle() {
        ambientCycleRunnable?.let { shapeView.removeCallbacks(it) }
        ambientCycleRunnable = null
    }

    /**
     * Hold a fixed shape during countdown (no ambient morphing): the 7-sided cookie,
     * used nowhere else, so the countdown reads as its own state.
     */
    fun holdCountdownShape() {
        stopAmbientCycle()
        shapeView.morphTo(cookie7Shape())
    }

    /**
     * Stop every animation this class owns. Call from the host Activity's onStop
     * and onDestroy, the ambient cycle and idle rotation all repeat
     * indefinitely and would otherwise keep burning frames off-screen (and keep
     * the Activity alive after teardown).
     */
    fun pause() {
        cancelEmphasis()
        stopAmbientCycle()
        shapeView.stopIdleAnimation()
    }

    /**
     * Restart the continuous animations for the state we were last showing.
     * Call from the host Activity's onStart; no-op before the first state arrives.
     */
    fun resume() {
        if (currentState != null) startContinuousAnimations()
    }

    companion object {
        private const val WELCOME_CYCLE_INTERVAL = 2500L
        private const val WELCOME_MORPH_DURATION = 1000L
        private const val AMBIENT_CYCLE_INTERVAL = 3500L
        private const val AMBIENT_MORPH_DURATION = 1200L

        /** Shapes to cycle through on the welcome screen. */
        private val WELCOME_SHAPES: List<() -> RoundedPolygon> = listOf(
            ::diamondShape,
            ::cookie4Shape,
            ::sunnyShape,
            ::cookie6Shape,
            ::diamondShape,
            ::sunnyShape
        )

        /**
         * Shapes every non-welcome state gently morphs through. The state's own home
         * shape is set by [transitionTo] before the cycle starts.
         */
        private val AMBIENT_SHAPES: List<() -> RoundedPolygon> = listOf(
            ::diamondShape,
            ::cookie4Shape,
            ::cookie6Shape,
            ::sunnyShape,
            ::burstShape
        )

        // -----------------------------------------------------------------
        // M3 Expressive shape definitions
        // -----------------------------------------------------------------

        /** Diamond: solid and secure feel (Locked state). */
        private fun diamondShape() =
            RoundedPolygon(numVertices = 4, rounding = CornerRounding(radius = 0.3f, smoothing = 0.65f))

        /** 4-sided cookie: soft, relaxed bumps (Unlocked state). */
        private fun cookie4Shape() = cookie(4, 0.72f, 0.22f)

        /** Sunny: radiant, open feel (Unlatched / door open). */
        private fun sunnyShape() = cookie(8, 0.82f, 0.15f)

        /** 6-sided cookie: gentle transitional shape (Locking / Unlocking / Unlatching). */
        private fun cookie6Shape() = cookie(6, 0.78f, 0.18f)

        /** 7-sided cookie: held during the countdown. */
        private fun cookie7Shape() = cookie(7, 0.76f, 0.16f)

        /** Burst: sharp, jagged alarm feel (MotorBlocked / error). */
        private fun burstShape() = cookie(8, 0.65f, 0.07f, smoothing = 0.3f)

        /** Star with outer radius 1; the inner corners get the same rounding as the outer ones. */
        private fun cookie(vertices: Int, inner: Float, rounding: Float, smoothing: Float = 0.5f) =
            RoundedPolygon.star(vertices, innerRadius = inner, rounding = CornerRounding(rounding, smoothing))

        /**
         * Map a [LockState] to its corresponding M3 Expressive [RoundedPolygon].
         */
        private fun shapeForState(state: LockState, isError: Boolean = false): RoundedPolygon {
            if (isError) return burstShape()
            return when (state) {
                LockState.Locked, LockState.Unknown -> diamondShape()
                LockState.Unlocked -> cookie4Shape()
                LockState.Unlatched -> sunnyShape()
                LockState.Locking, LockState.Unlocking, LockState.Unlatching,
                LockState.BootRun -> cookie6Shape()
                LockState.MotorBlocked, LockState.Uncalibrated, LockState.Undefined -> burstShape()
            }
        }

        // -----------------------------------------------------------------
        // Emphasis animations
        // -----------------------------------------------------------------

        /** Quick horizontal shake for error states. */
        private fun buildShakeAnimator(view: View): ObjectAnimator {
            return ObjectAnimator.ofFloat(
                view, "translationX",
                0f, -16f, 16f, -12f, 12f, -8f, 8f, 0f
            ).apply {
                duration = 500
                interpolator = DecelerateInterpolator()
            }
        }

        /** Scale emphasis: the same scaleX/scaleY pair for bounce, settle and pulse. */
        private fun scaleAnimator(
            view: View,
            durationMs: Long,
            interpolator: Interpolator,
            vararg values: Float
        ): ObjectAnimator = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, *values),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, *values)
        ).apply {
            duration = durationMs
            this.interpolator = interpolator
        }
    }
}
