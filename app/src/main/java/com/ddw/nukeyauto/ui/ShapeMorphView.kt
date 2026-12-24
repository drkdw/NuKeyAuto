package com.ddw.nukeyauto.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.util.AttributeSet
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.graphics.withClip
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath

/**
 * Custom FrameLayout that draws an M3 Expressive [RoundedPolygon] shape as its
 * background and clips children to the shape boundary.
 *
 * Supports smooth morphing transitions between any two [RoundedPolygon] shapes
 * via the [androidx.graphics.shapes.Morph] class.
 *
 * An optional animated stroke can be shown around the shape perimeter via
 * [startStrokeAnimation] / [showFullStroke] / [stopStrokeLoader].
 */
class ShapeMorphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = STROKE_WIDTH_DP * resources.displayMetrics.density
    }

    private val shapePath = Path()
    private val strokeMeasure = PathMeasure()
    private val tempPath = Path()
    private val scaleMatrix = Matrix()

    private var currentPolygon: RoundedPolygon? = null
    private var morph: Morph? = null
    private var morphProgress: Float = 1f
    private var morphAnimator: ValueAnimator? = null
    private var idleAnimator: ValueAnimator? = null
    private var idleRotation: Float = 0f

    // Stroke progress state
    private var strokeProgress: Float = 0f
    private var isStrokeActive = false
    private var strokeAnimator: ValueAnimator? = null

    /**
     * Fill color for the shape background.
     */
    var shapeColor: Int
        get() = shapePaint.color
        set(value) {
            shapePaint.color = value
            invalidate()
        }

    init {
        setWillNotDraw(false)
    }

    /**
     * Set the shape without animation (e.g. on first layout).
     */
    fun setShape(polygon: RoundedPolygon) {
        currentPolygon = polygon
        morph = null
        morphProgress = 1f
        rebuildPath()
        invalidate()
    }

    /**
     * Animate morphing from the current shape to [target].
     *
     * @param target the target [RoundedPolygon] shape
     * @param durationMs morph animation duration in milliseconds
     */
    fun morphTo(target: RoundedPolygon, durationMs: Long = MORPH_DURATION) {
        morphAnimator?.cancel()

        val from = currentPolygon ?: target
        morph = Morph(from, target)
        currentPolygon = target
        morphProgress = 0f

        morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                morphProgress = it.animatedValue as Float
                rebuildPath()
                invalidate()
            }
            start()
        }
    }

    /**
     * Rebuild the [shapePath] from the current morph state or static polygon.
     * Transforms the normalised shape coordinates to fill the view bounds.
     */
    private fun rebuildPath() {
        shapePath.reset()
        if (width == 0 || height == 0) return

        tempPath.reset()
        if (morph != null && morphProgress < 1f) {
            morph?.toPath(morphProgress, tempPath)
        } else {
            currentPolygon?.toPath(tempPath) ?: return
        }

        // Determine scale: shape is normalised around origin with radius ~1.
        // Scale to FIT the smaller view dimension so the full shape is visible.
        val pathBounds = RectF()
        tempPath.computeBounds(pathBounds, true)
        if (pathBounds.isEmpty) return

        val scaleX = width.toFloat() / pathBounds.width()
        val scaleY = height.toFloat() / pathBounds.height()
        val scale = minOf(scaleX, scaleY)

        scaleMatrix.reset()
        scaleMatrix.postTranslate(-pathBounds.centerX(), -pathBounds.centerY())
        scaleMatrix.postScale(scale, scale)
        if (idleRotation != 0f) {
            scaleMatrix.postRotate(idleRotation)
        }
        scaleMatrix.postTranslate(width / 2f, height / 2f)
        tempPath.transform(scaleMatrix)

        shapePath.set(tempPath)
        updateStroke()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPath()
    }

    /**
     * Cancel every running animation when the view leaves the window.
     * The idle animation repeats indefinitely, so without this it would keep
     * invalidating a detached view, and keep the hosting Activity alive.
     */
    override fun onDetachedFromWindow() {
        morphAnimator?.cancel()
        morphAnimator = null
        stopIdleAnimation()
        stopStrokeLoader()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!shapePath.isEmpty) {
            canvas.drawPath(shapePath, shapePaint)

            // Draw progress stroke on top of fill; no dash means no stroke to show
            if (strokePaint.pathEffect != null) {
                canvas.drawPath(shapePath, strokePaint)
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!shapePath.isEmpty) {
            canvas.withClip(shapePath) {
                super.dispatchDraw(this)
            }
        } else {
            super.dispatchDraw(canvas)
        }
    }

    // -----------------------------------------------------------------
    // Stroke progress indicator
    // -----------------------------------------------------------------

    /**
     * Start a single smooth stroke animation from 0% to 100% over [durationMs].
     * The stroke draws continuously around the shape perimeter.
     *
     * @param durationMs total animation duration in milliseconds
     * @param color stroke color
     */
    fun startStrokeAnimation(durationMs: Long, color: Int) {
        strokeAnimator?.cancel()
        strokePaint.color = color
        isStrokeActive = true
        strokeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener {
                strokeProgress = it.animatedValue as Float
                updateStroke()
                invalidate()
            }
            start()
        }
    }

    /**
     * Show the full stroke without animation, for static states like motor blocked.
     *
     * @param color stroke color
     */
    fun showFullStroke(color: Int) {
        strokeAnimator?.cancel()
        strokePaint.color = color
        strokeProgress = 1f
        isStrokeActive = true
        updateStroke()
        invalidate()
    }

    /**
     * Stop the stroke progress indicator and clear the stroke.
     */
    fun stopStrokeLoader() {
        strokeAnimator?.cancel()
        strokeAnimator = null
        isStrokeActive = false
        strokeProgress = 0f
        strokePaint.pathEffect = null
        invalidate()
    }

    /**
     * Fit the dash to the current path, so it covers [strokeProgress] of the perimeter.
     * An empty path gets no dash: [DashPathEffect] rejects zero-length intervals.
     */
    private fun updateStroke() {
        if (!isStrokeActive) return
        strokeMeasure.setPath(shapePath, true)
        val length = strokeMeasure.length
        strokePaint.pathEffect =
            if (length > 0f) DashPathEffect(floatArrayOf(strokeProgress * length, length), 0f) else null
    }

    // -----------------------------------------------------------------
    // Idle animation
    // -----------------------------------------------------------------

    /**
     * Start a subtle continuous rotation to keep the shape feeling alive.
     * Oscillates gently between -[IDLE_ROTATION_DEGREES] and +[IDLE_ROTATION_DEGREES].
     */
    fun startIdleAnimation() {
        stopIdleAnimation()
        idleAnimator = ValueAnimator.ofFloat(-IDLE_ROTATION_DEGREES, IDLE_ROTATION_DEGREES).apply {
            duration = IDLE_DURATION
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                idleRotation = it.animatedValue as Float
                rebuildPath()
                invalidate()
            }
            start()
        }
    }

    /**
     * Stop the idle animation and reset rotation.
     */
    fun stopIdleAnimation() {
        idleAnimator?.cancel()
        idleAnimator = null
        if (idleRotation != 0f) {
            idleRotation = 0f
            rebuildPath()
            invalidate()
        }
    }

    companion object {
        const val MORPH_DURATION = 500L
        private const val IDLE_DURATION = 4000L
        private const val IDLE_ROTATION_DEGREES = 3f

        private const val STROKE_WIDTH_DP = 4f
    }
}
